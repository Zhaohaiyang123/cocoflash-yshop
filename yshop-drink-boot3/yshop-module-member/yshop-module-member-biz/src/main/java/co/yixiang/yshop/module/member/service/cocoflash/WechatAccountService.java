package co.yixiang.yshop.module.member.service.cocoflash;

import co.yixiang.yshop.framework.tenant.core.context.TenantContextHolder;
import co.yixiang.yshop.module.member.dal.dataobject.user.MemberUserDO;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.dao.DataIntegrityViolationException;
import java.sql.Statement;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

@Service
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class WechatAccountService {
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final long tenant;

    public WechatAccountService(JdbcTemplate db, PasswordEncoder passwords,
                                @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.db = db;
        this.passwords = passwords;
        this.tenant = tenant;
    }

    public long tenant() { return tenant; }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("账号暂时无法登录，请联系工作人员核实");
    }

    @Transactional(rollbackFor = Exception.class)
    public MemberUserDO bind(String openid, String phone, String ip) {
        if (!Objects.equals(TenantContextHolder.getTenantId(), tenant) || TenantContextHolder.isIgnore()
                || openid == null || openid.isBlank() || openid.length() > 100
                || phone == null || !phone.matches("1[0-9]{10}")) throw denied();
        db.update("INSERT INTO cocoflash_wx_account_lock (tenant_id) VALUES (?) ON DUPLICATE KEY UPDATE tenant_id=VALUES(tenant_id)", tenant);
        db.queryForObject("SELECT tenant_id FROM cocoflash_wx_account_lock WHERE tenant_id=? FOR UPDATE", Long.class, tenant);
        List<Long> phoneOwners = db.queryForList("SELECT id FROM yshop_user WHERE tenant_id=? AND mobile=?", Long.class, tenant, phone);
        List<Long> routineOwners = db.queryForList("SELECT id FROM yshop_user WHERE tenant_id=? AND BINARY routine_openid=BINARY ?", Long.class, tenant, openid);
        List<Long> verifiedOwners = db.queryForList("SELECT member_id FROM cocoflash_wx_account WHERE tenant_id=? AND openid=?", Long.class, tenant, openid.getBytes(StandardCharsets.UTF_8));
        List<Long> socialOwners = db.queryForList("SELECT b.user_id FROM system_social_user s JOIN system_social_user_bind b ON b.social_user_id=s.id AND b.tenant_id=s.tenant_id WHERE s.tenant_id=? AND s.type=34 AND BINARY s.openid=BINARY ? AND b.user_type=1 AND b.social_type=34", Long.class, tenant, openid);
        if (phoneOwners.size() > 1 || routineOwners.size() > 1 || verifiedOwners.size() > 1 || socialOwners.size() > 1) throw denied();
        Long owner = phoneOwners.isEmpty() ? null : phoneOwners.get(0);
        if (owner == null && (!routineOwners.isEmpty() || !verifiedOwners.isEmpty() || !socialOwners.isEmpty())) throw denied();
        if (owner != null && ((!routineOwners.isEmpty() && !owner.equals(routineOwners.get(0)))
                || (!verifiedOwners.isEmpty() && !owner.equals(verifiedOwners.get(0)))
                || (!socialOwners.isEmpty() && !owner.equals(socialOwners.get(0))))) throw denied();
        if (owner == null) {
            KeyHolder key = new GeneratedKeyHolder();
            try {
                db.update(connection -> {
                    var statement = connection.prepareStatement("INSERT INTO yshop_user (tenant_id, username, mobile, nickname, password, status, deleted, register_ip, login_type) VALUES (?,?,?,?,?,0,0,?,?)", Statement.RETURN_GENERATED_KEYS);
                    statement.setLong(1, tenant); statement.setString(2, phone); statement.setString(3, phone);
                    statement.setString(4, "CocoFlash"); statement.setString(5, passwords.encode(UUID.randomUUID().toString()));
                    statement.setString(6, ip); statement.setString(7, "routine"); return statement;
                }, key);
            } catch (DataIntegrityViolationException ex) { throw denied(); }
            if (key.getKey() == null) throw denied();
            owner = key.getKey().longValue();
        }
        List<MemberUserDO> candidates = db.query("SELECT id, mobile, routine_openid, status, deleted FROM yshop_user WHERE tenant_id=? AND id=? FOR UPDATE", (rs, row) -> {
            MemberUserDO u = new MemberUserDO(); u.setId(rs.getLong("id")); u.setMobile(rs.getString("mobile"));
            u.setRoutineOpenid(rs.getString("routine_openid"));
            int status = rs.getInt("status"); u.setStatus(rs.wasNull() ? null : status);
            boolean deleted = rs.getBoolean("deleted"); u.setDeleted(rs.wasNull() ? null : deleted); return u;
        }, tenant, owner);
        if (candidates.size() != 1) throw denied();
        MemberUserDO user = candidates.get(0);
        if (!Boolean.FALSE.equals(user.getDeleted()) || !Integer.valueOf(0).equals(user.getStatus()) || !phone.equals(user.getMobile())
                || (user.getRoutineOpenid() != null && !user.getRoutineOpenid().isBlank() && !openid.equals(user.getRoutineOpenid()))) throw denied();
        Integer conflicts = db.queryForObject("SELECT COUNT(*) FROM cocoflash_wx_account WHERE tenant_id=? AND member_id=? AND openid<>?", Integer.class, tenant, owner, openid.getBytes(StandardCharsets.UTF_8));
        Integer socialConflicts = db.queryForObject("SELECT COUNT(*) FROM system_social_user_bind b LEFT JOIN system_social_user s ON s.id=b.social_user_id AND s.tenant_id=b.tenant_id WHERE b.tenant_id=? AND b.user_id=? AND b.user_type=1 AND b.social_type=34 AND (s.id IS NULL OR s.type<>34 OR BINARY s.openid<>BINARY ? OR s.deleted<>0 OR b.deleted<>0)", Integer.class, tenant, owner, openid);
        if (conflicts == null || conflicts != 0 || socialConflicts == null || socialConflicts != 0) throw denied();
        db.update("UPDATE yshop_user SET routine_openid=? WHERE tenant_id=? AND id=?", openid, tenant, owner);
        if (verifiedOwners.isEmpty()) db.update("INSERT INTO cocoflash_wx_account (tenant_id, openid, member_id) VALUES (?,?,?)", tenant, openid.getBytes(StandardCharsets.UTF_8), owner);
        user.setRoutineOpenid(openid);
        return user;
    }
}
