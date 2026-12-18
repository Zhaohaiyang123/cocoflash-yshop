package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.sql.DataSource;
import java.io.IOException;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

/** Explicit test-company orchestration; callers must not wrap these methods in a transaction. */
public final class JackyunSaleFlow {
    public record Result(String status, String diagnostic) { }
    public record Times(LocalDateTime heldObservedAt, LocalDateTime warehouseObservedAt, String warehouseJobNo) { }
    private final DataSource db;
    private final PurchaseOrderStore purchases;
    private final ObjectMapper json;
    private final JackyunTradeService.Transport transport;
    private final JackyunSaleClient.Statuses statuses;
    private final String actor;
    private final ChannelIdentity channel;

    public JackyunSaleFlow(DataSource db, PurchaseOrderStore purchases, ObjectMapper json,
                           JackyunTradeService.Transport transport, JackyunSaleClient.Statuses statuses, String actor) {
        this(db,purchases,json,transport,statuses,actor,ChannelIdentity.absent());
    }
    public JackyunSaleFlow(DataSource db, PurchaseOrderStore purchases, ObjectMapper json, JackyunTradeService.Transport transport, JackyunSaleClient.Statuses statuses, String actor, ChannelIdentity channel) {
        this.channel=Objects.requireNonNull(channel);
        this.db=Objects.requireNonNull(db); this.purchases=Objects.requireNonNull(purchases);
        this.json=Objects.requireNonNull(json); this.transport=Objects.requireNonNull(transport);
        this.statuses=Objects.requireNonNull(statuses); this.actor=Objects.requireNonNull(actor);
    }
    private void outside() { if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("NETWORK_IN_TRANSACTION"); }
    private JackyunTradeService service(long tenant,long member) {
        return new JackyunTradeService(new JackyunOrderLedger(db),transport,statuses,actor,new JackyunPurchaseAuthorizer(tenant,member,actor,json),channel);
    }
    private JackyunOrderLedger.Snapshot snapshot(String no) throws IOException {
        try { return new JackyunOrderLedger(db).find(no); }
        catch (IOException e) { if ("SALE_NOT_FOUND".equals(e.getMessage())) return null; throw e; }
    }
    private JackyunSaleClient.Order original(long tenant,long member,String no) {
        try { return JackyunCheckoutOrder.from(purchases.get(tenant,member,no)); }
        catch (RuntimeException damaged) {
            try (Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement("UPDATE cocoflash_purchase_order SET state=CASE WHEN state='REFUNDED' THEN 'REFUND_PENDING' WHEN state='SHORTAGE' AND EXISTS (SELECT 1 FROM cocoflash_jky_sale s WHERE s.source_no=cocoflash_purchase_order.order_no AND s.phase='RELEASED') THEN 'RELEASE_PENDING' WHEN state='SHORTAGE' THEN 'LOCK_UNKNOWN' ELSE 'CANCEL_PENDING_PAYMENT_CHECK' END,reason='LOCAL_EVIDENCE_UNRESOLVED',updated_at=CURRENT_TIMESTAMP(3) WHERE tenant_id=? AND member_id=? AND order_no=? AND state IN ('CANCELLED','REFUNDED','SHORTAGE')")) {
                p.setLong(1,tenant); p.setLong(2,member); p.setString(3,no); p.executeUpdate();
            } catch (SQLException ignored) { /* No decision can be made while local evidence is unavailable. */ }
            return null;
        }
    }
    /** An intentional submit may claim creation only once; existing records only recheck. */
    public Result submit(long tenant,long member,String no,String isolationMarker) throws IOException {
        outside(); var order=original(tenant,member,no); if (order==null) return new Result("PENDING","PURCHASE_EVIDENCE_INVALID");
        var existing=snapshot(no);
        if (existing!=null) { if (!order.equals(existing.order().localIdentity())) return new Result("PENDING","ORDER_MISMATCH"); return advanceRead(tenant,member,no,existing); }
        recoverPaidGuards(order);
        JackyunTradeService.Response r;
        try { r=service(tenant,member).createClaimed(order,isolationMarker); }
        catch (IOException e) {
            if ("SKU_GUARD_OWNED".equals(e.getMessage()) && closeUnsentBusy(tenant,member,no)) return new Result("CANCELLED","SKU_BUSY_RETRY");
            return new Result("PENDING","CREATE_UNRESOLVED");
        }
        if (r.outcome()==JackyunTradeService.Outcome.SHORTAGE) return abandoned(tenant,member,no,snapshot(no));
        recordCreateDiagnostic(tenant,member,no,r.diagnostic());
        return project(tenant,member,no,r.diagnostic());
    }
    private boolean closeUnsentBusy(long tenant,long member,String no) throws IOException {
        String sql="UPDATE cocoflash_purchase_order SET state='CANCELLED',cancel_requested=1,reason='商品正在处理上一笔订单，请稍后重新下单',updated_at=CURRENT_TIMESTAMP(3) WHERE tenant_id=? AND member_id=? AND order_no=? AND state IN ('LOCK_PENDING','LOCK_UNKNOWN') AND send_started=0 AND cancel_requested=0 AND payment_deadline IS NULL AND NOT EXISTS (SELECT 1 FROM cocoflash_jky_sale WHERE source_no=?) AND NOT EXISTS (SELECT 1 FROM cocoflash_jky_sale_command WHERE source_no=?) AND NOT EXISTS (SELECT 1 FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?) AND NOT EXISTS (SELECT 1 FROM cocoflash_jky_wms_receipt WHERE source_no=?) AND NOT EXISTS (SELECT 1 FROM cocoflash_mock_wechat_trade WHERE order_no=?) AND NOT EXISTS (SELECT 1 FROM cocoflash_payment_receipt WHERE order_no=?)";
        try (Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement(sql)) {
            p.setLong(1,tenant);p.setLong(2,member);for(int i=3;i<=9;i++)p.setString(i,no);return p.executeUpdate()==1;
        } catch(SQLException e) { throw new IOException("BUSY_CLOSE_UNRESOLVED",e); }
    }
    /** Only read an existing paid original and its WMS evidence. Never issue a vendor command. */
    private void recoverPaidGuards(JackyunSaleClient.Order order) throws IOException {
        for (var line : order.lines()) {
            String owner=null, phase=null; long tenant=0,member=0;
            try (Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement(
                    "SELECT p.order_no,p.tenant_id,p.member_id,s.phase FROM cocoflash_jky_sale_sku_guard g JOIN cocoflash_purchase_order p ON p.order_no=g.owner_source JOIN cocoflash_jky_sale s ON s.source_no=p.order_no WHERE g.sku_id=? AND p.order_no<>? AND p.state='PAID_PENDING_HANDOFF' AND ((s.phase='RECONCILE' AND s.active_action IN ('AUDIT','REAUDIT')) OR s.phase='SUBMITTED')")) {
                p.setString(1,line.skuId());p.setString(2,order.source());
                try (ResultSet r=p.executeQuery()) { if(r.next()){ owner=r.getString(1);tenant=r.getLong(2);member=r.getLong(3);phase=r.getString(4);if(r.next()) owner=null; } }
            } catch(SQLException e) { throw new IOException("GUARD_READ_FAILED",e); }
            if(owner==null) continue;
            var svc=service(tenant,member);
            if ("SUBMITTED".equals(phase)) { svc.confirmWarehouse(owner); continue; }
            var read=svc.reconcile(owner);
            if(read.outcome()==JackyunTradeService.Outcome.RECONCILED && read.observation()!=null && read.observation().state()==JackyunSaleClient.State.SUBMITTED)
                svc.confirmWarehouse(owner);
        }
    }
    private void recordCreateDiagnostic(long tenant,long member,String no,String diagnostic) throws IOException {
        String safe=switch (diagnostic) {
            case "WRITE_REJECTED_RECONCILE", "WRITE_UNCERTAIN_RECONCILE", "WRITE_ACKNOWLEDGED_RECONCILE", "WRITE_UNKNOWN_RECONCILE" -> "CREATE_"+diagnostic;
            case "PREFLIGHT_UNRESOLVED", "PREFLIGHT_OR_CLAIM_DENIED", "SOURCE_ABSENCE_UNPROVEN" -> "CREATE_"+diagnostic;
            default -> null;
        };
        if (safe==null) return;
        try (Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement("UPDATE cocoflash_purchase_order SET reason=?,updated_at=CURRENT_TIMESTAMP(3) WHERE tenant_id=? AND member_id=? AND order_no=? AND state IN ('LOCK_PENDING','LOCK_UNKNOWN')")) {
            p.setString(1,safe); p.setLong(2,tenant); p.setLong(3,member); p.setString(4,no); p.executeUpdate();
        } catch (SQLException e) { throw new IOException("CREATE_DIAGNOSTIC_UNRESOLVED",e); }
    }
    /** Recover only a previously committed, fully proven warehouse receipt. */
    public boolean recoverWarehouse(long tenant,long member,String no) throws IOException {
        outside();
        try (Connection c=db.getConnection()) { c.setAutoCommit(false); try {
            var sale=new JackyunOrderLedger(db).find(no);
            try (PreparedStatement p=c.prepareStatement("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=? FOR UPDATE")) { p.setLong(1,tenant);p.setLong(2,member);p.setString(3,no);try(ResultSet r=p.executeQuery()) { if(!r.next()) { c.rollback(); return false; } } }
            for (String table : List.of("cocoflash_jky_sale", "cocoflash_jky_sale_command", "cocoflash_jky_sale_sku_guard", "cocoflash_jky_wms_receipt")) {
                String key="cocoflash_jky_sale_sku_guard".equals(table)?"owner_source":"source_no";
                try (PreparedStatement p=c.prepareStatement("SELECT * FROM "+table+" WHERE "+key+"=? FOR UPDATE")) { p.setString(1,no); try (ResultSet r=p.executeQuery()) { while(r.next()) { } } }
            }
            boolean ok=sale!=null && new JackyunPurchaseAuthorizer(tenant,member,actor,json).authorize(c,JackyunOrderLedger.Purpose.PROJECT_WAREHOUSE,sale.order(),actor);
            if (ok) try (PreparedStatement p=c.prepareStatement("UPDATE cocoflash_purchase_order SET state='PAID_WAIT_WAREHOUSE',reason=?,updated_at=CURRENT_TIMESTAMP(3) WHERE tenant_id=? AND member_id=? AND order_no=? AND state IN ('PAID_PENDING_HANDOFF','PAYMENT_CHECK_PENDING','REVIEW_ALLOWED') AND cancel_requested=0")) {
                p.setString(1,"已付款，原单交仓已确认");p.setLong(2,tenant);p.setLong(3,member);p.setString(4,no);ok=p.executeUpdate()==1;
            }
            c.commit(); return ok;
        } catch(Exception e) { c.rollback(); throw e; } } catch(Exception e) { throw new IOException("WAREHOUSE_RECOVERY_FAILED",e); }
    }
    /** One same-original readback, never a new vendor mutation. */
    public Result reconcile(long tenant,long member,String no) throws IOException {
        outside(); var order=original(tenant,member,no); if (order==null) return new Result("PENDING","PURCHASE_EVIDENCE_INVALID"); var s=snapshot(no);
        if (s==null || !order.equals(s.order().localIdentity())) return new Result("PENDING","SALE_NOT_FOUND_OR_MISMATCH");
        return advanceRead(tenant,member,no,s);
    }
    private Result advanceRead(long tenant,long member,String no,JackyunOrderLedger.Snapshot s) throws IOException {
        if (!no.equals(s.order().source())) return new Result("PENDING","SOURCE_MISMATCH");
        if ("ABANDONED".equals(s.phase())) return abandoned(tenant,member,no,s);
        if (Set.of("RECONCILE","DISPATCHING").contains(s.phase())) service(tenant,member).reconcile(no);
        return project(tenant,member,no,"SAME_ORIGINAL_CHECK");
    }
    /** Caller prepares the original as nonpayable; the journal rechecks merchant evidence at claim. */
    public Result release(long tenant,long member,String no) throws IOException {
        outside(); var order=original(tenant,member,no); if (order==null) return new Result("PENDING","PURCHASE_EVIDENCE_INVALID"); var s=snapshot(no);
        if (s==null || "ABSENCE_PENDING".equals(s.phase())) {
            if (!purchases.get(tenant,member,no).cancelRequested()) return new Result("PENDING","SALE_NOT_FOUND");
            if (!service(tenant,member).recoverAbsentCancellation(order)) return new Result("PENDING","CANCEL_ABSENCE_UNRESOLVED");
            s=snapshot(no);
        }
        if (s==null || !order.equals(s.order().localIdentity())) return new Result("PENDING","SALE_NOT_FOUND");
        if (Set.of("RECONCILE","DISPATCHING","ABANDONED").contains(s.phase())) return advanceRead(tenant,member,no,s);
        if ("HELD_OR_PARTIAL".equals(s.phase())) { Result saved=partial(tenant,member,no,s); if ("PENDING".equals(saved.status())) return saved; }
        if (Set.of("HELD","HELD_OR_PARTIAL").contains(s.phase())) service(tenant,member).act(no,JackyunSaleClient.Action.CANCEL);
        return project(tenant,member,no,"RELEASE_CHECK");
    }
    /** Each irreversible step is individually authorized and durably claimed by the ledger. */
    public Result handoff(long tenant,long member,String no) throws IOException {
        outside(); var order=original(tenant,member,no); if (order==null) return new Result("PENDING","PURCHASE_EVIDENCE_INVALID");
        for (int i=0;i<4;i++) {
            var s=snapshot(no); if (s==null || !order.equals(s.order().localIdentity())) return new Result("PENDING","SALE_NOT_FOUND");
            if (Set.of("RECONCILE","DISPATCHING").contains(s.phase())) { var readback=service(tenant,member).reconcile(no); if (readback.outcome()!=JackyunTradeService.Outcome.RECONCILED) return new Result("PENDING","RECONCILE_UNRESOLVED"); continue; }
            if ("HELD".equals(s.phase())) { if (service(tenant,member).act(no,JackyunSaleClient.Action.AUDIT).outcome()!=JackyunTradeService.Outcome.RECONCILED) return new Result("PENDING","AUDIT_UNRESOLVED"); continue; }
            if ("REVIEWED".equals(s.phase())) { if (service(tenant,member).act(no,JackyunSaleClient.Action.REAUDIT).outcome()!=JackyunTradeService.Outcome.RECONCILED) return new Result("PENDING","REAUDIT_UNRESOLVED"); continue; }
            if ("SUBMITTED".equals(s.phase())) {
                if (!authorized(tenant,member,s.order())) return new Result("PENDING","PAID_AUTHORIZATION_REQUIRED");
                var r=service(tenant,member).confirmWarehouse(no);
                return r.outcome()==JackyunTradeService.Outcome.RECONCILED ? project(tenant,member,no,r.diagnostic()) : new Result("PENDING",r.diagnostic());
            }
            return project(tenant,member,no,"HANDOFF_CHECK");
        }
        return new Result("PENDING","HANDOFF_UNRESOLVED");
    }
    private boolean authorized(long tenant,long member,JackyunSaleClient.Order order) throws IOException {
        try (Connection c=db.getConnection()) { c.setAutoCommit(false); try {
            boolean ok=new JackyunPurchaseAuthorizer(tenant,member,actor,json).authorize(c,JackyunOrderLedger.Purpose.REAUDIT,order,actor); c.commit(); return ok;
        } catch (Exception e) { c.rollback(); throw e; } } catch (Exception e) { throw new IOException("AUTHORIZATION_CHECK_FAILED",e); }
    }
    /** Resolve the immutable supplier record in the caller's locked transaction. */
    public JackyunSaleClient.Order verifiedOrder(Connection c, PurchaseOrderStore.OrderView local) throws SQLException {
        if (c==null || c.getAutoCommit() || local==null) return null;
        try {
            var expected=JackyunCheckoutOrder.from(local);
            try (PreparedStatement p=c.prepareStatement("SELECT order_json FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE")) {
                p.setString(1,expected.source());
                try (ResultSet r=p.executeQuery()) {
                    if (!r.next()) return null;
                    var saved=json.readValue(r.getString(1),JackyunSaleClient.Order.class);
                    return expected.equals(saved.localIdentity()) && channel.verifies(saved) ? saved : null;
                }
            }
        } catch (RuntimeException | IOException invalid) { return null; }
    }
    public boolean activeEvidence(Connection c, PurchaseOrderStore.OrderView local, String phase) throws SQLException {
        var saved=verifiedOrder(c,local);
        return saved!=null && JackyunActiveEvidence.capture(c,saved,phase,actor,true)!=null;
    }
    /** Call within the same transaction that starts a cancellation refund, before committing it. */
    public boolean cancellationRefundAllowed(Connection c,long tenant,long member,String no) throws SQLException {
        if (c==null || c.getAutoCommit()) throw new SQLException("TRANSACTION_REQUIRED");
        try (PreparedStatement p=c.prepareStatement("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=? FOR UPDATE")) {
            p.setLong(1,tenant); p.setLong(2,member); p.setString(3,no); try (ResultSet r=p.executeQuery()) { if (!r.next()) return false; }
        }
        try (PreparedStatement p=c.prepareStatement("SELECT phase,order_json FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE")) {
            p.setString(1,no); try (ResultSet r=p.executeQuery()) {
                if(!r.next()) return false;
                String phase=r.getString(1); JackyunSaleClient.Order sale;
                try { sale=json.readValue(r.getString(2),JackyunSaleClient.Order.class); } catch(Exception invalid) { return false; }
                var verified=verifiedOrder(c,purchases.get(tenant,member,no));
                if(verified==null || !sale.equals(verified)) return false;
                if (Set.of("HELD","HELD_OR_PARTIAL").contains(phase)) {
                    if (JackyunActiveEvidence.capture(c,sale,phase,actor,true)==null) return false;
                } else if (!"RELEASED".equals(phase) || !JackyunDurableEvidence.terminal(c,sale,false)) return false;
            }
        }
        try (PreparedStatement p=c.prepareStatement("SELECT action FROM cocoflash_jky_sale_command WHERE source_no=? AND action IN ('AUDIT','REAUDIT') FOR UPDATE")) {
            p.setString(1,no); try (ResultSet r=p.executeQuery()) { return !r.next(); }
        }
    }
    public Times times(long tenant,long member,String no) throws IOException {
        var purchase=purchases.get(tenant,member,no); var order=JackyunCheckoutOrder.from(purchase); var sale=snapshot(no);
        if (sale!=null && !order.equals(sale.order().localIdentity())) throw new IOException("ORDER_MISMATCH");
        try (Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement("SELECT held_observed_at,wms_observed_at,wms_job_no FROM cocoflash_jky_sale WHERE source_no=?")) {
            p.setString(1,no); try (ResultSet r=p.executeQuery()) {
                if (!r.next()) return new Times(null,null,null);
                Timestamp h=r.getTimestamp(1),w=r.getTimestamp(2); String job=r.getString(3);
                if (job==null || !Objects.equals(job,purchase.handoffNo()) || purchase.warehouseAcceptedAt()==null) return new Times(h==null?null:h.toLocalDateTime(),null,null);
                return new Times(h==null?null:h.toLocalDateTime(),w==null?null:w.toLocalDateTime(),job);
            }
        } catch (SQLException e) { throw new IOException("TIMES_READ_FAILED",e); }
    }
    private Result abandoned(long tenant,long member,String no,JackyunOrderLedger.Snapshot s) throws IOException {
        if (s==null || !"ABANDONED".equals(s.phase())) return new Result("PENDING","ABANDONED_UNRESOLVED");
        var purchase=purchases.get(tenant,member,no);
        if (!s.order().localIdentity().equals(original(tenant,member,no))) return new Result("PENDING","ORDER_MISMATCH");
        if (purchase.cancelRequested() && Set.of("CANCEL_REQUESTED","CANCEL_PENDING_PAYMENT_CHECK","CANCELLED").contains(purchase.state())) return update(tenant,member,no,"ABANDONED",null,null);
        if (s.baseline()==null || s.baseline().size()!=s.order().lines().size()) return new Result("PENDING","ABANDONED_UNRESOLVED");
        boolean shortStock=false;
        for (int i=0;i<s.baseline().size();i++) {
            var stock=s.baseline().get(i); var line=s.order().lines().get(i);
            if (!line.skuId().equals(stock.skuId()) || stock.available()<0) return new Result("PENDING","BASELINE_MISMATCH");
            if (stock.available()<line.quantity()) shortStock=true;
        }
        return shortStock ? shortage(tenant,member,no) : new Result("PENDING","ABANDONED_UNRESOLVED");
    }
    private Result shortage(long tenant,long member,String no) throws IOException {
        var s=snapshot(no); if (s==null || s.baseline()==null || !"ABANDONED".equals(s.phase())) return new Result("PENDING","SHORTAGE_UNRESOLVED");
        List<PurchaseOrderStore.Shortage> missing=new ArrayList<>(); var p=purchases.get(tenant,member,no);
        for (int i=0;i<s.order().lines().size();i++) { var line=s.order().lines().get(i); long available=s.baseline().get(i).available(); if (available<line.quantity()) {
            var local=p.lines().stream().filter(x->x.lineId().equals(line.sourceLine())).findFirst().orElseThrow(); int locked=(int)Math.max(0,available); missing.add(new PurchaseOrderStore.Shortage(local.skuId(),local.boxes(),0,local.boxes()-locked));
        } }
        return update(tenant,member,no,"SHORTAGE",json.writeValueAsString(missing),null);
    }
    private Result project(long tenant,long member,String no,String diagnostic) throws IOException {
        var s=snapshot(no); if (s==null || !no.equals(s.order().source())) return new Result("PENDING","SALE_NOT_FOUND");
        return switch (s.phase()) {
            case "ABANDONED" -> abandoned(tenant,member,no,s);
            case "HELD" -> update(tenant,member,no,"WAIT_PAY",null,null);
            case "HELD_OR_PARTIAL" -> partial(tenant,member,no,s);
            case "RELEASED" -> update(tenant,member,no,"RELEASED",null,null);
            case "WAREHOUSE_CONFIRMED" -> {
                var purchase=purchases.get(tenant,member,no);
                yield purchase.handoffNo()!=null && purchase.warehouseAcceptedAt()!=null ? new Result("WAREHOUSE_CONFIRMED",diagnostic) : new Result("PENDING","WAREHOUSE_EVIDENCE_UNRESOLVED");
            }
            default -> new Result("PENDING",diagnostic);
        };
    }
    private Result partial(long tenant,long member,String no,JackyunOrderLedger.Snapshot s) throws IOException {
        var deltas=s.observation()==null ? null : s.observation().deltas();
        if (deltas==null || deltas.size()!=s.order().lines().size()) return new Result("PENDING","PARTIAL_LINES_UNKNOWN");
        var p=purchases.get(tenant,member,no); List<PurchaseOrderStore.Shortage> missing=new ArrayList<>();
        for (int i=0;i<deltas.size();i++) { var delta=deltas.get(i); var line=s.order().lines().get(i);
            if (!line.skuId().equals(delta.skuId()) || delta.locked()<0 || delta.locked()>line.quantity()) return new Result("PENDING","PARTIAL_LINES_INVALID");
            var local=p.lines().stream().filter(x->x.lineId().equals(line.sourceLine())).findFirst().orElseThrow();
            int locked=Math.toIntExact(delta.locked()); if (locked<local.boxes()) missing.add(new PurchaseOrderStore.Shortage(local.skuId(),local.boxes(),locked,local.boxes()-locked));
        }
        if (missing.isEmpty()) return new Result("PENDING","PARTIAL_LINES_INVALID");
        return update(tenant,member,no,"RELEASE_PENDING",json.writeValueAsString(missing),null);
    }
    private Result update(long tenant,long member,String no,String target,String shortages,String unused) throws IOException {
        try (Connection c=db.getConnection()) { c.setAutoCommit(false); try {
            String sql="SELECT p.state,p.cancel_requested,p.payment_deadline,s.held_observed_at,s.phase,p.shortages_json,s.order_json FROM cocoflash_purchase_order p JOIN cocoflash_jky_sale s ON s.source_no=p.order_no WHERE p.tenant_id=? AND p.member_id=? AND p.order_no=? FOR UPDATE";
            try (PreparedStatement q=c.prepareStatement(sql)) { q.setLong(1,tenant); q.setLong(2,member); q.setString(3,no); try (ResultSet r=q.executeQuery()) {
                if (!r.next()) { c.rollback(); return new Result("PENDING","PURCHASE_NOT_FOUND"); }
                String state=r.getString(1); boolean cancelled=r.getBoolean(2); Timestamp deadline=r.getTimestamp(3), held=r.getTimestamp(4); String phase=r.getString(5); String existingShortages=r.getString(6); var sale=json.readValue(r.getString(7),JackyunSaleClient.Order.class);
                String next=null; Timestamp when=null;
                if ("WAIT_PAY".equals(target) && "HELD".equals(phase) && !cancelled && deadline==null && held!=null && !held.toLocalDateTime().isAfter(LocalDateTime.now()) && Set.of("LOCK_PENDING","LOCK_UNKNOWN").contains(state)) { next="WAIT_PAY"; when=Timestamp.valueOf(held.toLocalDateTime().plusMinutes(15)); }
                if ("RELEASE_PENDING".equals(target) && deadline==null && !cancelled && Set.of("LOCK_PENDING","LOCK_UNKNOWN").contains(state)) next="RELEASE_PENDING";
                var authorizer=new JackyunPurchaseAuthorizer(tenant,member,actor,json);
                boolean abandonedAuthorized=("SHORTAGE".equals(target) || "ABANDONED".equals(target)) && "ABANDONED".equals(phase) && authorizer.authorize(c,JackyunOrderLedger.Purpose.PROJECT_ABANDONED,sale,actor);
                if ("SHORTAGE".equals(target) && abandonedAuthorized && deadline==null && !cancelled && (Set.of("LOCK_PENDING","LOCK_UNKNOWN").contains(state) || "SHORTAGE".equals(state) && existingShortages!=null && shortages!=null && json.readTree(existingShortages).equals(json.readTree(shortages)))) next="SHORTAGE";
                if ("ABANDONED".equals(target) && abandonedAuthorized && deadline==null && cancelled && Set.of("CANCEL_REQUESTED","CANCEL_PENDING_PAYMENT_CHECK","CANCELLED").contains(state)) next="CANCELLED";
                if ("RELEASED".equals(target) && "RELEASED".equals(phase) && authorizer.authorize(c,JackyunOrderLedger.Purpose.PROJECT_RELEASE,sale,actor)) { if (Set.of("REFUND_PENDING","REFUNDED").contains(state)) next="REFUNDED"; else if (Set.of("CANCEL_REQUESTED","CANCEL_PENDING_PAYMENT_CHECK","CANCELLED").contains(state) || cancelled) next="CANCELLED"; else if (Set.of("RELEASE_PENDING","SHORTAGE").contains(state) && existingShortages!=null && json.readTree(existingShortages).isArray() && !json.readTree(existingShortages).isEmpty()) next="SHORTAGE"; }
                if (next==null && (("RELEASED".equals(target) && Set.of("CANCELLED","REFUNDED","SHORTAGE").contains(state)) || (Set.of("ABANDONED","SHORTAGE").contains(target) && "ABANDONED".equals(phase) && Set.of("CANCELLED","SHORTAGE").contains(state)))) {
                    String pending="REFUNDED".equals(state) ? "REFUND_PENDING" : "SHORTAGE".equals(state) ? ("ABANDONED".equals(phase) ? "LOCK_UNKNOWN" : "RELEASE_PENDING") : "CANCEL_PENDING_PAYMENT_CHECK";
                    try (PreparedStatement u=c.prepareStatement("UPDATE cocoflash_purchase_order SET state=?,reason=?,updated_at=CURRENT_TIMESTAMP(3) WHERE order_no=?")) { u.setString(1,pending); u.setString(2,"LOCAL_EVIDENCE_UNRESOLVED"); u.setString(3,no); u.executeUpdate(); }
                }
                if (next!=null) try (PreparedStatement u=c.prepareStatement("UPDATE cocoflash_purchase_order SET state=?,payment_deadline=COALESCE(payment_deadline,?),shortages_json=COALESCE(?,shortages_json),reason=?,updated_at=CURRENT_TIMESTAMP(3) WHERE order_no=?")) { u.setString(1,next); u.setTimestamp(2,when); u.setString(3,shortages); u.setString(4,next); u.setString(5,no); u.executeUpdate(); }
                c.commit(); if (next==null && ("RELEASED".equals(target) || "ABANDONED".equals(target) || "SHORTAGE".equals(target))) return new Result("PENDING","LOCAL_EVIDENCE_UNRESOLVED"); return new Result(next==null?state:next,"DURABLE_SALE_"+target);
            }}
        } catch(Exception e) { c.rollback(); throw e; } } catch(Exception e) { throw new IOException("PURCHASE_PROJECTION_FAILED",e); }
    }
}
