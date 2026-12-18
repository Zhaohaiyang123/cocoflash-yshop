package co.yixiang.yshop.module.order.controller.app.cocoflash;

import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.annotations.PreAuthenticated;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.PurchaseOrderService;
import co.yixiang.yshop.module.order.service.cocoflash.BuyerOrderCenter;
import co.yixiang.yshop.module.order.service.cocoflash.LocalPaymentService;
import co.yixiang.yshop.module.order.service.cocoflash.PurchaseOrderStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/order/cocoflash")
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
public class PurchaseOrderAppController {
    private final PurchaseOrderService orders;
    private final JdbcTemplate db;
    private final BuyerOrderCenter center;
    private final co.yixiang.yshop.module.order.service.cocoflash.ShipmentReadback shipments;
    private final LocalPaymentService payments;
    private co.yixiang.yshop.module.order.service.cocoflash.NativeShipmentBridge nativeShipments;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setNativeShipments(co.yixiang.yshop.module.order.service.cocoflash.NativeShipmentBridge bridge) { this.nativeShipments=bridge; }
    private final long tenant;

    public PurchaseOrderAppController(PurchaseOrderService orders, JdbcTemplate db, BuyerOrderCenter center, LocalPaymentService payments, co.yixiang.yshop.module.order.service.cocoflash.ShipmentReadback shipments,
                                      @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.orders = orders;
        this.center = center;
        this.shipments = shipments;
        this.payments = payments;
        this.db = db;
        this.tenant = tenant;
    }

    private long member() {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || user.getId() == null || !UserTypeEnum.MEMBER.getValue().equals(user.getUserType()) ||
                (user.getTenantId() != null && user.getTenantId() != tenant)) throw new AccessDeniedException("会员身份不可用");
        Integer count = db.queryForObject("SELECT COUNT(*) FROM yshop_user WHERE id=? AND tenant_id=? AND deleted=0 AND status=0",
                Integer.class,user.getId(),tenant);
        if (!Integer.valueOf(1).equals(count)) throw new AccessDeniedException("会员身份不可用");
        return user.getId();
    }

    private long centerMember() {
        var request = co.yixiang.yshop.framework.web.core.util.WebFrameworkUtils.getRequest();
        String requested = request == null ? null : request.getHeader("tenant-id");
        if (requested != null && !Long.toString(tenant).equals(requested)) throw new AccessDeniedException("会员身份不可用");
        return member();
    }

    @GetMapping("/center") @PreAuthenticated
    public CommonResult<BuyerOrderCenter.Page> center(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int pageSize, @RequestParam(defaultValue="ALL") String filter,
            @RequestParam(defaultValue="") String q) {
        try { return success(center.page(tenant,centerMember(),page,pageSize,filter,q)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @GetMapping("/center/detail") @PreAuthenticated
    public CommonResult<BuyerOrderCenter.Entry> centerDetail(@RequestParam String orderNo) {
        try { return success(center.detail(tenant,centerMember(),orderNo)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @PostMapping("/center/confirm") @PreAuthenticated
    public CommonResult<BuyerOrderCenter.Entry> confirmReceipt(@RequestBody BuyerOrderCenter.Confirm request) {
        try { return success(center.confirm(tenant,centerMember(),request)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @PostMapping("/center/review") @PreAuthenticated
    public CommonResult<BuyerOrderCenter.Entry> review(@RequestBody BuyerOrderCenter.Rate request) {
        try { return success(center.review(tenant,centerMember(),request)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @PostMapping("/submit") @PreAuthenticated
    public CommonResult<Object> submit(@RequestBody PurchaseOrderService.SubmitRequest request) {
        try { return success(orders.submit(tenant,member(),request)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @GetMapping("/shipment") @PreAuthenticated
    public CommonResult<co.yixiang.yshop.module.order.service.cocoflash.ShipmentReadback.Result> shipment(@RequestParam String orderNo) {
        try { long owner=member(); return success(nativeShipments==null ? shipments.member(tenant,owner,orderNo) : nativeShipments.member(tenant,owner,orderNo)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @GetMapping("/detail") @PreAuthenticated
    public CommonResult<PurchaseOrderStore.OrderView> detail(@RequestParam String orderNo) {
        try {
            long member = member();
            var order = orders.detail(tenant,member,orderNo);
            return success("WAIT_PAY".equals(order.state()) || "PAYMENT_CHECK_PENDING".equals(order.state()) || "CANCEL_PENDING_PAYMENT_CHECK".equals(order.state()) ||
                    "PAID_PENDING_HANDOFF".equals(order.state()) || "REFUND_PENDING".equals(order.state())
                    ? payments.refresh(tenant,member,orderNo) : order);
        }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @GetMapping("/list") @PreAuthenticated
    public CommonResult<List<PurchaseOrderStore.OrderView>> list(@RequestParam(defaultValue = "1") int page,
                                                                @RequestParam(defaultValue = "20") int pageSize) {
        try { return success(orders.list(tenant,member(),page,pageSize)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    @PostMapping("/cancel") @PreAuthenticated
    public CommonResult<PurchaseOrderStore.OrderView> cancel(@RequestBody PurchaseOrderService.CancelRequest request) {
        try {
            if (request == null) throw new IllegalArgumentException("订单不存在");
            var order = orders.cancel(tenant,member(),request.orderNo());
            if ("CANCEL_PENDING_PAYMENT_CHECK".equals(order.state())) return success(payments.cancel(tenant,member(),request.orderNo()));
            return success(order);
        } catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }

    public record PaymentOrder(String orderNo) {}
    public record PaymentConfirm(String orderNo, String requestId) {}
    public record RestoreCart(String orderNo, String restoreKey) {}

    @PostMapping("/payment/prepare") @PreAuthenticated
    public CommonResult<LocalPaymentService.Prepare> prepare(@RequestBody PaymentOrder request) {
        try { return success(payments.prepare(tenant,member(),request.orderNo())); }
        catch (IllegalArgumentException | IllegalStateException e) { return CommonResult.error(400,e.getMessage()); }
    }
    @PostMapping("/payment/mock-confirm") @PreAuthenticated
    public CommonResult<PurchaseOrderStore.OrderView> confirm(@RequestBody PaymentConfirm request) {
        try { return success(payments.confirm(tenant,member(),request.orderNo(),request.requestId())); }
        catch (IllegalArgumentException | IllegalStateException e) { return CommonResult.error(400,e.getMessage()); }
    }
    @PostMapping("/payment/refresh") @PreAuthenticated
    public CommonResult<PurchaseOrderStore.OrderView> refresh(@RequestBody PaymentOrder request) {
        try { return success(payments.refresh(tenant,member(),request.orderNo())); }
        catch (IllegalArgumentException | IllegalStateException e) { return CommonResult.error(400,e.getMessage()); }
    }
    @PostMapping("/restore-cart") @PreAuthenticated
    public CommonResult<LocalPaymentService.CartResult> restore(@RequestBody RestoreCart request) {
        try { return success(payments.restore(tenant,member(),request.orderNo(),request.restoreKey())); }
        catch (IllegalArgumentException | IllegalStateException e) { return CommonResult.error(400,e.getMessage()); }
    }
}
