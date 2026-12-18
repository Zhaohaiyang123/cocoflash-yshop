package co.yixiang.yshop.module.order.service.cocoflash;

import java.time.LocalDateTime;
import java.util.List;

/** Supplier boundary. A native provider must not fall back to synthetic records. */
public interface SupplierPort {
    enum Kind { SYNTHETIC, JACKYUN }
    Kind kind();
    default boolean isNative() { return kind() == Kind.JACKYUN; }
    record Line(long skuId, String orderLineId, String erpInstance, String erpSkuId, int requestedBoxes,
                Integer unitFen, int lockedBoxes, int releasedBoxes) {}
    record Sale(String orderNo, String supplierSaleId, String state, String buyerRole, String buyerSubject, Long amountFen,
                LocalDateTime lockedAt, List<Line> lines) {}
    record CancellationBarrier(boolean blocked, Sale sale) {}
    String fault();
    void awaitCreateGate();
    Sale read(String orderNo);
    CancellationBarrier blockOrRead(String orderNo);
    Sale createOrRead(String orderNo, CheckoutQuoteService.Snapshot snapshot, List<PurchaseOrderStore.OrderLine> lines);
    Sale release(String orderNo);
}
