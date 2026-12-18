package co.yixiang.yshop.module.order.service.cocoflash;

import java.util.List;
import java.util.Map;

public final class JackyunCheckoutOrderTest {
    static PurchaseOrderStore.OrderView purchase(String instance, String sku, int price, long total) {
        var line = new CheckoutQuoteService.QuoteLine(1, 2, "test", Map.of(), instance, sku, 1, price, (long) price, 1L, true, "");
        var snapshot = new CheckoutQuoteService.Snapshot("RETAIL", null, "NONE", null, 9, Map.of("phone", "PRIVATE-PHONE"),
                1L, 1, List.of(line), 1, 0, price, 0, total, true, "");
        var original = new PurchaseOrderStore.OrderLine("0123456789abcdef0123456789abcdef", 1, 2, "test", Map.of(), instance, sku,
                1, price, (long) price, 1L, true, "");
        return new PurchaseOrderStore.OrderView(true, "123456789", "LOCK_PENDING", null, "", List.of(), List.of(original),
                snapshot, false, null, 0, null, null, null, null, null, null, false, Map.of());
    }
    private static void reject(Runnable action, String expected) {
        try { action.run(); throw new AssertionError("accepted " + expected); }
        catch (IllegalArgumentException e) { if (!expected.equals(e.getMessage())) throw new AssertionError(e); }
    }
    public static void main(String[] args) {
        String source = "jackyun-test-company-0002", sku = "2625770019728360448";
        var order = JackyunCheckoutOrder.from(purchase(source, sku, 1200, 1200));
        if (!"内部样品勿承运".equals(order.receiverName()) || !"00000000000".equals(order.mobile())
                || order.address().contains("PRIVATE-PHONE") || order.totalFen() != 1200 || order.lines().size() != 1)
            throw new AssertionError("synthetic mapping");
        reject(() -> JackyunCheckoutOrder.from(purchase("other", sku, 1200, 1200)), "PURCHASE_LINE_SCOPE");
        reject(() -> JackyunCheckoutOrder.from(purchase(source, "1", 1200, 1200)), "PURCHASE_SKU_SCOPE");
        reject(() -> JackyunCheckoutOrder.from(purchase(source, sku, 1200, 1300)), "PURCHASE_AMOUNT_MISMATCH");
        System.out.println("4 checkout mapping cases passed");
    }
}
