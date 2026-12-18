package co.yixiang.yshop.module.order.controller.app.cocoflash;

import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.annotations.PreAuthenticated;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.CheckoutQuoteService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/order/cocoflash")
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class CheckoutAppController {
    private final CheckoutQuoteService quotes;
    private final long tenant;

    public CheckoutAppController(CheckoutQuoteService quotes, @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.quotes = quotes;
        this.tenant = tenant;
    }

    @PostMapping("/quote")
    @PreAuthenticated
    public CommonResult<CheckoutQuoteService.QuoteResponse> quote(@RequestBody CheckoutQuoteService.QuoteRequest request) {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || !UserTypeEnum.MEMBER.getValue().equals(user.getUserType()) || user.getId() == null
                || (user.getTenantId() != null && user.getTenantId() != tenant)) throw new AccessDeniedException("Buyer required");
        try { return success(quotes.quote(tenant, user.getId(), request)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400, e.getMessage()); }
    }
}
