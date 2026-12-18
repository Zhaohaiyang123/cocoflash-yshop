package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import java.time.*;
import java.util.Objects;

/** Rechecks the local original and merchant evidence on the shipment book's locked connection. */
final class ShipmentAuthority {
    private final ObjectMapper json;
    private final Clock clock;
    ShipmentAuthority(ObjectMapper json, Clock clock) { this.json=json; this.clock=clock; }
    boolean matches(Connection c,String source,String trade,String tradeId,String job,Timestamp observed) throws Exception {
        if(c.getAutoCommit() || !JackyunWarehouseReceipt.matches(c,source,trade,tradeId,job,observed)) return false;
        long tenant,member; String raw; Timestamp held,deadline;
        try(var p=c.prepareStatement("SELECT o.tenant_id,o.member_id,s.order_json,s.held_observed_at,o.payment_deadline FROM cocoflash_purchase_order o JOIN cocoflash_jky_sale s ON s.source_no=o.order_no WHERE o.order_no=? FOR UPDATE")) {
            p.setString(1,source); try(var r=p.executeQuery()) { if(!r.next()) return false; tenant=r.getLong(1); member=r.getLong(2); raw=r.getString(3); held=r.getTimestamp(4); deadline=r.getTimestamp(5); if(r.next()) return false; }
        }
        var sale=json.readValue(raw,JackyunSaleClient.Order.class);
        if(!source.equals(sale.source()) || !new JackyunPurchaseAuthorizer(tenant,member,"worker",json,clock).authorize(c,JackyunOrderLedger.Purpose.OBSERVE_INTERRUPTED,sale,"worker")) return false;
        // Lock every row subsequently inspected by terminal() and the paired immutable witness.
        for(String sql:new String[]{"SELECT source_no FROM cocoflash_jky_wms_receipt WHERE source_no=? FOR UPDATE", "SELECT action FROM cocoflash_jky_sale_command WHERE source_no=? FOR UPDATE", "SELECT sku_id FROM cocoflash_jky_sale_sku_guard WHERE owner_source=? FOR UPDATE"}) {
            try(var p=c.prepareStatement(sql)) { p.setString(1,source); try(var r=p.executeQuery()) { while(r.next()) { /* lock */ } } }
        }
        if(!JackyunWarehouseReceipt.matches(c,source,trade,tradeId,job,observed) || !JackyunDurableEvidence.terminal(c,sale,true)) return false;
        if(held==null || deadline==null || !deadline.toLocalDateTime().equals(held.toLocalDateTime().plusMinutes(15))) return false;
        Timestamp audit;
        try(var p=c.prepareStatement("SELECT claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='AUDIT' FOR UPDATE")) {
            p.setString(1,source); try(var r=p.executeQuery()) { if(!r.next()) return false; audit=r.getTimestamp(1); if(audit==null || r.next()) return false; }
        }
        try(var p=c.prepareStatement("SELECT t.request_id,t.merchant_id,t.app_id,t.currency,t.amount_fen,t.state,t.transaction_id,t.created_at,t.paid_at,r.transaction_id,r.amount_fen,r.paid_at,r.observed_at FROM cocoflash_mock_wechat_trade t JOIN cocoflash_payment_receipt r ON r.order_no=t.order_no WHERE t.order_no=? FOR UPDATE")) {
            p.setString(1,source); try(var r=p.executeQuery()) {
                if(!r.next()) return false;
                String request=r.getString(1), txn=r.getString(7); Timestamp created=r.getTimestamp(8),paid=r.getTimestamp(9),receiptPaid=r.getTimestamp(12),receiptSeen=r.getTimestamp(13);
                boolean valid=request!=null && request.matches("[0-9a-f]{32}") && "LOCAL-MERCHANT".equals(r.getString(2)) && "LOCAL-APP".equals(r.getString(3)) && "CNY".equals(r.getString(4)) && r.getLong(5)==sale.totalFen() && "SUCCESS".equals(r.getString(6)) && txn!=null && txn.matches("[0-9a-f]{32}") && txn.equals(r.getString(10)) && r.getLong(11)==sale.totalFen() && created!=null && paid!=null && receiptSeen!=null && Objects.equals(paid,receiptPaid) && !created.before(held) && !created.after(paid) && !paid.before(held) && paid.before(deadline) && !receiptSeen.before(paid) && !receiptSeen.toLocalDateTime().isAfter(LocalDateTime.now(clock)) && !audit.before(receiptSeen) && !observed.before(audit);
                return valid && !r.next();
            }
        }
    }
}
