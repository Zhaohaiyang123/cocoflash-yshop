package co.yixiang.yshop.module.order.service.cocoflash;

import java.time.Duration;
import java.time.LocalDateTime;

/** Pure boundary rules; evidence and quota are checked by the caller. */
public final class RetailRefundPolicy {
    private RetailRefundPolicy() {}
    public static boolean early(String role, LocalDateTime accepted, LocalDateTime applied) {
        if (!"RETAIL".equals(role) || accepted == null || applied == null || applied.isBefore(accepted)) return false;
        return Duration.between(accepted, applied).compareTo(Duration.ofSeconds(60)) <= 0;
    }
    public static boolean monthly(String role, boolean wholeOrder, boolean completeEvidence,
                                  boolean inStock, boolean resellable, boolean courierHandedOver) {
        return "RETAIL".equals(role) && wholeOrder && completeEvidence && inStock && resellable && !courierHandedOver;
    }
}
