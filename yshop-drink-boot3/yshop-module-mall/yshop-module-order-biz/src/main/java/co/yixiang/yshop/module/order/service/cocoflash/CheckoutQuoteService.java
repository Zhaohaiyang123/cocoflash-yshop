package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi;
import co.yixiang.yshop.module.product.service.cocoflash.CatalogService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class CheckoutQuoteService {
    public record RequestedLine(@com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=CheckoutIdDeserializer.class) long skuId, @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=co.yixiang.yshop.module.product.service.cocoflash.FenDeserializer.class) int boxes) {}
    public record QuoteRequest(@com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=CheckoutIdDeserializer.class) long addressId, List<RequestedLine> lines, String previousQuoteId) {}
    public record RuleRequest(long version, @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=co.yixiang.yshop.module.product.service.cocoflash.FenDeserializer.class) int wholesaleMinimum, @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=co.yixiang.yshop.module.product.service.cocoflash.FenDeserializer.class) int freightFen, @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=co.yixiang.yshop.module.product.service.cocoflash.FenDeserializer.class) Integer procurementReturnDays) {}
    public record Rule(long version, int wholesaleMinimum, int freightFen, Long updatedBy, LocalDateTime updatedAt, Integer procurementReturnDays) {}
    public record QuoteLine(long skuId, long productId, String displayName, Map<String, String> values,
                            String erpInstance, String erpSkuId, int boxes, Integer unitFen, Long lineFen, Long availableBoxes,
                            boolean buyable, String reason) {}
    public record Snapshot(String role, String subjectId, String qualificationState, String validUntil,
                           long addressId, Map<String, Object> address, Long ruleVersion,
                           Integer wholesaleMinimum, List<QuoteLine> lines, int boxes, int missingBoxes,
                           long goodsFen, Integer freightFen, Long totalFen, boolean canSubmit, String reason,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Integer procurementReturnDays) {
        public Snapshot(String role, String subjectId, String qualificationState, String validUntil,
                        long addressId, Map<String, Object> address, Long ruleVersion,
                        Integer wholesaleMinimum, List<QuoteLine> lines, int boxes, int missingBoxes,
                        long goodsFen, Integer freightFen, Long totalFen, boolean canSubmit, String reason) {
            this(role, subjectId, qualificationState, validUntil, addressId, address, ruleVersion, wholesaleMinimum,
                    lines, boxes, missingBoxes, goodsFen, freightFen, totalFen, canSubmit, reason, null);
        }
    }
    public record Notice(String policy, String version, String text) {}
    public record QuoteResponse(String quoteId, Snapshot snapshot, boolean requiresConfirmation, Notice retailNotice) {}
    public static final String NOTICE_VERSION = "retail-lens-v1";
    public static final String NOTICE_TEXT = "只拆快递箱查验，镜片密封完好、整盒齐全，仍可按规则申请七天无理由退货。\n镜片密封已拆或已经佩戴，通常不适用无理由退货。遇到质量问题，仍可申请售后。";

    private final JdbcTemplate db;
    private final CatalogService catalog;
    private final BuyerQualificationApi buyers;
    private final ObjectMapper json;

    public CheckoutQuoteService(JdbcTemplate db, CatalogService catalog, BuyerQualificationApi buyers, ObjectMapper json) {
        this.db = db;
        this.catalog = catalog;
        this.buyers = buyers;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public Rule rule(long tenant) {
        var rows = db.query("SELECT version, wholesale_minimum, freight_fen, updated_by, updated_at, procurement_return_days FROM cocoflash_checkout_rule WHERE tenant_id=?",
                (rs, n) -> new Rule(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getLong(4), rs.getTimestamp(5).toLocalDateTime(), rs.getInt(6)), tenant);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional(readOnly = true)
    public List<Rule> ruleHistory(long tenant) {
        return db.query("SELECT version, wholesale_minimum, freight_fen, actor_id, created_at, procurement_return_days FROM cocoflash_checkout_rule_audit WHERE tenant_id=? ORDER BY version DESC",
                (rs, n) -> new Rule(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getLong(4), rs.getTimestamp(5).toLocalDateTime(), (Integer) rs.getObject(6)), tenant);
    }

    @Transactional(rollbackFor = Exception.class)
    public Rule updateRule(long tenant, long actor, RuleRequest request) {
        if (request == null || request.version() < 0 || request.wholesaleMinimum() < 1 || request.freightFen() < 0 || (request.procurementReturnDays() != null && (request.procurementReturnDays() < 1)))
            throw new IllegalArgumentException("请填写有效的批发盒数和运费");
        var rows = db.query("SELECT version FROM cocoflash_checkout_rule WHERE tenant_id=? FOR UPDATE", (rs, n) -> rs.getLong(1), tenant);
        if (rows.isEmpty()) {
            if (request.version() != 0) throw new IllegalArgumentException("结算规则已变更，请刷新");
            db.update("INSERT INTO cocoflash_checkout_rule (tenant_id,version,wholesale_minimum,freight_fen,updated_by,updated_at,procurement_return_days) VALUES (?,1,?,?,?,?,?)",
                    tenant, request.wholesaleMinimum(), request.freightFen(), actor, LocalDateTime.now(), request.procurementReturnDays() == null ? 7 : request.procurementReturnDays());
        } else {
            if (rows.get(0) != request.version()) throw new IllegalArgumentException("结算规则已变更，请刷新");
            db.update("UPDATE cocoflash_checkout_rule SET version=version+1,wholesale_minimum=?,freight_fen=?,updated_by=?,updated_at=?,procurement_return_days=COALESCE(?,procurement_return_days) WHERE tenant_id=?",
                    request.wholesaleMinimum(), request.freightFen(), actor, LocalDateTime.now(), request.procurementReturnDays(), tenant);
        }
        Rule saved = rule(tenant);
        db.update("INSERT INTO cocoflash_checkout_rule_audit (tenant_id,version,wholesale_minimum,freight_fen,actor_id,created_at,procurement_return_days) VALUES (?,?,?,?,?,?,?)", tenant,saved.version(),saved.wholesaleMinimum(),saved.freightFen(),actor,saved.updatedAt(),saved.procurementReturnDays());
        return saved;
    }

    @Transactional(rollbackFor = Exception.class)
    public QuoteResponse quote(long tenant, long member, QuoteRequest request) {
        QuoteRequest normalized = normalize(request);
        Snapshot current = calculate(tenant, member, normalized);
        String policy = noticePolicy(tenant,current);
        String fingerprint = noticeFingerprint(policy);
        boolean changed = normalized.previousQuoteId() != null && (!current.equals(loadSnapshot(tenant, member, normalized.previousQuoteId())) || !Objects.equals(fingerprint, owned(tenant,member,normalized.previousQuoteId()).get("retail_notice_policy")));
        String id = UUID.randomUUID().toString().replace("-", "");
        db.update("INSERT INTO cocoflash_checkout_quote (id,tenant_id,member_id,request_json,snapshot_json,retail_notice_policy,created_at) VALUES (?,?,?,?,?,?,?)",
                id, tenant, member, write(new QuoteRequest(normalized.addressId(), normalized.lines(), null)), write(current), fingerprint, LocalDateTime.now());
        return new QuoteResponse(id, current, changed, new Notice(policy, "REQUIRED".equals(policy) ? NOTICE_VERSION : null, "REQUIRED".equals(policy) ? NOTICE_TEXT : null));
    }

    /** The order transaction must use READ_COMMITTED and keep these locks until its snapshot is saved. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY,
            isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
            noRollbackFor = IllegalArgumentException.class)
    public Snapshot requireCurrent(long tenant, long member, String quoteId) {
        if (quoteId == null || !quoteId.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("报价不存在");
        var rows = db.queryForList("SELECT request_json,snapshot_json,retail_notice_policy FROM cocoflash_checkout_quote WHERE id=? AND tenant_id=? AND member_id=? FOR UPDATE", quoteId, tenant, member);
        if (rows.size() != 1) throw new IllegalArgumentException("报价不存在");
        var row = rows.get(0);
        QuoteRequest request = read((String) row.get("request_json"), QuoteRequest.class);
        db.queryForList("SELECT id FROM cocoflash_buyer_subject WHERE tenant_id=? AND member_id=? FOR UPDATE", tenant, member);
        db.queryForList("SELECT id FROM cocoflash_buyer_application WHERE tenant_id=? AND member_id=? FOR UPDATE", tenant, member);
        db.queryForList("SELECT tenant_id FROM cocoflash_checkout_rule WHERE tenant_id=? FOR UPDATE", tenant);
        db.queryForList("SELECT id FROM yshop_user_address WHERE (tenant_id=? OR tenant_id IS NULL) AND uid=? AND id=? FOR UPDATE", tenant, member, request.addressId());
        for (RequestedLine line : request.lines()) {
            db.queryForList("SELECT p.product_id FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id WHERE p.tenant_id=? AND s.sku_id=? FOR UPDATE", tenant, line.skuId());
        }
        Snapshot original = read((String) row.get("snapshot_json"), Snapshot.class);
        Snapshot latest = calculate(tenant, member, request);
        if (!original.equals(latest) || !latest.canSubmit() || !Objects.equals(row.get("retail_notice_policy"),noticeFingerprint(noticePolicy(tenant,latest)))) throw new IllegalArgumentException("商品、资格或结算规则已变化，请重新确认");
        return original;
    }

    private static String noticeFingerprint(String policy) { return "REQUIRED".equals(policy) ? policy+":"+NOTICE_VERSION : policy; }

    public String noticePolicy(long tenant, Snapshot snapshot) {
        if (!"RETAIL".equals(snapshot.role())) return "NONE";
        boolean lens = false;
        for (var line : snapshot.lines()) {
            var kinds = db.queryForList("SELECT retail_product_kind FROM cocoflash_catalog_product WHERE tenant_id=? AND product_id=?", String.class, tenant, line.productId());
            if (kinds.size()!=1 || !Set.of("SEALED_LENS","ACCESSORY").contains(kinds.get(0))) return "UNKNOWN";
            if ("SEALED_LENS".equals(kinds.get(0))) lens = true;
        }
        return lens ? "REQUIRED" : "NONE";
    }

    private QuoteRequest normalize(QuoteRequest request) {
        if (request == null || request.addressId() < 1 || request.lines() == null || request.lines().isEmpty() || request.lines().size() > 200)
            throw new IllegalArgumentException("请选择商品和收货地址");
        var counts = new TreeMap<Long, Integer>();
        try {
            for (var line : request.lines()) {
                if (line == null || line.skuId() < 1 || line.boxes() < 1) throw new IllegalArgumentException("盒数必须是正整数");
                counts.merge(line.skuId(), line.boxes(), Math::addExact);
            }
        } catch (ArithmeticException e) { throw new IllegalArgumentException("盒数超出允许范围"); }
        var lines = counts.entrySet().stream().map(e -> new RequestedLine(e.getKey(), e.getValue())).toList();
        return new QuoteRequest(request.addressId(), lines, request.previousQuoteId());
    }

    private Snapshot calculate(long tenant, long member, QuoteRequest request) {
        Integer activeMember = db.queryForObject("SELECT COUNT(*) FROM yshop_user WHERE id=? AND tenant_id=? AND deleted=0 AND status=0", Integer.class, member, tenant);
        if (!Integer.valueOf(1).equals(activeMember)) throw new IllegalArgumentException("会员身份不可用");
        var addresses = db.queryForList("SELECT real_name,address,phone,province,city,district,detail,post_code FROM yshop_user_address WHERE id=? AND uid=? AND (tenant_id=? OR tenant_id IS NULL) AND deleted=0",
                request.addressId(), member, tenant);
        if (addresses.size() != 1) throw new IllegalArgumentException("收货地址不存在或不属于当前账号");
        var address = new TreeMap<String, Object>();
        addresses.get(0).forEach((key, value) -> address.put(key, value == null ? "" : value.toString()));
        var buyer = buyers.effectiveBuyer(tenant, member);
        var products = catalog.customer(tenant, null, null, buyer.role());
        var skuMap = new HashMap<Long, Map<String, Object>>();
        var productMap = new HashMap<Long, Map<String, Object>>();
        for (var product : products) {
            for (Object item : (List<?>) product.get("skus")) {
                @SuppressWarnings("unchecked") var sku = (Map<String, Object>) item;
                long id = ((Number) sku.get("id")).longValue();
                skuMap.put(id, sku);
                productMap.put(id, product);
            }
        }
        Rule rule = rule(tenant);
        var lines = new ArrayList<QuoteLine>();
        int eligibleBoxes = 0;
        long goods = 0;
        boolean allBuyable = true;
        try {
            for (var selected : request.lines()) {
                var sku = skuMap.get(selected.skuId());
                if (sku == null) {
                    lines.add(new QuoteLine(selected.skuId(), 0, "", Map.of(), null, null, selected.boxes(), null, null, null, false, "商品已下架或规格不可购买"));
                    allBuyable = false;
                    continue;
                }
                var product = productMap.get(selected.skuId());
                Integer price = (Integer) sku.get("priceFen");
                Long stock = sku.get("availableBoxes") == null ? null : ((Number) sku.get("availableBoxes")).longValue();
                String reason = (String) sku.get("reason");
                if (reason.isEmpty() && stock < selected.boxes()) reason = "库存不足，缺 " + (selected.boxes() - stock) + " 盒";
                boolean buyable = reason.isEmpty();
                Long lineFen = price == null ? null : Math.multiplyExact((long) price, selected.boxes());
                if (lineFen != null && lineFen > 9_007_199_254_740_991L) throw new ArithmeticException("amount exceeds exact client range");
                if (buyable) {
                    eligibleBoxes = Math.addExact(eligibleBoxes, selected.boxes());
                    goods = Math.addExact(goods, lineFen);
                } else allBuyable = false;
                @SuppressWarnings("unchecked") var values = (Map<String, String>) sku.get("values");
                var identity = db.queryForList("SELECT p.product_id AS original_product_id, CONVERT(i.erp_instance USING utf8mb4) AS erp_instance, CONVERT(i.erp_sku_id USING utf8mb4) AS erp_sku_id FROM cocoflash_erp_sku_identity i JOIN cocoflash_catalog_sku s ON s.sku_id=i.sku_id JOIN cocoflash_catalog_product p ON p.product_id=s.product_id WHERE i.sku_id=? AND p.tenant_id=?", selected.skuId(), tenant);
                if (identity.size() != 1) throw new IllegalArgumentException("规格缺少货源编号");
                lines.add(new QuoteLine(selected.skuId(), ((Number) identity.get(0).get("original_product_id")).longValue(), (String) product.get("displayName"),
                        values, (String) identity.get(0).get("erp_instance"), (String) identity.get(0).get("erp_sku_id"),
                        selected.boxes(), price, lineFen, stock, buyable, reason));
            }
            int missing = rule != null && "WHOLESALE".equals(buyer.role()) ? Math.max(0, rule.wholesaleMinimum() - eligibleBoxes) : 0;
            String reason = rule == null ? "结算规则尚未设置" : !allBuyable ? "请调整暂不可购买的商品" : missing > 0 ? "批发还差 " + missing + " 盒" : "";
            Long total = rule == null ? null : Math.addExact(goods, rule.freightFen());
            if (total != null && total > 9_007_199_254_740_991L) throw new ArithmeticException("amount exceeds exact client range");
            return new Snapshot(buyer.role(), buyer.subjectId(), buyer.state(), buyer.validUntil(), request.addressId(),
                    address, rule == null ? null : rule.version(), rule == null ? null : rule.wholesaleMinimum(),
                    List.copyOf(lines), eligibleBoxes, missing, goods, rule == null ? null : rule.freightFen(), total, reason.isEmpty(), reason, rule != null && ("STORE".equals(buyer.role()) || "WHOLESALE".equals(buyer.role())) ? rule.procurementReturnDays() : null);
        } catch (ArithmeticException e) { throw new IllegalArgumentException("商品数量或金额超出允许范围"); }
    }

    private Snapshot loadSnapshot(long tenant, long member, String id) {
        return read((String) owned(tenant, member, id).get("snapshot_json"), Snapshot.class);
    }

    private Map<String, Object> owned(long tenant, long member, String id) {
        if (id == null || !id.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("报价不存在");
        var rows = db.queryForList("SELECT request_json,snapshot_json,retail_notice_policy FROM cocoflash_checkout_quote WHERE id=? AND tenant_id=? AND member_id=?", id, tenant, member);
        if (rows.size() != 1) throw new IllegalArgumentException("报价不存在");
        return rows.get(0);
    }

    private String write(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException("报价无法保存", e); }
    }

    private <T> T read(String value, Class<T> type) {
        try { return json.readValue(value, type); } catch (JsonProcessingException e) { throw new IllegalStateException("报价无法读取", e); }
    }
}
