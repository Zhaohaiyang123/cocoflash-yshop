package co.yixiang.yshop.module.member.service.cocoflash;

import co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class BuyerQualificationService implements BuyerQualificationApi {
    private final JdbcTemplate db;

    public BuyerQualificationService(JdbcTemplate db) {
        this.db = db;
    }

    public record ApplicationRequest(long version, String role, String businessName, String businessCode,
                                     String contactName, String contactPhone, String businessScope,
                                     LocalDate validUntil, String proofId) {}
    public record ReviewRequest(String id, long version, String decision, String reason, String existingSubjectId,
                                boolean verifiedIdentity, boolean verifiedScope) {}
    public record ArchiveRequest(String businessName, String businessCode, String role, LocalDate validUntil, String businessScope) {}
    public record ProofContent(String contentType, byte[] bytes) {}

    @Override
    public Buyer effectiveBuyer(long tenantId, long memberId) {
        var rows = db.queryForList("SELECT s.id,s.buyer_role,s.state,s.valid_until,a.state AS application_state FROM cocoflash_buyer_subject s LEFT JOIN cocoflash_buyer_application a ON a.tenant_id=s.tenant_id AND a.member_id=s.member_id WHERE s.tenant_id=? AND s.member_id=?",
                tenantId, memberId);
        if (rows.isEmpty()) {
            var application = one("SELECT state,valid_until FROM cocoflash_buyer_application WHERE tenant_id=? AND member_id=?", tenantId, memberId);
            return application == null ? new Buyer("RETAIL", null, "NONE", null) :
                    new Buyer("RETAIL", null, (String) application.get("state"), dateText(application.get("valid_until")));
        }
        var row = rows.get(0);
        LocalDate expiry = date(row.get("valid_until"));
        String subjectState = (String) row.get("state");
        String state = (String) row.get("application_state");
        if (state == null) state = "NONE";
        String role = "ACTIVE".equals(subjectState) && "APPROVED".equals(state) && expiry != null && !expiry.isBefore(LocalDate.now())
                ? (String) row.get("buyer_role") : "RETAIL";
        if ("SUSPENDED".equals(subjectState)) state = "SUSPENDED";
        else if ("ACTIVE".equals(subjectState) && "APPROVED".equals(state) && expiry != null && expiry.isBefore(LocalDate.now())) state = "EXPIRED";
        return new Buyer(role, (String) row.get("id"), state, expiry == null ? null : expiry.toString());
    }

    @Transactional(rollbackFor = Exception.class)
    public String saveProof(long tenant, long member, byte[] content) {
        requireMember(tenant, member, true);
        String type = validateProof(content);
        String id = id();
        db.update("INSERT INTO cocoflash_buyer_proof(id,tenant_id,member_id,content_type,content,created_at) VALUES(?,?,?,?,?,NOW(3))",
                id, tenant, member, type, content);
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public String saveArchiveProof(long tenant, long actor, String subjectId, byte[] content) {
        lockTenant(tenant);
        var subject = one("SELECT id FROM cocoflash_buyer_subject WHERE tenant_id=? AND id=? AND state='ARCHIVED' AND member_id IS NULL FOR UPDATE", tenant, subjectId);
        if (subject == null) throw new IllegalArgumentException("老档案不存在或已绑定");
        String type = validateProof(content);
        String proof = id();
        db.update("INSERT INTO cocoflash_buyer_proof(id,tenant_id,subject_id,content_type,content,created_at) VALUES(?,?,?,?,?,NOW(3))",
                proof, tenant, subjectId, type, content);
        db.update("UPDATE cocoflash_buyer_subject SET proof_id=?,updated_at=NOW(3) WHERE tenant_id=? AND id=?", proof, tenant, subjectId);
        db.update("INSERT INTO cocoflash_buyer_review(tenant_id,application_id,application_version,actor_type,actor_id,action,reason,created_at) VALUES(?,?,0,'STAFF',?,'ARCHIVE_PROOF','',NOW(3))", tenant, subjectId, actor);
        return proof;
    }

    private static String validateProof(byte[] content) {
        if (content == null || content.length == 0 || content.length > 5 * 1024 * 1024)
            throw new IllegalArgumentException("文件为空或超过 5 MB");
        String type;
        boolean pdf = content.length >= 5 && new String(content, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-");
        boolean png = content.length >= 8 && Arrays.equals(Arrays.copyOf(content, 8),
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        boolean jpeg = content.length >= 3 && (content[0] & 255) == 255 && (content[1] & 255) == 216 && (content[2] & 255) == 255;
        if (pdf) {
            try (var document = org.apache.pdfbox.pdmodel.PDDocument.load(new java.io.ByteArrayInputStream(content),
                    org.apache.pdfbox.io.MemoryUsageSetting.setupMainMemoryOnly(10L * 1024 * 1024))) {
                if (document.isEncrypted() || document.getNumberOfPages() < 1) throw new IllegalArgumentException("证照 PDF 无法读取");
                type = "application/pdf";
            } catch (java.io.IOException ex) { throw new IllegalArgumentException("证照 PDF 无法读取"); }
        } else if (png || jpeg) {
            try {
                var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(content));
                if (image == null || image.getWidth() < 1 || image.getHeight() < 1 ||
                        (long) image.getWidth() * image.getHeight() > 40_000_000) throw new IllegalArgumentException("证照图片无法读取");
                type = png ? "image/png" : "image/jpeg";
            } catch (java.io.IOException ex) { throw new IllegalArgumentException("证照图片无法读取"); }
        } else throw new IllegalArgumentException("请上传 PNG、JPEG 或 PDF 证照");
        return type;
    }

    public List<Map<String, Object>> archiveProofs(long tenant, String subjectId) {
        if (one("SELECT id FROM cocoflash_buyer_subject WHERE tenant_id=? AND id=?", tenant, subjectId) == null)
            throw new IllegalArgumentException("老档案不存在");
        var proofs = db.queryForList("SELECT id,content_type AS mediaType,created_at AS createdAt FROM cocoflash_buyer_proof WHERE tenant_id=? AND subject_id=? ORDER BY created_at DESC,id", tenant, subjectId);
        proofs.forEach(BuyerQualificationService::formatDates);
        return proofs;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submit(long tenant, long member, ApplicationRequest input) {
        requireMember(tenant, member, true);
        if (input == null) throw new IllegalArgumentException("请填写申请资料");
        String role = role(input.role());
        String key = businessKey(input.businessCode());
        String name = name(input.businessName(), 255, "主体名称");
        String contact = name(input.contactName(), 100, "联系人");
        String phone = name(input.contactPhone(), 32, "联系方式");
        String scope = input.businessScope() == null ? "" : input.businessScope().trim();
        if (scope.length() > 1000) throw new IllegalArgumentException("经营范围过长");
        String proofId = input.proofId() == null || input.proofId().isBlank() ? null : input.proofId();
        if (proofId != null && (!proofId.matches("[0-9a-f]{32}") ||
                count("SELECT COUNT(*) FROM cocoflash_buyer_proof WHERE id=? AND tenant_id=? AND member_id=?",
                        proofId, tenant, member) != 1))
            throw new IllegalArgumentException("请选择本人的证照");
        var old = one("SELECT * FROM cocoflash_buyer_application WHERE tenant_id=? AND member_id=? FOR UPDATE", tenant, member);
        String applicationId;
        long next;
        if (old == null) {
            if (input.version() != 0) throw new IllegalArgumentException("申请版本已变化，请刷新");
            applicationId = id();
            next = 1;
            db.update("INSERT INTO cocoflash_buyer_application(id,tenant_id,member_id,version,buyer_role,business_key,business_name,contact_name,contact_phone,business_scope,valid_until,proof_id,state,reason,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?, 'PENDING','',NOW(3),NOW(3))",
                    applicationId, tenant, member, next, role, key, name, contact, phone, scope, input.validUntil(), proofId);
        } else {
            if (((Number) old.get("version")).longValue() != input.version()) throw new IllegalArgumentException("申请版本已变化，请刷新");
            if (!Set.of("NEEDS", "APPROVED", "SUSPENDED").contains(old.get("state"))) throw new IllegalArgumentException("当前申请不能重复提交");
            applicationId = (String) old.get("id");
            next = input.version() + 1;
            db.update("UPDATE cocoflash_buyer_application SET version=?,buyer_role=?,business_key=?,business_name=?,contact_name=?,contact_phone=?,business_scope=?,valid_until=?,proof_id=?,state='PENDING',reason='',updated_at=NOW(3) WHERE id=? AND tenant_id=?",
                    next, role, key, name, contact, phone, scope, input.validUntil(), input.proofId(), applicationId, tenant);
        }
        history(tenant, applicationId, next, "MEMBER", member, "SUBMIT", "");
        return mine(tenant, member);
    }

    public Map<String, Object> mine(long tenant, long member) {
        var application = one("SELECT id,version,buyer_role AS role,business_name AS businessName,business_key AS businessCode,contact_name AS contactName,contact_phone AS contactPhone,business_scope AS businessScope,valid_until AS validUntil,proof_id AS proofId,state,reason,subject_id AS subjectId,created_at AS createdAt,updated_at AS updatedAt FROM cocoflash_buyer_application WHERE tenant_id=? AND member_id=?", tenant, member);
        if (application != null) {
            var history = db.queryForList("SELECT application_version AS version,actor_type AS actorType,action,reason,created_at AS createdAt FROM cocoflash_buyer_review WHERE tenant_id=? AND application_id=? ORDER BY id", tenant, application.get("id"));
            history.forEach(BuyerQualificationService::formatDates);
            application.put("history", history);
            formatDates(application);
        }
        return application;
    }

    public Map<String, Object> page(long tenant, int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("页码不正确");
        long offset = (long) (pageNo - 1) * pageSize;
        var list = db.queryForList("SELECT id,version,buyer_role AS role,business_name AS businessName,state,updated_at AS updatedAt FROM cocoflash_buyer_application WHERE tenant_id=? ORDER BY updated_at DESC,id LIMIT ? OFFSET ?",
                tenant, pageSize, offset);
        list.forEach(BuyerQualificationService::formatDates);
        return Map.of("list", list, "total", count("SELECT COUNT(*) FROM cocoflash_buyer_application WHERE tenant_id=?", tenant));
    }

    public Map<String, Object> detail(long tenant, String applicationId) {
        var row = one("SELECT id,member_id AS memberId,version,buyer_role AS role,business_name AS businessName,business_key AS businessCode,contact_name AS contactName,contact_phone AS contactPhone,business_scope AS businessScope,valid_until AS validUntil,proof_id AS proofId,state,reason,subject_id AS subjectId FROM cocoflash_buyer_application WHERE tenant_id=? AND id=?", tenant, applicationId);
        if (row == null) throw new IllegalArgumentException("申请不存在");
        var history = db.queryForList("SELECT application_version AS version,actor_type AS actorType,actor_id AS actorId,action,reason,snapshot,created_at AS createdAt FROM cocoflash_buyer_review WHERE tenant_id=? AND application_id=? ORDER BY id", tenant, applicationId);
        history.forEach(BuyerQualificationService::formatDates);
        row.put("history", history);
        formatDates(row);
        return row;
    }

    @Transactional(rollbackFor = Exception.class)
    public String archive(long tenant, long actor, ArchiveRequest input) {
        if (input == null || input.validUntil() == null || input.validUntil().isBefore(LocalDate.now()))
            throw new IllegalArgumentException("档案有效期不正确");
        String scope = input.businessScope() == null ? "" : input.businessScope().trim();
        if (scope.length() > 1000) throw new IllegalArgumentException("经营范围过长");
        lockTenant(tenant);
        String id = id();
        if (count("SELECT COUNT(*) FROM cocoflash_buyer_subject WHERE tenant_id=? AND (business_key=? OR business_name_key=?)",
                tenant, businessKey(input.businessCode()), normalizeName(name(input.businessName(), 255, "主体名称"))) != 0)
            throw new IllegalArgumentException("主体名称或证件号已有档案，请人工核对");
        try {
            db.update("INSERT INTO cocoflash_buyer_subject(id,tenant_id,business_key,business_name,business_name_key,buyer_role,business_scope,state,valid_until,created_at,updated_at) VALUES(?,?,?,?,?,?,?,'ARCHIVED',?,NOW(3),NOW(3))",
                    id, tenant, businessKey(input.businessCode()), name(input.businessName(), 255, "主体名称"),
                    normalizeName(input.businessName()), role(input.role()), scope, input.validUntil());
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("该证件号已有档案，请人工核对");
        }
        db.update("INSERT INTO cocoflash_buyer_review(tenant_id,application_id,application_version,actor_type,actor_id,action,reason,created_at) VALUES(?,?,0,'STAFF',?,'ARCHIVE','',NOW(3))", tenant, id, actor);
        return id;
    }

    public List<Map<String, Object>> archives(long tenant) {
        var archives = db.queryForList("SELECT id,business_key AS businessCode,business_name AS businessName,buyer_role AS role,business_scope AS businessScope,proof_id AS proofId,valid_until AS validUntil FROM cocoflash_buyer_subject WHERE tenant_id=? AND state='ARCHIVED' AND member_id IS NULL ORDER BY business_name LIMIT 100", tenant);
        archives.forEach(BuyerQualificationService::formatDates);
        return archives;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> review(long tenant, long actor, ReviewRequest input) {
        if (input == null || input.id() == null) throw new IllegalArgumentException("申请不存在");
        var app = one("SELECT * FROM cocoflash_buyer_application WHERE tenant_id=? AND id=? FOR UPDATE", tenant, input.id());
        if (app == null) throw new IllegalArgumentException("申请不存在");
        if (((Number) app.get("version")).longValue() != input.version()) throw new IllegalArgumentException("申请版本已变化，请刷新");
        if (!"PENDING".equals(app.get("state"))) throw new IllegalArgumentException("申请已处理");
        long version = input.version() + 1;
        String reason = input.reason() == null ? "" : input.reason().trim();
        if ("RETURN".equals(input.decision())) {
            reason = name(reason, 500, "补充材料原因");
            db.update("UPDATE cocoflash_buyer_application SET state='NEEDS',reason=?,version=?,updated_at=NOW(3) WHERE tenant_id=? AND id=?", reason, version, tenant, input.id());
        } else if ("APPROVE".equals(input.decision())) {
            if (!input.verifiedIdentity() || !input.verifiedScope()) throw new IllegalArgumentException("请核对主体及经营范围");
            long member = ((Number) app.get("member_id")).longValue();
            requireMember(tenant, member, true);
            lockTenant(tenant);
            reuseArchivedEvidence(tenant, app, input.existingSubjectId());
            protectExistingEvidence(tenant, member, app, input.existingSubjectId());
            LocalDate expiry = date(app.get("valid_until"));
            if (expiry == null || app.get("proof_id") == null || ((String) app.get("business_scope")).isBlank())
                throw new IllegalArgumentException("缺少证照、经营范围或有效期，请退回补充");
            if (expiry.isBefore(LocalDate.now())) throw new IllegalArgumentException("证照已到期");
            String subjectId = bindSubject(tenant, member, app, input.existingSubjectId());
            db.update("UPDATE cocoflash_buyer_application SET state='APPROVED',reason='',subject_id=?,version=?,updated_at=NOW(3) WHERE tenant_id=? AND id=?",
                    subjectId, version, tenant, input.id());
        } else throw new IllegalArgumentException("审核决定不正确");
        history(tenant, input.id(), version, "STAFF", actor, input.decision(), reason);
        return detail(tenant, input.id());
    }

    private void reuseArchivedEvidence(long tenant, Map<String, Object> app, String subjectId) {
        if (subjectId == null || subjectId.isBlank()) return;
        var archive = one("SELECT * FROM cocoflash_buyer_subject WHERE tenant_id=? AND id=? FOR UPDATE", tenant, subjectId);
        if (archive == null || archive.get("member_id") != null || !"ARCHIVED".equals(archive.get("state")) ||
                !app.get("business_key").equals(archive.get("business_key")) ||
                !normalizeName((String) app.get("business_name")).equals(normalizeName((String) archive.get("business_name"))) ||
                !app.get("buyer_role").equals(archive.get("buyer_role")))
            throw new IllegalArgumentException("老档案与申请不一致，请人工核对");
        Object proof = app.get("proof_id") == null ? archive.get("proof_id") : app.get("proof_id");
        enforceEvidenceBounds(tenant, app, archive, proof);
        Object until = app.get("valid_until") == null ? archive.get("valid_until") : app.get("valid_until");
        String scope = ((String) app.get("business_scope")).isBlank() ? (String) archive.get("business_scope") : (String) app.get("business_scope");
        app.put("proof_id", proof);
        app.put("valid_until", until);
        app.put("business_scope", scope);
        db.update("UPDATE cocoflash_buyer_application SET proof_id=?,valid_until=?,business_scope=? WHERE tenant_id=? AND id=?",
                proof, until, scope, tenant, app.get("id"));
    }

    private void protectExistingEvidence(long tenant, long member, Map<String, Object> app, String archiveId) {
        if (archiveId != null && !archiveId.isBlank()) return;
        var subject = one("SELECT * FROM cocoflash_buyer_subject WHERE tenant_id=? AND member_id=? FOR UPDATE", tenant, member);
        if (subject != null) enforceEvidenceBounds(tenant, app, subject, app.get("proof_id"));
    }

    private void enforceEvidenceBounds(long tenant, Map<String, Object> app, Map<String, Object> subject, Object proof) {
        Object oldProof = subject.get("proof_id");
        if (proof == null) return;
        var prior = db.queryForList("SELECT JSON_UNQUOTE(JSON_EXTRACT(r.snapshot,'$.validUntil')) AS valid_until, " +
                "JSON_UNQUOTE(JSON_EXTRACT(r.snapshot,'$.businessScope')) AS business_scope " +
                "FROM cocoflash_buyer_review r JOIN cocoflash_buyer_proof historical ON historical.tenant_id=r.tenant_id " +
                "AND historical.id=JSON_UNQUOTE(JSON_EXTRACT(r.snapshot,'$.proofId')) " +
                "JOIN cocoflash_buyer_proof supplied ON supplied.tenant_id=r.tenant_id AND supplied.id=? " +
                "AND supplied.content=historical.content WHERE r.tenant_id=? AND r.application_id=? AND r.action='APPROVE'", proof, tenant, app.get("id"));
        for (var evidence : prior) checkEvidenceBounds(app, evidence);
        if (oldProof == null) return;
        boolean same = oldProof.equals(proof) || count("SELECT COUNT(*) FROM cocoflash_buyer_proof a JOIN cocoflash_buyer_proof b ON a.tenant_id=b.tenant_id AND a.content=b.content WHERE a.tenant_id=? AND a.id=? AND b.id=?", tenant, oldProof, proof) > 0;
        if (same) checkEvidenceBounds(app, subject);
    }

    private void checkEvidenceBounds(Map<String, Object> app, Map<String, Object> subject) {
        LocalDate requested = date(app.get("valid_until")), verified = date(subject.get("valid_until"));
        if (requested != null && (verified == null || requested.isAfter(verified)))
            throw new IllegalArgumentException("旧证照有效期不足以支持申请日期，请退回补充新证照");
        String requestedScope = (String) app.get("business_scope");
        if (requestedScope != null && !requestedScope.isBlank() && !requestedScope.equals(subject.get("business_scope")))
            throw new IllegalArgumentException("申请经营范围与旧证照不一致，请退回补充新证照");
    }

    private String bindSubject(long tenant, long member, Map<String, Object> app, String existingId) {
        lockTenant(tenant);
        String code = (String) app.get("business_key");
        String businessName = (String) app.get("business_name");
        var matching = db.queryForList("SELECT * FROM cocoflash_buyer_subject WHERE tenant_id=? AND (business_key=? OR business_name_key=? OR member_id=?) FOR UPDATE",
                tenant, code, normalizeName(businessName), member);
        if ((existingId == null || existingId.isBlank()) && matching.size() == 1) {
            var existing = matching.get(0);
            if (existing.get("member_id") != null && ((Number) existing.get("member_id")).longValue() == member &&
                    code.equals(existing.get("business_key")) &&
                    normalizeName(businessName).equals(normalizeName((String) existing.get("business_name"))) &&
                    app.get("buyer_role").equals(existing.get("buyer_role"))) {
                String subjectId = (String) existing.get("id");
                db.update("UPDATE cocoflash_buyer_subject SET state='ACTIVE',valid_until=?,proof_id=?,business_scope=?,updated_at=NOW(3) WHERE tenant_id=? AND id=?",
                        app.get("valid_until"), app.get("proof_id"), app.get("business_scope"), tenant, subjectId);
                return subjectId;
            }
        }
        if (existingId != null && !existingId.isBlank()) {
            if (matching.size() != 1) throw new IllegalArgumentException("主体档案有冲突，请人工核对");
            var subject = matching.get(0);
            if (!existingId.equals(subject.get("id")) || !code.equals(subject.get("business_key")) ||
                    !normalizeName(businessName).equals(normalizeName((String) subject.get("business_name"))) ||
                    subject.get("member_id") != null || !"ARCHIVED".equals(subject.get("state")) ||
                    !app.get("buyer_role").equals(subject.get("buyer_role")))
                throw new IllegalArgumentException("老档案与申请不一致，请人工核对");
            db.update("UPDATE cocoflash_buyer_subject SET member_id=?,state='ACTIVE',valid_until=?,proof_id=?,business_scope=?,updated_at=NOW(3) WHERE tenant_id=? AND id=?",
                    member, app.get("valid_until"), app.get("proof_id"), app.get("business_scope"), tenant, existingId);
            db.update("UPDATE cocoflash_buyer_proof SET member_id=? WHERE tenant_id=? AND id=? AND subject_id=? AND member_id IS NULL",
                    member, tenant, app.get("proof_id"), existingId);
            return existingId;
        }
        if (!matching.isEmpty()) throw new IllegalArgumentException("主体名称或证件号已有档案，请人工核对");
        String subject = id();
        try {
            db.update("INSERT INTO cocoflash_buyer_subject(id,tenant_id,member_id,business_key,business_name,business_name_key,buyer_role,business_scope,proof_id,state,valid_until,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,'ACTIVE',?,NOW(3),NOW(3))",
                    subject, tenant, member, code, businessName, normalizeName(businessName), app.get("buyer_role"), app.get("business_scope"), app.get("proof_id"), app.get("valid_until"));
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("主体已绑定，请人工核对");
        }
        return subject;
    }

    @Transactional(rollbackFor = Exception.class)
    public void suspend(long tenant, long actor, String applicationId, long version, String reason) {
        var app = one("SELECT * FROM cocoflash_buyer_application WHERE tenant_id=? AND id=? FOR UPDATE", tenant, applicationId);
        if (app == null || ((Number) app.get("version")).longValue() != version || !"APPROVED".equals(app.get("state")))
            throw new IllegalArgumentException("申请状态已变化，请刷新");
        reason = name(reason, 500, "停用原因");
        if (db.update("UPDATE cocoflash_buyer_subject SET state='SUSPENDED',updated_at=NOW(3) WHERE tenant_id=? AND id=? AND state='ACTIVE'", tenant, app.get("subject_id")) != 1)
            throw new IllegalArgumentException("资格状态已变化");
        db.update("UPDATE cocoflash_buyer_application SET state='SUSPENDED',reason=?,version=version+1,updated_at=NOW(3) WHERE tenant_id=? AND id=?", reason, tenant, applicationId);
        history(tenant, applicationId, version + 1, "STAFF", actor, "SUSPEND", reason);
    }

    public String ticket(long tenant, String actorType, long actor, String proof) {
        var row = one("SELECT member_id FROM cocoflash_buyer_proof WHERE tenant_id=? AND id=?", tenant, proof);
        if (row == null || ("MEMBER".equals(actorType) && (row.get("member_id") == null || ((Number) row.get("member_id")).longValue() != actor)))
            throw new IllegalArgumentException("资料不存在或无权查看");
        String ticket = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        db.update("INSERT INTO cocoflash_buyer_proof_ticket(token_hash,tenant_id,proof_id,actor_type,actor_id,expires_at) VALUES(?,?,?,?,?,?)",
                hash(ticket), tenant, proof, actorType, actor, LocalDateTime.now().plusMinutes(5));
        return ticket;
    }

    public ProofContent proof(long tenant, String actorType, long actor, String token) {
        if (token == null || !token.matches("[0-9a-f]{64}")) return null;
        var row = one("SELECT p.member_id,p.content_type,p.content FROM cocoflash_buyer_proof_ticket t JOIN cocoflash_buyer_proof p ON p.id=t.proof_id AND p.tenant_id=t.tenant_id WHERE t.token_hash=? AND t.tenant_id=? AND t.actor_type=? AND t.actor_id=? AND t.expires_at>NOW(3)",
                hash(token), tenant, actorType, actor);
        if (row == null || ("MEMBER".equals(actorType) && (row.get("member_id") == null || ((Number) row.get("member_id")).longValue() != actor))) return null;
        return new ProofContent((String) row.get("content_type"), (byte[]) row.get("content"));
    }

    private void lockTenant(long tenant) {
        db.update("INSERT IGNORE INTO cocoflash_buyer_tenant_lock(tenant_id) VALUES(?)", tenant);
        db.queryForObject("SELECT tenant_id FROM cocoflash_buyer_tenant_lock WHERE tenant_id=? FOR UPDATE", Long.class, tenant);
    }
    private void requireMember(long tenant, long member, boolean lock) {
        if (one("SELECT id FROM yshop_user WHERE id=? AND tenant_id=? AND deleted=0 AND status=0" + (lock ? " FOR UPDATE" : ""), member, tenant) == null)
            throw new IllegalArgumentException("会员不存在或不可用");
    }
    private void history(long tenant, String app, long version, String type, long actor, String action, String reason) {
        db.update("INSERT INTO cocoflash_buyer_review(tenant_id,application_id,application_version,actor_type,actor_id,action,reason,snapshot,created_at) " +
                        "SELECT ?,?,?,?,?,?,?,JSON_OBJECT('role',buyer_role,'businessName',business_name,'businessCode',business_key," +
                        "'contactName',contact_name,'contactPhone',contact_phone,'businessScope',business_scope,'validUntil',valid_until,'proofId',proof_id,'state',state),NOW(3) " +
                        "FROM cocoflash_buyer_application WHERE tenant_id=? AND id=?",
                tenant, app, version, type, actor, action, reason, tenant, app);
    }
    private int count(String sql, Object... args) {
        Integer value = db.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }
    private Map<String, Object> one(String sql, Object... args) {
        var rows = db.queryForList(sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }
    private static void formatDates(Map<String, Object> row) {
        row.replaceAll((key, value) -> {
            if (value instanceof java.sql.Date date) return date.toLocalDate().toString();
            if (value instanceof java.sql.Timestamp timestamp) return timestamp.toLocalDateTime().toString();
            if (value instanceof java.time.LocalDate date) return date.toString();
            if (value instanceof java.time.LocalDateTime local) return local.toString();
            if (value instanceof java.time.Instant instant) return instant.toString();
            if (value instanceof java.util.Date date) return date.toInstant().toString();
            return value;
        });
    }
    private static String dateText(Object value) {
        LocalDate date = date(value);
        return date == null ? null : date.toString();
    }
    private static String id() { return UUID.randomUUID().toString().replace("-", ""); }
    private static LocalDate date(Object value) {
        if (value instanceof java.sql.Date sql) return sql.toLocalDate();
        if (value instanceof String text && !text.isBlank() && !"null".equals(text)) return LocalDate.parse(text);
        return value instanceof LocalDate local ? local : null;
    }
    private static String role(String value) {
        if (!"STORE".equals(value) && !"WHOLESALE".equals(value)) throw new IllegalArgumentException("申请身份不正确");
        return value;
    }
    public static String businessKey(String input) {
        if (input == null) throw new IllegalArgumentException("请填写证件号");
        String value = Normalizer.normalize(input, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "");
        if (!value.matches("[A-Z0-9]{1,80}")) throw new IllegalArgumentException("证件号格式不正确");
        return value;
    }
    private static String name(String value, int max, String label) {
        if (value == null || value.isBlank() || value.length() > max) throw new IllegalArgumentException("请填写" + label);
        return value.trim();
    }
    private static String normalizeName(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
    private static byte[] hash(String token) {
        try { return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
