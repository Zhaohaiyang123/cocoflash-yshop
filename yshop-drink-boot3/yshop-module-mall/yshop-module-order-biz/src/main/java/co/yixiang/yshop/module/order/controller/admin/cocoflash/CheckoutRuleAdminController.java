package co.yixiang.yshop.module.order.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.CheckoutQuoteService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/order/cocoflash/rule")
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class CheckoutRuleAdminController {
    private final CheckoutQuoteService quotes;
    private final long tenant;

    public CheckoutRuleAdminController(CheckoutQuoteService quotes, @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.quotes = quotes;
        this.tenant = tenant;
    }

    private long actor(Long requestedTenant) {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || user.getId() == null || !co.yixiang.yshop.framework.common.enums.UserTypeEnum.ADMIN.getValue().equals(user.getUserType()) || (user.getTenantId() != null && user.getTenantId() != tenant) || (requestedTenant != null && requestedTenant != tenant))
            throw new AccessDeniedException("Settings tenant mismatch");
        return user.getId();
    }

    @GetMapping
    @PreAuthorize("@ss.hasPermission('infra:config:query')")
    public CommonResult<CheckoutQuoteService.Rule> get(@RequestHeader(value="tenant-id", required=false) Long requestedTenant) {
        actor(requestedTenant);
        return success(quotes.rule(tenant));
    }

    @GetMapping("/history")
    @PreAuthorize("@ss.hasPermission('infra:config:query')")
    public CommonResult<java.util.List<CheckoutQuoteService.Rule>> history(@RequestHeader(value="tenant-id", required=false) Long requestedTenant) {
        actor(requestedTenant);
        return success(quotes.ruleHistory(tenant));
    }

    @PutMapping
    @PreAuthorize("@ss.hasPermission('infra:config:update')")
    public CommonResult<CheckoutQuoteService.Rule> update(@RequestBody CheckoutQuoteService.RuleRequest request, @RequestHeader(value="tenant-id", required=false) Long requestedTenant) {
        try { return success(quotes.updateRule(tenant, actor(requestedTenant), request)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400, e.getMessage()); }
    }
}
