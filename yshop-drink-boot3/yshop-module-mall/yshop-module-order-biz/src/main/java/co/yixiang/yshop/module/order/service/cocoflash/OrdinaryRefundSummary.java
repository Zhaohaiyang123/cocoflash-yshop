package co.yixiang.yshop.module.order.service.cocoflash;

import java.util.*;

/** Minimal order-level projection of an already verified case. */
final class OrdinaryRefundSummary {
    static Map<String,Object> project(String orderNo,Map<String,Object> item) {
        if (item==null || !Objects.equals(orderNo,item.get("orderNo")) || !(item.get("afterSaleNo") instanceof String id) || id.isBlank()
                || !(item.get("refundNo") instanceof String no) || no.isBlank() || !Boolean.TRUE.equals(item.get("simulated"))
                || !(item.get("approvedFen") instanceof Number approved) || !(item.get("refund") instanceof Map<?,?> refund)
                || !(refund.get("amountFen") instanceof Number amount) || !Boolean.TRUE.equals(refund.get("simulated"))) return null;
        long fen;
        try {
            fen=new java.math.BigDecimal(approved.toString()).longValueExact();
            if (fen<=0 || new java.math.BigDecimal(amount.toString()).longValueExact()!=fen) return null;
        } catch (ArithmeticException | NumberFormatException invalid) { return null; }
        String state=(String)(refund.get("state") instanceof String ? refund.get("state") : null);
        if (!("REFUNDED".equals(item.get("state")) && "SUCCESS".equals(state))
                && !("REFUND_FAILED".equals(item.get("state")) && "FAILED".equals(state))
                && !("REFUND_PENDING".equals(item.get("state")) && "PENDING".equals(state))) return null;
        return Map.of("refundNo",no,"purpose","AFTER_SALE:"+id,"amountFen",fen,"state",state,"simulated",true);
    }
}
