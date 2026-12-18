package co.yixiang.yshop.module.order.service.cocoflash;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import java.util.List;

/** Native mode permits local ledger projections only; no supplier traffic is enabled. */
@Service
@Profile("cocoflash-order-mock & jackyun-test-store")
@ConditionalOnExpression("'${cocoflash.order.mock.enabled:false}' == 'true' && '${cocoflash.catalog.enabled:false}' == 'true' && '${cocoflash.catalog.source:}' == 'jackyun-test-store'")
public final class NativeReadOnlySupplier implements SupplierPort {
    @Override public Kind kind() { return Kind.JACKYUN; }
    @Override public String fault() { return "OK"; }
    private IllegalStateException unavailable() { return new IllegalStateException("原生货源操作尚未接入"); }
    @Override public void awaitCreateGate() { throw unavailable(); }
    @Override public Sale read(String orderNo) { throw unavailable(); }
    @Override public CancellationBarrier blockOrRead(String orderNo) { throw unavailable(); }
    @Override public Sale createOrRead(String orderNo, CheckoutQuoteService.Snapshot snapshot, List<PurchaseOrderStore.OrderLine> lines) { throw unavailable(); }
    @Override public Sale release(String orderNo) { throw unavailable(); }
}
