package co.yixiang.yshop.module.order.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.TransactionDeskService;
import co.yixiang.yshop.module.order.service.cocoflash.LedgerFinanceService;
import co.yixiang.yshop.module.order.service.cocoflash.OriginalRecoveryJob;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/order/cocoflash/desk")
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class TransactionDeskController {
    private final TransactionDeskService service;private final LedgerFinanceService finance;private final OriginalRecoveryJob recovery;private final JdbcTemplate db;private final long tenant;
    public TransactionDeskController(TransactionDeskService service,LedgerFinanceService finance,OriginalRecoveryJob recovery,JdbcTemplate db,@Value("${cocoflash.catalog.tenant-id}") long tenant){this.service=service;this.finance=finance;this.recovery=recovery;this.db=db;this.tenant=tenant;}
    private long staff() {
        var user=SecurityFrameworkUtils.getLoginUser();var request=co.yixiang.yshop.framework.web.core.util.WebFrameworkUtils.getRequest();
        String requested=request==null?null:request.getHeader("tenant-id");
        if(requested!=null && !requested.equals(Long.toString(tenant))) throw new AccessDeniedException("员工身份不可用");
        if(user==null || user.getId()==null || !UserTypeEnum.ADMIN.getValue().equals(user.getUserType()) || (user.getTenantId()!=null && user.getTenantId().longValue()!=tenant)) throw new AccessDeniedException("员工身份不可用");
        Integer found=db.queryForObject("SELECT COUNT(*) FROM system_users WHERE id=? AND tenant_id=? AND status=0 AND deleted=0",Integer.class,user.getId(),tenant);
        if(!Integer.valueOf(1).equals(found)) throw new AccessDeniedException("员工身份不可用");return user.getId();
    }
    @GetMapping("/search") @PreAuthorize("@ss.hasPermission('order:store-order:query')")
    public CommonResult<?> search(@RequestParam String kind,@RequestParam String value) {staff();try{return success(service.search(tenant,kind,value));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @GetMapping("/orders") @PreAuthorize("@ss.hasPermission('order:store-order:query')")
    public CommonResult<?> page(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {staff();try{return success(service.page(tenant,page,pageSize));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    public record DateRange(String from,String to) {}
    public record Assign(String orderNo,String kind,String issueKey,String reason) {}
    @GetMapping("/finance/statement") @PreAuthorize("@ss.hasPermission('cocoflash:ledger:finance')")
    public CommonResult<?> statement(@RequestParam String from,@RequestParam String to,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="50") int pageSize) {staff();try{return success(finance.statement(tenant,from,to,page,pageSize));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @PostMapping("/finance/reconcile") @PreAuthorize("@ss.hasPermission('cocoflash:ledger:finance')")
    public CommonResult<?> reconcile(@RequestBody DateRange range) {long actor=staff();try{return success(finance.reconcile(tenant,actor,range.from(),range.to()));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @GetMapping("/finance/exceptions") @PreAuthorize("@ss.hasPermission('cocoflash:ledger:finance')")
    public CommonResult<?> exceptions(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="50") int pageSize) {staff();try{return success(finance.exceptions(tenant,page,pageSize));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @GetMapping("/finance/audit") @PreAuthorize("@ss.hasPermission('cocoflash:ledger:finance')")
    public CommonResult<?> financeAudit(@RequestParam String orderNo,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="50") int pageSize) {staff();try{return success(finance.financeAudit(tenant,orderNo,page,pageSize));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @PostMapping("/exceptions/assign") @PreAuthorize("@ss.hasPermission('cocoflash:ledger:recover')")
    public CommonResult<?> assign(@RequestBody Assign request) {long actor=staff();try{finance.assign(tenant,actor,request.orderNo(),request.kind(),request.issueKey(),request.reason());return success(true);}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}

    public record Retry(String orderNo,String reason) {}
    @PostMapping("/retry") @PreAuthorize("@ss.hasPermission('cocoflash:ledger:recover')")
    public CommonResult<?> retry(@RequestBody Retry request) {long actor=staff();try{var result=recovery.retry(actor,request.orderNo(),request.reason());return success(java.util.Map.of("orderNo",result.orderNo(),"state",result.state(),"reason",result.reason()));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}

    @GetMapping("/operations/exceptions") @PreAuthorize("@ss.hasPermission('order:store-order:query')")
    public CommonResult<?> operationsExceptions(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="50") int pageSize) {staff();try{return success(finance.operationsExceptions(tenant,page,pageSize));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}
    @GetMapping("/audit") @PreAuthorize("@ss.hasPermission('order:store-order:query')")
    public CommonResult<?> audit(@RequestParam String orderNo,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="50") int pageSize) {staff();try{return success(finance.audit(tenant,orderNo,page,pageSize));}catch(IllegalArgumentException e){return CommonResult.error(400,e.getMessage());}}

}
