package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/** Durable local merchant simulation, available only with the synthetic order profile. */
@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
public class LocalPaymentService {
    private final JdbcTemplate db;
    private final PurchaseOrderStore orders;
    private final SupplierPort vendor;
    private final BuyerQualificationApi buyers;
    private final String faultFile;
    private final LocalWechatLedger merchant;
    private final TransactionTemplate transactions;
    private JackyunSaleFlow nativeFlow;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setNativeFlow(JackyunSaleFlow flow) { this.nativeFlow=flow; }
    private void requireNativeFlow() { if (vendor.isNative() && nativeFlow==null) throw new IllegalStateException("原生货源付款流程尚未接入"); }
    private boolean refundAllowed(long tenant,long member,String no) {
        return !vendor.isNative() || Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> nativeFlow.cancellationRefundAllowed(c,tenant,member,no)));
    }
    public record Prepare(String orderNo, String mode, String requestId, long amountFen, long paymentDeadline, long serverNow) {}
    public record CartLine(String lineId, long skuId, long productId, String displayName, Map<String,String> values, int boxes, Integer unitFen) {}
    public record CartResult(String code, String orderNo, List<CartLine> lines) {}

    public LocalPaymentService(JdbcTemplate db, PurchaseOrderStore orders, SupplierPort vendor, BuyerQualificationApi buyers, LocalWechatLedger merchant, PlatformTransactionManager manager,
                               @Value("${cocoflash.payment.mock.fault-file:}") String faultFile) {
        this.db=db; this.orders=orders; this.vendor=vendor; this.buyers=buyers; this.faultFile=faultFile;
        this.merchant=merchant;
        this.transactions=new TransactionTemplate(manager);
        this.transactions.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    private String fault() {
        if (faultFile.isBlank()) return "OK";
        try {
            String v=Files.readString(Path.of(faultFile)).trim();
            return Set.of("OK","PAYMENT_READ_UNAVAILABLE","HANDOFF_UNAVAILABLE","REFUND_UNAVAILABLE","AFTER_MERCHANT_COMMIT","AFTER_RECEIPT_COMMIT").contains(v) ? v : "PAYMENT_READ_UNAVAILABLE";
        } catch (Exception e) { return "PAYMENT_READ_UNAVAILABLE"; }
    }
    private PurchaseOrderStore.OrderView locked(long tenant,long member,String no) {
        if (no == null || !no.matches("(?:[0-9a-f]{32}|[1-9][0-9]{0,19})")) throw new IllegalArgumentException("订单不存在");
        var found=db.queryForList("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=? FOR UPDATE",tenant,member,no);
        if (found.size()!=1) throw new IllegalArgumentException("订单不存在");
        return orders.get(tenant,member,no);
    }
    private boolean eligible(long tenant,long member,PurchaseOrderStore.OrderView order) {
        if ("RETAIL".equals(order.snapshot().role())) return true;
        var current=buyers.effectiveBuyer(tenant,member);
        return Objects.equals(order.snapshot().role(),current.role()) && Objects.equals(order.snapshot().subjectId(),current.subjectId());
    }
    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public Prepare prepare(long tenant,long member,String no) {
        requireNativeFlow();
        var order=locked(tenant,member,no);
        if ("HISTORIC_REVIEW".equals(order.state())) throw new IllegalArgumentException(order.reason());
        if (!"WAIT_PAY".equals(order.state()) || !order.canPay()) throw new IllegalArgumentException("订单当前不可付款");
        if (!eligible(tenant,member,order)) throw new IllegalArgumentException("进货资格已失效，请刷新订单");
        if (vendor.isNative() && !Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> nativeFlow.activeEvidence(c,order,"HELD")))) throw new IllegalArgumentException("原单锁货待核实");
        if (!vendor.isNative()) {
            var sale=vendor.read(no);
            if (sale==null || !"LOCKED".equals(sale.state()) || !orders.consistent(order,sale)) throw new IllegalArgumentException("原单锁货待核实");
        }
        db.update("INSERT IGNORE INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,created_at) VALUES (?,?,?,?,?,?,'UNPAID',?)",no,id(),"LOCAL-MERCHANT","LOCAL-APP","CNY",order.snapshot().totalFen(),LocalDateTime.now());
        var trade=trade(no);verify(order,trade);
        if (!"UNPAID".equals(trade.get("state"))) throw new IllegalArgumentException("原支付单正在核实");
        return new Prepare(no,"LOCAL_SIMULATOR",(String)trade.get("request_id"),((Number)trade.get("amount_fen")).longValue(),millis(order.paymentDeadline()),millis(LocalDateTime.now()));
    }
    public PurchaseOrderStore.OrderView confirm(long tenant,long member,String no,String request) {
        requireNativeFlow();
        var original = orders.get(tenant,member,no);
        if ("HISTORIC_REVIEW".equals(original.state())) throw new IllegalArgumentException(original.reason());
        merchant.confirm(tenant,member,no,request);
        if ("AFTER_MERCHANT_COMMIT".equals(fault())) throw new IllegalStateException("付款结果待查询");
        return refresh(tenant,member,no);
    }
    public PurchaseOrderStore.OrderView refresh(long tenant,long member,String no) {
        requireNativeFlow();
        if (vendor.isNative()) try { nativeFlow.recoverWarehouse(tenant,member,no); } catch (Exception ignored) { /* Keep the same original pending. */ }
        var order=vendor.isNative() ? NativeRefreshRetry.execute(transactions, () -> reconcile(tenant,member,locked(tenant,member,no)))
                : transactions.execute(status -> reconcile(tenant,member,locked(tenant,member,no)));
        if (order == null) throw new IllegalStateException("原单读取失败");
        if (vendor.isNative()) return refreshNative(tenant,member,no,order);
        if ("PAID_PENDING_HANDOFF".equals(order.state()) && !"AFTER_RECEIPT_COMMIT".equals(fault())) {
            return transactions.execute(status -> {
                var latest=locked(tenant,member,no);
                if ("PAID_PENDING_HANDOFF".equals(latest.state())) {
                    if (!eligible(tenant,member,latest)) state(no,"QUALIFICATION_HOLD","已付款，待核实进货资格");
                    else handoff(latest);
                }
                return orders.get(tenant,member,no);
            });
        }
        if ("REFUND_PENDING".equals(order.state())) {
            if (!Set.of("REFUND_UNAVAILABLE", "PAYMENT_READ_UNAVAILABLE").contains(fault())) {
                var pending=transactions.execute(status -> locked(tenant,member,no));
                if (pending != null && "REFUND_PENDING".equals(pending.state())) {
                    var prior=db.queryForList("SELECT refund_no FROM cocoflash_mock_refund WHERE order_no=? AND purpose='CANCEL_FULL'",String.class,no);
                    merchant.refund(no,prior.isEmpty()?refundId(no):prior.get(0),"CANCEL_FULL",null);
                }
                return transactions.execute(status -> releaseRefunded(tenant,member,no));
            }
        }
        return order;
    }
    public PurchaseOrderStore.OrderView cancel(long tenant,long member,String no) {
        requireNativeFlow();
        var order=transactions.execute(status -> {
            var original=locked(tenant,member,no);
            if (Set.of("WAIT_PAY", "PAYMENT_CHECK_PENDING").contains(original.state())) db.update("UPDATE cocoflash_purchase_order SET cancel_requested=1,state='CANCEL_PENDING_PAYMENT_CHECK',reason=?,updated_at=? WHERE order_no=?","正在核对付款及释放库存",LocalDateTime.now(),no);
            return reconcile(tenant,member,orders.get(tenant,member,no));
        });
        return vendor.isNative() && order!=null ? refreshNative(tenant,member,no,order) : order;
    }
    private PurchaseOrderStore.OrderView refreshNative(long tenant,long member,String no,PurchaseOrderStore.OrderView order) {
        if ("PAYMENT_READ_UNAVAILABLE".equals(fault())) return order;
        try {
            if ("PAID_PENDING_HANDOFF".equals(order.state()) && !Set.of("AFTER_RECEIPT_COMMIT","HANDOFF_UNAVAILABLE").contains(fault())) {
                nativeFlow.handoff(tenant,member,no);
            } else if ("CANCEL_PENDING_PAYMENT_CHECK".equals(order.state())) {
                nativeFlow.release(tenant,member,no);
            } else if ("REFUND_PENDING".equals(order.state()) && !Set.of("REFUND_UNAVAILABLE","PAYMENT_READ_UNAVAILABLE").contains(fault())) {
                var prior=db.queryForList("SELECT refund_no FROM cocoflash_mock_refund WHERE order_no=? AND purpose='CANCEL_FULL'",String.class,no);
                merchant.refund(no,prior.isEmpty()?refundId(no):prior.get(0),"CANCEL_FULL",null);
                nativeFlow.release(tenant,member,no);
            }
        } catch (Exception e) { /* Preserve the pending original for same-order recovery. */ }
        return orders.get(tenant,member,no);
    }
    private PurchaseOrderStore.OrderView reconcile(long tenant,long member,PurchaseOrderStore.OrderView order) {
        String no=order.orderNo();
        if ("HISTORIC_REVIEW".equals(order.state())) return order;
        if (Set.of("REFUNDED", "PAID_WAIT_WAREHOUSE").contains(order.state())) return order;
        if ("PAYMENT_READ_UNAVAILABLE".equals(fault())) {
            if ("WAIT_PAY".equals(order.state())) state(no,"PAYMENT_CHECK_PENDING","付款结果待核实");
            return orders.get(tenant,member,no);
        }
        var trade=trade(no);
        if (vendor.isNative()) {
            Boolean approvedWithoutReceipt=db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> PaymentChronology.approvedWithoutReceipt(c,no,true));
            if (Boolean.TRUE.equals(approvedWithoutReceipt)) { state(no,"PAYMENT_CHECK_PENDING","原付款凭据待核实"); return orders.get(tenant,member,no); }
        }
        boolean cancelling="CANCEL_PENDING_PAYMENT_CHECK".equals(order.state());
        boolean checking="PAYMENT_CHECK_PENDING".equals(order.state());
        boolean unpaid="WAIT_PAY".equals(order.state()) || checking;
        boolean expired=unpaid && (order.paymentDeadline()==null || !LocalDateTime.now().isBefore(order.paymentDeadline()));
        boolean invalid=unpaid && !eligible(tenant,member,order);
        if (cancelling || expired || invalid) {
            if (trade!=null && "UNPAID".equals(trade.get("state"))) { db.update("UPDATE cocoflash_mock_wechat_trade SET state='CLOSED' WHERE order_no=? AND state='UNPAID'",no);trade=trade(no); }
            if (trade==null || "CLOSED".equals(trade.get("state"))) {
                if (vendor.isNative()) {
                    if (invalid) db.update("UPDATE cocoflash_purchase_order SET cancel_requested=1 WHERE order_no=?",no);
                    state(no,"CANCEL_PENDING_PAYMENT_CHECK","正在核对原单并释放库存"); return orders.get(tenant,member,no);
                }
                if ("READ_UNAVAILABLE".equals(vendor.fault())) {
                    state(no,"CANCEL_PENDING_PAYMENT_CHECK","原销售单暂不可查，等待核实");
                    return orders.get(tenant,member,no);
                }
                try {
                    var original=vendor.read(no);
                    if (original==null || !Set.of("LOCKED","RELEASED").contains(original.state()) || !orders.consistent(order,original)) {
                        state(no,"CANCEL_PENDING_PAYMENT_CHECK","原销售单锁货待核实");
                    } else {
                        var sale=vendor.release(no);
                        if ("RELEASED".equals(sale.state()) && orders.consistent(order,sale)) state(no,"CANCELLED",invalid?"进货资格已失效，订单已关闭":"订单已关闭");
                    }
                } catch (RuntimeException e) { state(no,"CANCEL_PENDING_PAYMENT_CHECK","正在核对原单并释放库存"); }
                return orders.get(tenant,member,no);
            }
        }
        if (trade==null || !"SUCCESS".equals(trade.get("state"))) {
            if (checking && !expired && !invalid && (trade==null || "UNPAID".equals(trade.get("state")))) {
                state(no,"WAIT_PAY","");
                return orders.get(tenant,member,no);
            }
            return order;
        }
        try { verify(order,trade); } catch (IllegalStateException e) { state(no,"PAYMENT_REVIEW","付款金额或原单资料待核实");return orders.get(tenant,member,no); }
        LocalDateTime paid=time(trade.get("paid_at"));String txn=(String)trade.get("transaction_id");
        if (paid==null || txn==null) { state(no,"PAYMENT_REVIEW","付款时间或交易号待核实");return orders.get(tenant,member,no); }
        if (vendor.isNative()) {
            Object request=trade.get("request_id"); LocalDateTime created=time(trade.get("created_at"));
            if (!(request instanceof String id && id.matches("[0-9a-f]{32}")) || !txn.matches("[0-9a-f]{32}") || created==null || created.isAfter(paid) || paid.isAfter(LocalDateTime.now())) {
                state(no,"PAYMENT_REVIEW","付款时间或交易号待核实"); return orders.get(tenant,member,no);
            }
        }
        db.update("INSERT IGNORE INTO cocoflash_payment_receipt(order_no,transaction_id,amount_fen,paid_at,observed_at) VALUES (?,?,?,?,?)",no,txn,order.snapshot().totalFen(),paid,LocalDateTime.now());
        var receipts=db.queryForList("SELECT transaction_id,amount_fen,paid_at FROM cocoflash_payment_receipt WHERE order_no=?",no);
        if (receipts.size()!=1) { state(no,"PAYMENT_REVIEW","交易号已被使用，付款待核实");return orders.get(tenant,member,no); }
        var receipt=receipts.get(0);
        if (!txn.equals(receipt.get("transaction_id")) || ((Number)receipt.get("amount_fen")).longValue()!=order.snapshot().totalFen() || !paid.equals(time(receipt.get("paid_at")))) { state(no,"PAYMENT_REVIEW","付款记录待核实");return orders.get(tenant,member,no); }
        if (vendor.isNative()) {
            var held=db.query("SELECT held_observed_at FROM cocoflash_jky_sale WHERE source_no=?",(rs,n)->rs.getTimestamp(1),no);
            if (held.size()!=1 || held.get(0)==null || held.get(0).toLocalDateTime().isAfter(LocalDateTime.now()) || paid.isBefore(held.get(0).toLocalDateTime()) || order.paymentDeadline()==null || !order.paymentDeadline().equals(held.get(0).toLocalDateTime().plusMinutes(15))) {
                state(no,"PAYMENT_REVIEW","付款时间与原单锁货记录待核实"); return orders.get(tenant,member,no);
            }
        }
        if (vendor.isNative() && !Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> PaymentChronology.valid(c,no,false,true)))) {
            state(no,"PAYMENT_CHECK_PENDING","付款与原单时间待核实"); return orders.get(tenant,member,no);
        }
        if (cancelling || "REFUND_PENDING".equals(order.state()) || order.paymentDeadline()==null || !paid.isBefore(order.paymentDeadline())) {
            if (!refundAllowed(tenant,member,no)) { state(no,"PAYMENT_REVIEW","交仓与退款状态待核实"); return orders.get(tenant,member,no); }
            state(no,"REFUND_PENDING","退款和库存释放处理中");return orders.get(tenant,member,no);
        }
        if (Set.of("REFUNDED","REFUND_PENDING","CANCELLED","QUALIFICATION_HOLD").contains(order.state())) return order;
        if (vendor.isNative()) {
            var active=db.queryForList("SELECT phase,active_action FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE",no);
            if(active.size()!=1) { state(no,"PAYMENT_CHECK_PENDING","原单证据待核实"); return orders.get(tenant,member,no); }
            String phase=(String)active.get(0).get("phase"), action=(String)active.get(0).get("active_action");
            if ("WAREHOUSE_CONFIRMED".equals(phase) && Set.of("PAID_WAIT_WAREHOUSE","PAID","SHIPPED","COMPLETED").contains(order.state())) return order;
            boolean inFlight=phase!=null && action!=null && Set.of("DISPATCHING","RECONCILE").contains(phase) && Set.of("AUDIT","REAUDIT").contains(action);
            if(!inFlight && (phase==null || !Set.of("HELD","REVIEWED","SUBMITTED").contains(phase) || !Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) c -> nativeFlow.activeEvidence(c,order,phase))))) {
                state(no,"PAYMENT_CHECK_PENDING","原单证据待核实"); return orders.get(tenant,member,no);
            }
        }
        if (!eligible(tenant,member,order) && !"REVIEW_ALLOWED".equals(order.state())) { state(no,"QUALIFICATION_HOLD","已付款，待核实进货资格");return orders.get(tenant,member,no); }
        if (!"PAID_WAIT_WAREHOUSE".equals(order.state())) state(no,"PAID_PENDING_HANDOFF","已付款，待安排发货");
        return orders.get(tenant,member,no);
    }
    private void handoff(PurchaseOrderStore.OrderView order) {
        String no=order.orderNo();
        if (vendor.isNative()) return;
        if ("HANDOFF_UNAVAILABLE".equals(fault()) || "READ_UNAVAILABLE".equals(vendor.fault())) {
            state(no,"PAID_PENDING_HANDOFF","已付款，待安排发货");return;
        }
        try {
            var sale=vendor.read(no);
            if (sale==null || !"LOCKED".equals(sale.state()) || !orders.consistent(order,sale)) { state(no,"PAID_PENDING_HANDOFF","原销售单待核实");return; }
            db.update("INSERT IGNORE INTO cocoflash_mock_handoff(order_no,state,handoff_no,accepted_at) VALUES (?,'ACCEPTED',?,?)",no,id(),LocalDateTime.now());
            var accepted=db.queryForMap("SELECT order_no,state,handoff_no FROM cocoflash_mock_handoff WHERE order_no=?",no);
            state(no,no.equals(accepted.get("order_no")) && "ACCEPTED".equals(accepted.get("state")) && accepted.get("handoff_no")!=null ? "PAID_WAIT_WAREHOUSE":"PAID_PENDING_HANDOFF","已付款，等待原单交仓确认");
        } catch (RuntimeException e) { state(no,"PAID_PENDING_HANDOFF","已付款，待安排发货"); }
    }
    private PurchaseOrderStore.OrderView releaseRefunded(long tenant,long member,String no) {
        var order=locked(tenant,member,no);
        if (!"REFUND_PENDING".equals(order.state())) return order;
        Integer handedOff=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_handoff WHERE order_no=? AND state='ACCEPTED'",Integer.class,no);
        if (!Integer.valueOf(0).equals(handedOff)) {
            state(no,"REFUND_PENDING","仓库已受理，停发及库存待核实");
            return orders.get(tenant,member,no);
        }
        var trade=trade(no);
        var refunds=db.queryForList("SELECT transaction_id,amount_fen,state FROM cocoflash_mock_refund WHERE order_no=?",no);
        if (trade==null || refunds.isEmpty()) return order;
        long refunded=0;
        for (var refund: refunds) {
            if (!Objects.equals(trade.get("transaction_id"),refund.get("transaction_id")) || !"SUCCESS".equals(refund.get("state"))) return order;
            refunded=Math.addExact(refunded,((Number)refund.get("amount_fen")).longValue());
        }
        if (refunded!=order.snapshot().totalFen()) return order;
        if ("READ_UNAVAILABLE".equals(vendor.fault())) return order;
        try {
            var original=vendor.read(no);
            if (original==null || !Set.of("LOCKED","RELEASED").contains(original.state()) || !orders.consistent(order,original)) return order;
            var sale=vendor.release(no);
            if ("RELEASED".equals(sale.state()) && orders.consistent(order,sale)) state(no,"REFUNDED","已原路退款并确认释放库存");
        } catch (RuntimeException e) { state(no,"REFUND_PENDING","退款已确认，库存释放待核实"); }
        return orders.get(tenant,member,no);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public PurchaseOrderStore.OrderView review(long tenant,long actor,String no,String decision,String reason) {
        requireNativeFlow();
        if (reason==null || reason.isBlank() || reason.length()>500 || !Set.of("ALLOW","CANNOT_FULFILL").contains(decision)) throw new IllegalArgumentException("请填写核实决定和原因");
        var rows=db.queryForList("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=? FOR UPDATE",tenant,no);
        if (rows.size()!=1) throw new IllegalArgumentException("订单不存在");
        long member=((Number)rows.get(0).get("member_id")).longValue();var order=orders.get(tenant,member,no);
        if ("HISTORIC_REVIEW".equals(order.state())) throw new IllegalArgumentException(order.reason());
        if (!"QUALIFICATION_HOLD".equals(order.state())) throw new IllegalArgumentException("订单无需资格核实");
        if ("ALLOW".equals(decision) && !eligible(tenant,member,order)) throw new IllegalArgumentException("请先核实当前主体的有效资格");
        db.update("INSERT INTO cocoflash_payment_review(order_no,tenant_id,actor_id,decision,reason,created_at) VALUES (?,?,?,?,?,?)",no,tenant,actor,decision,reason,LocalDateTime.now());
        if ("ALLOW".equals(decision)) { state(no,"REVIEW_ALLOWED","资格已核实，待原单交仓");return reconcile(tenant,member,orders.get(tenant,member,no)); }
        var trade=trade(no);if (trade==null || !"SUCCESS".equals(trade.get("state"))) throw new IllegalArgumentException("原付款待核实");verify(order,trade);if (!refundAllowed(tenant,member,no)) throw new IllegalArgumentException("交仓状态待核实");state(no,"REFUND_PENDING","退款和库存释放处理中");return orders.get(tenant,member,no);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public CartResult restore(long tenant,long member,String no,String key) {
        requireNativeFlow();
        var order=locked(tenant,member,no);
        if ("HISTORIC_REVIEW".equals(order.state())) throw new IllegalArgumentException(order.reason());
        if (!Set.of("CANCELLED","REFUNDED").contains(order.state())) throw new IllegalArgumentException("订单关闭完成后才能放回购物车");
        if (key==null || !key.matches("[A-Za-z0-9_-]{8,128}")) throw new IllegalArgumentException("恢复编号不正确");
        db.update("INSERT IGNORE INTO cocoflash_cart_restore(order_no,tenant_id,member_id,restore_key,created_at) VALUES (?,?,?,?,?)",no,tenant,member,key,LocalDateTime.now());
        String existing=db.queryForObject("SELECT restore_key FROM cocoflash_cart_restore WHERE order_no=? AND tenant_id=? AND member_id=?",String.class,no,tenant,member);
        if (!key.equals(existing)) return new CartResult("ALREADY_RESTORED",no,List.of());
        return new CartResult("RESTORED",no,order.lines().stream().map(l->new CartLine(l.lineId(),l.skuId(),l.productId(),l.displayName(),l.values(),l.boxes(),l.unitFen())).toList());
    }
    private Map<String,Object> trade(String no) { var rows=db.queryForList("SELECT * FROM cocoflash_mock_wechat_trade WHERE order_no=? FOR UPDATE",no);return rows.isEmpty()?null:rows.get(0); }
    private void verify(PurchaseOrderStore.OrderView order,Map<String,Object> trade) {
        if (trade==null || !order.orderNo().equals(trade.get("order_no")) || !"LOCAL-MERCHANT".equals(trade.get("merchant_id")) || !"LOCAL-APP".equals(trade.get("app_id")) || !"CNY".equals(trade.get("currency")) || order.snapshot().totalFen()==null || ((Number)trade.get("amount_fen")).longValue()!=order.snapshot().totalFen()) throw new IllegalStateException("付款原单或金额不一致");
    }
    private void state(String no,String value,String reason) { db.update("UPDATE cocoflash_purchase_order SET state=?,reason=?,updated_at=? WHERE order_no=?",value,reason,LocalDateTime.now(),no); }
    private static LocalDateTime time(Object v) { return v==null?null:v instanceof LocalDateTime t?t:((Timestamp)v).toLocalDateTime(); }
    private static long millis(LocalDateTime v) { return v.atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(); }
    private static String refundId(String no) { return UUID.nameUUIDFromBytes(("CANCEL_FULL:"+no).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-",""); }
    private static String id() { return UUID.randomUUID().toString().replace("-",""); }
}
