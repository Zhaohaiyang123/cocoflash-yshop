package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/** Independent simulated merchant commit, limited to the synthetic order profile. */
@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
public class LocalWechatLedger {
    private final JdbcTemplate db;
    private final PurchaseOrderStore orders;
    private final BuyerQualificationApi buyers;
    private JackyunSaleFlow nativeFlow;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setNativeFlow(JackyunSaleFlow flow) { this.nativeFlow=flow; }
    public LocalWechatLedger(JdbcTemplate db, PurchaseOrderStore orders, BuyerQualificationApi buyers) {
        this.db=db;this.orders=orders;this.buyers=buyers;
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public void confirm(long tenant,long member,String no,String requestId) {
        if (no==null || !no.matches("(?:[0-9a-f]{32}|[1-9][0-9]{0,19})")) throw new IllegalArgumentException("订单不存在");
        var rows=db.queryForList("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=? FOR UPDATE",tenant,member,no);
        if (rows.size()!=1) throw new IllegalArgumentException("订单不存在");
        var order=orders.get(tenant,member,no);
        var trades=db.queryForList("SELECT * FROM cocoflash_mock_wechat_trade WHERE order_no=? FOR UPDATE",no);
        if (trades.size()!=1 || requestId==null || !requestId.equals(trades.get(0).get("request_id"))) throw new IllegalArgumentException("支付请求不存在");
        var trade=trades.get(0);
        if (!no.equals(trade.get("order_no")) || !"LOCAL-MERCHANT".equals(trade.get("merchant_id")) || !"LOCAL-APP".equals(trade.get("app_id")) || !"CNY".equals(trade.get("currency")) || order.snapshot().totalFen()==null || ((Number)trade.get("amount_fen")).longValue()!=order.snapshot().totalFen())
            throw new IllegalStateException("付款原单或金额不一致");
        if ("UNPAID".equals(trade.get("state"))) {
            var buyer=buyers.effectiveBuyer(tenant,member);
            boolean eligible="RETAIL".equals(order.snapshot().role()) ||
                    (Objects.equals(order.snapshot().role(),buyer.role()) && Objects.equals(order.snapshot().subjectId(),buyer.subjectId()));
            if (!"WAIT_PAY".equals(order.state()) || !order.canPay() || !eligible) throw new IllegalArgumentException("付款入口已关闭，请刷新订单");
            if (nativeFlow!=null && !Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> nativeFlow.activeEvidence(c,order,"HELD")))) throw new IllegalArgumentException("原单锁货待核实");
            db.update("UPDATE cocoflash_mock_wechat_trade SET state='SUCCESS',transaction_id=?,paid_at=? WHERE order_no=? AND state='UNPAID'",UUID.randomUUID().toString().replace("-",""),LocalDateTime.now(),no);
        } else if (!"SUCCESS".equals(trade.get("state"))) {
            throw new IllegalArgumentException("付款入口已关闭，请刷新订单");
        }
    }
    /** Serializes every local refund purpose against the original merchant trade. */
    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public void refund(String orderNo, String refundNo, String purpose, Long requestedFen) {
        var trades=db.queryForList("SELECT * FROM cocoflash_mock_wechat_trade WHERE order_no=? FOR UPDATE",orderNo);
        if (trades.size()!=1 || !"SUCCESS".equals(trades.get(0).get("state"))) throw new IllegalStateException("原付款待核实");
        var trade=trades.get(0);
        String transactionId=(String)trade.get("transaction_id");
        if (transactionId==null || !"LOCAL-MERCHANT".equals(trade.get("merchant_id")) || !"LOCAL-APP".equals(trade.get("app_id")) || !"CNY".equals(trade.get("currency"))) throw new IllegalStateException("原付款资料待核实");
        var originals=db.queryForList("SELECT tenant_id,member_id FROM cocoflash_purchase_order WHERE order_no=?",orderNo);
        if (originals.size()!=1) throw new IllegalStateException("原订单待核实");
        var original=originals.get(0);
        if (nativeFlow!=null && "CANCEL_FULL".equals(purpose)) {
            long tenant=((Number)original.get("tenant_id")).longValue(), member=((Number)original.get("member_id")).longValue();
            if (!Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> nativeFlow.cancellationRefundAllowed(c,tenant,member,orderNo)))) throw new IllegalStateException("交仓状态待核实");
        }
        var order=orders.get(((Number)original.get("tenant_id")).longValue(),((Number)original.get("member_id")).longValue(),orderNo);
        if ("HISTORIC_REVIEW".equals(order.state())) throw new IllegalStateException("历史原单待核实");
        var receipts=db.queryForList("SELECT transaction_id,amount_fen FROM cocoflash_payment_receipt WHERE order_no=?",orderNo);
        if (order.snapshot().totalFen()==null || receipts.size()!=1 || !transactionId.equals(receipts.get(0).get("transaction_id")) || ((Number)trade.get("amount_fen")).longValue()!=order.snapshot().totalFen() || ((Number)receipts.get(0).get("amount_fen")).longValue()!=order.snapshot().totalFen()) throw new IllegalStateException("原付款金额待核实");
        var existing=purpose.startsWith("AFTER_SALE:")
                ? db.queryForList("SELECT * FROM cocoflash_mock_refund WHERE refund_no=? OR purpose=?",refundNo,purpose)
                : db.queryForList("SELECT * FROM cocoflash_mock_refund WHERE refund_no=? OR (order_no=? AND purpose=?)",refundNo,orderNo,purpose);
        if (!existing.isEmpty()) {
            if (existing.size()!=1 || !refundNo.equals(existing.get(0).get("refund_no")) || !orderNo.equals(existing.get(0).get("order_no")) || !purpose.equals(existing.get(0).get("purpose")) || !transactionId.equals(existing.get(0).get("transaction_id")) || (requestedFen!=null && requestedFen.longValue()!=((Number)existing.get(0).get("amount_fen")).longValue())) throw new IllegalStateException("退款编号或金额不一致");
            return;
        }
        if (purpose.startsWith("AFTER_SALE:")) {
            Integer prior=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_terminal_observation WHERE after_sale_no=?",Integer.class,purpose.substring("AFTER_SALE:".length()));
            if (!Integer.valueOf(0).equals(prior)) throw new IllegalStateException("已有退款结果待核实");
        }
        Long reserved=db.queryForObject("SELECT COALESCE(SUM(amount_fen),0) FROM cocoflash_mock_refund WHERE order_no=? AND state IN ('SUCCESS','PENDING')",Long.class,orderNo);
        long available=((Number)trade.get("amount_fen")).longValue()-reserved;
        long amount=requestedFen==null?available:requestedFen;
        if (amount<0 || amount>available) throw new IllegalStateException("退款金额超过原付款余额");
        if (amount==0) return;
        db.update("INSERT INTO cocoflash_mock_refund(order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at) VALUES (?,?,?,?,?,'SUCCESS',?)",orderNo,refundNo,purpose,transactionId,amount,LocalDateTime.now());
        if (purpose.startsWith("AFTER_SALE:")) {
            String id=purpose.substring("AFTER_SALE:".length());
            db.update("INSERT IGNORE INTO cocoflash_after_sale_terminal_observation(after_sale_no,refund_no,amount_fen,outcome) VALUES (?,?,?,'SUCCESS')",id,refundNo,amount);
        }
    }

}
