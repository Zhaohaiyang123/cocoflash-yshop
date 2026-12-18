package co.yixiang.yshop.module.order.service.cocoflash;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
public class PurchaseOrderService {
    public record SubmitRequest(String quoteId, String submissionKey, Boolean retailNoticeAccepted, String retailNoticeVersion) {}
    public record CancelRequest(String orderNo) {}
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(PurchaseOrderService.class);
    private final PurchaseOrderStore store;
    private final SupplierPort vendor;
    private JackyunSaleFlow nativeFlow;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setNativeFlow(JackyunSaleFlow flow) { this.nativeFlow=flow; }

    public PurchaseOrderService(PurchaseOrderStore store, SupplierPort vendor) {
        this.store = store;
        this.vendor = vendor;
    }

    public Object submit(long tenant, long member, SubmitRequest request) {
        if (vendor.isNative() && nativeFlow==null) return Map.of("code","NATIVE_ORDER_UNAVAILABLE","orderCreated",false,"message","下单暂未开放，请稍后再试");
        if (request == null) throw new IllegalArgumentException("下单信息不完整");
        var result = store.create(tenant,member,request.quoteId(),request.submissionKey(),request.retailNoticeAccepted(),request.retailNoticeVersion());
        if (!result.orderCreated()) return Map.of("code",result.code(),"orderCreated",false);
        if (vendor.isNative()) {
            try { nativeFlow.submit(tenant,member,result.orderNo(),"CF-ISOLATED-0002"); }
            catch (Exception e) { LOG.warn("Native submit pending ({})",e.getClass().getSimpleName()); }
            return store.get(tenant,member,result.orderNo());
        }
        return recover(tenant,member,result.orderNo());
    }

    public PurchaseOrderStore.OrderView detail(long tenant, long member, String orderNo) {
        return recover(tenant,member,orderNo);
    }

    public List<PurchaseOrderStore.OrderView> list(long tenant, long member, int page, int pageSize) {
        return store.list(tenant,member,page,pageSize).stream().map(order -> recover(tenant,member,order.orderNo())).toList();
    }

    public PurchaseOrderStore.OrderView cancel(long tenant, long member, String orderNo) {
        var order = store.requestCancel(tenant,member,orderNo);
        if ("CANCEL_REQUESTED".equals(order.state())) return recover(tenant,member,orderNo);
        return order;
    }

    private PurchaseOrderStore.OrderView recover(long tenant, long member, String orderNo) {
        var order = store.get(tenant,member,orderNo);
        if (vendor.isNative()) {
            if (nativeFlow==null || "HISTORIC_REVIEW".equals(order.state())) return order;
            try {
                if (Set.of("CANCEL_REQUESTED","RELEASE_PENDING").contains(order.state())) nativeFlow.release(tenant,member,orderNo);
                else if (Set.of("LOCK_PENDING","LOCK_UNKNOWN").contains(order.state())) nativeFlow.reconcile(tenant,member,orderNo);
            } catch (Exception e) { LOG.warn("Native recovery pending ({})",e.getClass().getSimpleName()); }
            return store.get(tenant,member,orderNo);
        }
        if (!Set.of("LOCK_PENDING", "LOCK_UNKNOWN", "CANCEL_REQUESTED", "RELEASE_PENDING").contains(order.state())) return order;
        String stage = "read";
        try {
            var sale = vendor.read(orderNo);
            if (sale == null) {
                if ("CANCEL_REQUESTED".equals(order.state())) {
                    stage = "cancel-barrier";
                    var barrier = vendor.blockOrRead(orderNo);
                    if (barrier.blocked()) return store.confirmCancelledBeforeSale(tenant,member,orderNo);
                    sale = barrier.sale();
                } else {
                    stage = "claim";
                    if (!store.claimSend(tenant,member,orderNo)) return store.get(tenant,member,orderNo);
                    stage = "create";
                    vendor.awaitCreateGate();
                    sale = vendor.createOrRead(orderNo,order.snapshot(),order.lines());
                    if (sale == null) return store.confirmCancelledBeforeSale(tenant,member,orderNo);
                    if ("LOSE_RESPONSE".equals(vendor.fault()))
                        return store.uncertain(tenant,member,orderNo,"锁货结果待按原单确认");
                }
            }
            stage = "confirm";
            var decision = store.decide(tenant,member,orderNo,sale);
            if ("UNKNOWN".equals(decision.action())) return store.uncertain(tenant,member,orderNo,"原单或锁货明细待核实");
            if (!"RELEASE".equals(decision.action())) return decision.order();
            stage = "release";
            var released = vendor.release(orderNo);
            return store.decide(tenant,member,orderNo,released).order();
        } catch (RuntimeException e) {
            LOG.warn("Local order recovery failed at {} ({})", stage, e.getClass().getSimpleName());
            return store.uncertain(tenant,member,orderNo,"货源暂不可用，正在按原单核对");
        }
    }
}
