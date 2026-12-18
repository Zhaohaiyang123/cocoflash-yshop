package co.yixiang.yshop.module.order.controller.app.cocoflash;
import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.annotations.PreAuthenticated;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.OrdinaryAfterSaleService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;
@RestController
@RequestMapping("/order/cocoflash/after-sales")
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class OrdinaryAfterSaleController {
    private final OrdinaryAfterSaleService service; private final JdbcTemplate db; private final long tenant;
    public OrdinaryAfterSaleController(OrdinaryAfterSaleService service,JdbcTemplate db,@Value("${cocoflash.catalog.tenant-id}") long tenant) {this.service=service;this.db=db;this.tenant=tenant;}
    private long member() {
        var user=SecurityFrameworkUtils.getLoginUser();
        var request=co.yixiang.yshop.framework.web.core.util.WebFrameworkUtils.getRequest();
        String requested=request==null?null:request.getHeader("tenant-id");
        if(requested!=null && !requested.equals(Long.toString(tenant))) throw new AccessDeniedException("会员身份不可用");
        if(user==null || user.getId()==null || !UserTypeEnum.MEMBER.getValue().equals(user.getUserType()) || (user.getTenantId()!=null && user.getTenantId()!=tenant)) throw new AccessDeniedException("会员身份不可用");
        Integer count=db.queryForObject("SELECT COUNT(*) FROM yshop_user WHERE id=? AND tenant_id=? AND deleted=0 AND status=0",Integer.class,user.getId(),tenant);
        if(!Integer.valueOf(1).equals(count)) throw new AccessDeniedException("会员身份不可用");return user.getId();
    }
    @PostMapping("/apply") @PreAuthenticated
    public CommonResult<Object> apply(@RequestBody OrdinaryAfterSaleService.Apply req) {
        try {
            var result=service.apply(tenant,member(),req);
            if (result.containsKey("_rejected")) return CommonResult.error(422,(String)result.get("_rejected"));
            return success(result);
        } catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }
    @GetMapping("/overview") @PreAuthenticated public CommonResult<Object> overview(@RequestParam String orderNo) {try{return success(service.overview(tenant,member(),orderNo));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @GetMapping("/list") @PreAuthenticated public CommonResult<Object> list(@RequestParam String orderNo) {try{return success(service.list(tenant,member(),orderNo));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @GetMapping("/detail") @PreAuthenticated public CommonResult<Object> detail(@RequestParam String afterSaleNo) {try{return success(service.detail(tenant,member(),afterSaleNo));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @PostMapping("/tracking") @PreAuthenticated public CommonResult<Object> tracking(@RequestBody OrdinaryAfterSaleService.Tracking req) {try{return success(service.tracking(tenant,member(),req));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @PostMapping("/refresh") @PreAuthenticated public CommonResult<Object> refresh(@RequestBody OrdinaryAfterSaleService.Identity req) {try{return success(service.refresh(tenant,member(),req.afterSaleNo()));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
}
