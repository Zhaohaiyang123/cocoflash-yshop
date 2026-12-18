package co.yixiang.yshop.module.member.service.cocoflash;

import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class BuyerPrincipal {
    private final JdbcTemplate db;
    private final long tenant;

    public BuyerPrincipal(JdbcTemplate db, @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.db = db;
        this.tenant = tenant;
    }

    public long tenant() { return tenant; }

    public long member() { return principal(UserTypeEnum.MEMBER.getValue(), "yshop_user"); }
    public long staff() { return principal(UserTypeEnum.ADMIN.getValue(), "system_users"); }

    private long principal(int type, String table) {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || user.getId() == null || !Integer.valueOf(type).equals(user.getUserType()) ||
                (user.getTenantId() != null && user.getTenantId() != tenant))
            throw new AccessDeniedException("身份不可用");
        Integer count = db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id=? AND tenant_id=? AND deleted=0 AND status=0",
                Integer.class, user.getId(), tenant);
        if (!Integer.valueOf(1).equals(count)) throw new AccessDeniedException("身份不可用");
        return user.getId();
    }
}
