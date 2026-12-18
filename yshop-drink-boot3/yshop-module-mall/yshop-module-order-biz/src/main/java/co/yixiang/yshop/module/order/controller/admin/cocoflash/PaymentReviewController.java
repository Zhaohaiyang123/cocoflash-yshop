package co.yixiang.yshop.module.order.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.LocalPaymentService;
import co.yixiang.yshop.module.order.service.cocoflash.PurchaseOrderStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/order/cocoflash/payment")
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
public class PaymentReviewController {
    private final LocalPaymentService payments;
    private final long tenant;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final PurchaseOrderStore orders;
    public record Decision(String orderNo,String decision,String reason) {}
    public PaymentReviewController(LocalPaymentService payments, PurchaseOrderStore orders, org.springframework.jdbc.core.JdbcTemplate db, @Value("${cocoflash.catalog.tenant-id}") long tenant) { this.payments=payments;this.orders=orders;this.db=db;this.tenant=tenant; }
    public record Page(java.util.List<PurchaseOrderStore.OrderView> list, long total) {}
    @GetMapping("/qualification-review/page") @PreAuthorize("@ss.hasPermission('member:qualification:review') and @ss.hasPermission('order:store-order:query')")
    public CommonResult<Page> page(@RequestParam(defaultValue="1") int pageNo, @RequestParam(defaultValue="20") int pageSize, @RequestHeader(value="tenant-id",required=false) Long requestedTenant) {
        staff(requestedTenant);
        if (pageNo<1 || pageSize<1 || pageSize>100) return CommonResult.error(400,"页码不正确");
        var rows=db.queryForList("SELECT order_no,member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND (state='QUALIFICATION_HOLD' OR (state IN ('REVIEW_ALLOWED','REFUND_PENDING') AND EXISTS (SELECT 1 FROM cocoflash_payment_review r WHERE r.tenant_id=cocoflash_purchase_order.tenant_id AND r.order_no=cocoflash_purchase_order.order_no))) ORDER BY updated_at DESC,order_no DESC LIMIT ? OFFSET ?",tenant,pageSize,(long)(pageNo-1)*pageSize);
        long total=db.queryForObject("SELECT COUNT(*) FROM cocoflash_purchase_order WHERE tenant_id=? AND (state='QUALIFICATION_HOLD' OR (state IN ('REVIEW_ALLOWED','REFUND_PENDING') AND EXISTS (SELECT 1 FROM cocoflash_payment_review r WHERE r.tenant_id=cocoflash_purchase_order.tenant_id AND r.order_no=cocoflash_purchase_order.order_no)))",Long.class,tenant);
        return success(new Page(rows.stream().map(r -> orders.get(tenant,((Number)r.get("member_id")).longValue(),(String)r.get("order_no"))).toList(),total));
    }
    @GetMapping("/qualification-review/detail") @PreAuthorize("@ss.hasPermission('member:qualification:review') and @ss.hasPermission('order:store-order:query')")
    public CommonResult<?> detail(@RequestParam String orderNo,@RequestHeader(value="tenant-id",required=false) Long requestedTenant) {
        staff(requestedTenant);
        var rows=db.queryForList("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",tenant,orderNo);
        if (rows.size()!=1) return CommonResult.error(400,"订单不存在");
        long member=((Number)rows.get(0).get("member_id")).longValue();
        var subjects=db.queryForList("SELECT id,business_name,buyer_role,state,valid_until FROM cocoflash_buyer_subject WHERE tenant_id=? AND member_id=?",tenant,member);
        var reviews=db.queryForList("SELECT actor_id,decision,reason,created_at FROM cocoflash_payment_review WHERE tenant_id=? AND order_no=? ORDER BY id",tenant,orderNo);
        return success(java.util.Map.of("order",orders.get(tenant,member,orderNo),"subjects",subjects,"reviews",reviews));
    }
    @PostMapping("/qualification-review/refresh") @PreAuthorize("@ss.hasPermission('member:qualification:review') and @ss.hasPermission('order:store-order:query')")
    public CommonResult<?> refresh(@RequestParam String orderNo, @RequestHeader(value="tenant-id",required=false) Long requestedTenant) {
        staff(requestedTenant);
        var rows=db.queryForList("SELECT o.member_id FROM cocoflash_purchase_order o WHERE o.tenant_id=? AND o.order_no=? AND EXISTS (SELECT 1 FROM cocoflash_payment_review r WHERE r.tenant_id=o.tenant_id AND r.order_no=o.order_no)",tenant,orderNo);
        if (rows.size()!=1) return CommonResult.error(400,"订单没有核实记录");
        try { return success(payments.refresh(tenant,((Number)rows.get(0).get("member_id")).longValue(),orderNo)); }
        catch (IllegalArgumentException | IllegalStateException e) { return CommonResult.error(400,e.getMessage()); }
    }
    private void staff(Long requestedTenant) {
        var u=SecurityFrameworkUtils.getLoginUser();
        if (u==null || u.getId()==null || !UserTypeEnum.ADMIN.getValue().equals(u.getUserType()) || (u.getTenantId()!=null && u.getTenantId()!=tenant) || (requestedTenant!=null && requestedTenant!=tenant)) throw new AccessDeniedException("员工身份不可用");
        Integer n=db.queryForObject("SELECT COUNT(*) FROM system_users WHERE id=? AND tenant_id=? AND status=0 AND deleted=0",Integer.class,u.getId(),tenant);
        if (!Integer.valueOf(1).equals(n)) throw new AccessDeniedException("员工身份不可用");
    }
    @PostMapping("/qualification-review") @PreAuthorize("@ss.hasPermission('member:qualification:review') and @ss.hasPermission('order:store-order:query')")
    public CommonResult<PurchaseOrderStore.OrderView> review(@RequestBody Decision request, @RequestHeader(value="tenant-id",required=false) Long requestedTenant) {
        staff(requestedTenant);
        var user=SecurityFrameworkUtils.getLoginUser();
        if (user==null || user.getId()==null || !UserTypeEnum.ADMIN.getValue().equals(user.getUserType()) ||
                (user.getTenantId()!=null && user.getTenantId()!=tenant)) throw new AccessDeniedException("员工身份不可用");
        try { return success(payments.review(tenant,user.getId(),request.orderNo(),request.decision(),request.reason())); }
        catch (IllegalArgumentException | IllegalStateException e) { return CommonResult.error(400,e.getMessage()); }
    }
}
