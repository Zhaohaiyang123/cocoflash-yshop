package co.yixiang.yshop.module.order.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.framework.web.core.util.WebFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.OrdinaryAfterSaleService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/order/cocoflash/after-sales")
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class StoreAfterSaleController {
    private final OrdinaryAfterSaleService service; private final JdbcTemplate db; private final long tenant;
    public StoreAfterSaleController(OrdinaryAfterSaleService service,JdbcTemplate db,@Value("${cocoflash.catalog.tenant-id}") long tenant) {this.service=service;this.db=db;this.tenant=tenant;}
    private long staff() {
        var u=SecurityFrameworkUtils.getLoginUser(); var request=WebFrameworkUtils.getRequest();
        String requested=request==null?null:request.getHeader("tenant-id");
        if (requested!=null && !requested.equals(Long.toString(tenant))) throw new AccessDeniedException("员工身份不可用");
        if (u==null || u.getId()==null || !UserTypeEnum.ADMIN.getValue().equals(u.getUserType()) || (u.getTenantId()!=null && u.getTenantId().longValue()!=tenant)) throw new AccessDeniedException("员工身份不可用");
        Integer count=db.queryForObject("SELECT COUNT(*) FROM system_users WHERE id=? AND tenant_id=? AND status=0 AND deleted=0",Integer.class,u.getId(),tenant);
        if(!Integer.valueOf(1).equals(count)) throw new AccessDeniedException("员工身份不可用"); return u.getId();
    }
    @GetMapping("/page") @PreAuthorize("@ss.hasPermission('cocoflash:after-sale:query')")
    public CommonResult<?> page(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize,@RequestParam(defaultValue="") String state,@RequestParam(defaultValue="") String keyword) {staff();try{return success(service.staffPage(tenant,page,pageSize,state,keyword));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @GetMapping("/detail") @PreAuthorize("@ss.hasPermission('cocoflash:after-sale:query')")
    public CommonResult<?> detail(@RequestParam String afterSaleNo) {staff();try{return success(service.staffDetail(tenant,afterSaleNo));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @PostMapping("/verify-signature") @PreAuthorize("@ss.hasPermission('cocoflash:after-sale:query') and @ss.hasPermission('cocoflash:after-sale:review')")
    public CommonResult<?> verifySignature(@RequestBody OrdinaryAfterSaleService.VerifySignature req) {
        long actor=staff();
        try { return success(service.verifySignature(tenant,actor,req)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }
    @PostMapping("/review") @PreAuthorize("@ss.hasPermission('cocoflash:after-sale:query') and @ss.hasPermission('cocoflash:after-sale:review')")
    public CommonResult<?> review(@RequestBody OrdinaryAfterSaleService.Review req) {long actor=staff();try{return success(service.review(tenant,actor,req));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @PostMapping("/resolve") @PreAuthorize("@ss.hasPermission('cocoflash:after-sale:query') and @ss.hasPermission('cocoflash:after-sale:review')")
    public CommonResult<?> resolve(@RequestBody OrdinaryAfterSaleService.Resolution req) {
        long actor=staff();
        try { return success(service.resolve(tenant,actor,req)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }
    @PostMapping("/refund") @PreAuthorize("@ss.hasPermission('cocoflash:after-sale:query') and @ss.hasPermission('cocoflash:after-sale:refund')")
    public CommonResult<?> refund(@RequestBody OrdinaryAfterSaleService.RefundRequest req) {long actor=staff();try{return success(service.issue(tenant,actor,req));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @PostMapping("/refresh") @PreAuthorize("@ss.hasPermission('cocoflash:after-sale:query')")
    public CommonResult<?> refresh(@RequestBody OrdinaryAfterSaleService.StaffIdentity req) {staff();try{return success(service.staffRefresh(tenant,req));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
}
