package co.yixiang.yshop.module.order.service.cocoflash;

import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Objects;

/** Reads local merchant records without relying on database string collation. */
final class OriginalPaymentFacts {
    record Trade(String order, String request, String merchant, String app, String currency, Long amount,
                 String state, String transaction, LocalDateTime paid, LocalDateTime created) {}
    record Receipt(String order, String transaction, Long amount, LocalDateTime paid, LocalDateTime observed) {}
    record Refund(String order, String id, String purpose, String transaction, Long amount, String state, LocalDateTime completed) {}
    record Facts(Trade trade, boolean paid, boolean attempted, boolean closedUnpaid, boolean unpaid, Refund cancellation) {
        Long paidMillis() { return paid ? trade.paid().atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli() : null; }
        String refundState() { return cancellation == null ? null : cancellation.state(); }
        List<Map<String,Object>> refunds() {
            if (cancellation == null) return List.of();
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("refundNo", cancellation.id()); row.put("purpose", cancellation.purpose());
            row.put("amountFen", cancellation.amount()); row.put("state", cancellation.state()); row.put("completedAt", cancellation.completed());
            return List.of(row);
        }
    }
    private final JdbcTemplate db;
    OriginalPaymentFacts(JdbcTemplate db) { this.db = db; }
    private static LocalDateTime time(Timestamp t) { return t == null ? null : t.toLocalDateTime(); }
    private static boolean id(String value) { return value != null && value.matches("[0-9a-f]{32}"); }
    Facts read(String order, Long total) {
        var trades = db.query("SELECT order_no,request_id,merchant_id,app_id,currency,amount_fen,state,transaction_id,paid_at,created_at FROM cocoflash_mock_wechat_trade WHERE order_no=?", (r,n)->new Trade(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getObject(6,Long.class),r.getString(7),r.getString(8),time(r.getTimestamp(9)),time(r.getTimestamp(10))), order);
        var receipts = db.query("SELECT order_no,transaction_id,amount_fen,paid_at,observed_at FROM cocoflash_payment_receipt WHERE order_no=?", (r,n)->new Receipt(r.getString(1),r.getString(2),r.getObject(3,Long.class),time(r.getTimestamp(4)),time(r.getTimestamp(5))), order);
        var refunds = db.query("SELECT order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at FROM cocoflash_mock_refund WHERE order_no=?", (r,n)->new Refund(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getObject(5,Long.class),r.getString(6),time(r.getTimestamp(7))), order);
        Trade t = trades.size()==1 ? trades.get(0) : null;
        Receipt p = receipts.size()==1 ? receipts.get(0) : null;
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        boolean paid = t!=null && p!=null && Objects.equals(order,t.order()) && Objects.equals(order,p.order()) && id(t.request()) && id(t.transaction()) && t.transaction().equals(p.transaction()) && "LOCAL-MERCHANT".equals(t.merchant()) && "LOCAL-APP".equals(t.app()) && "CNY".equals(t.currency()) && "SUCCESS".equals(t.state()) && total!=null && total>0 && total.equals(t.amount()) && total.equals(p.amount()) && t.created()!=null && t.paid()!=null && p.paid()!=null && p.observed()!=null && t.paid().equals(p.paid()) && !t.paid().isBefore(t.created()) && !p.observed().isBefore(t.paid()) && !p.observed().isAfter(now);
        boolean closedUnpaid = t!=null && receipts.isEmpty() && refunds.isEmpty() && Objects.equals(order,t.order()) && id(t.request()) && "LOCAL-MERCHANT".equals(t.merchant()) && "LOCAL-APP".equals(t.app()) && "CNY".equals(t.currency()) && "CLOSED".equals(t.state()) && total!=null && total>0 && total.equals(t.amount()) && t.transaction()==null && t.paid()==null && t.created()!=null && !t.created().isAfter(now);
        boolean unpaid = t!=null && receipts.isEmpty() && refunds.isEmpty() && Objects.equals(order,t.order()) && id(t.request()) && "LOCAL-MERCHANT".equals(t.merchant()) && "LOCAL-APP".equals(t.app()) && "CNY".equals(t.currency()) && "UNPAID".equals(t.state()) && total!=null && total>0 && total.equals(t.amount()) && t.transaction()==null && t.paid()==null && t.created()!=null && !t.created().isAfter(now);
        Refund cancellation = null;
        for (Refund r : refunds) {
            if (!paid || !Objects.equals(order,r.order()) || !Objects.equals(r.id(), java.util.UUID.nameUUIDFromBytes(("CANCEL_FULL:"+order).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-", "")) || !"CANCEL_FULL".equals(r.purpose()) || !t.transaction().equals(r.transaction()) || !total.equals(r.amount())) continue;
            if ("SUCCESS".equals(r.state()) && r.completed()!=null && !r.completed().isBefore(t.paid()) && !r.completed().isAfter(now) || "PENDING".equals(r.state()) && r.completed()==null) {
                if (cancellation != null) return new Facts(t,paid,true,closedUnpaid,unpaid,null);
                cancellation=r;
            }
        }
        return new Facts(t,paid,!trades.isEmpty() || !receipts.isEmpty() || !refunds.isEmpty(),closedUnpaid,unpaid,cancellation);
    }
}
