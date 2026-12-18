package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Clock;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Local test-merchant predicate, evaluated in the ledger's claim transaction. */
public final class JackyunPurchaseAuthorizer implements JackyunOrderLedger.Authorizer {
    private final long tenant, member;
    private final String actor;
    private final ObjectMapper json;
    private final Clock clock;

    public JackyunPurchaseAuthorizer(long tenant, long member, String actor, ObjectMapper json) {
        this(tenant,member,actor,json,Clock.system(ZoneId.of("Asia/Shanghai")));
    }
    public JackyunPurchaseAuthorizer(long tenant, long member, String actor, ObjectMapper json, Clock clock) {
        if (tenant <= 0 || member <= 0 || actor == null || !actor.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"))
            throw new IllegalArgumentException("AUTHORIZER_SCOPE");
        this.tenant=tenant; this.member=member; this.actor=actor; this.json=Objects.requireNonNull(json);
        this.clock=Objects.requireNonNull(clock).withZone(ZoneId.of("Asia/Shanghai"));
    }
    private static List<Map<String,Object>> rows(Connection c, boolean lock, String sql, Object... params) throws SQLException {
        try (PreparedStatement p=c.prepareStatement(lock ? sql : sql.replace(" FOR UPDATE", ""))) {
            for (int i=0;i<params.length;i++) p.setObject(i+1,params[i]);
            try (ResultSet r=p.executeQuery()) {
                List<Map<String,Object>> result=new ArrayList<>(); ResultSetMetaData m=r.getMetaData();
                while (r.next()) { Map<String,Object> row=new HashMap<>(); for (int i=1;i<=m.getColumnCount();i++) row.put(m.getColumnLabel(i),r.getObject(i)); result.add(row); }
                return result;
            }
        }
    }
    private static boolean eq(Object a,Object b) { return Objects.equals(a,b); }
    private static LocalDateTime time(Object o) { return o instanceof Timestamp t ? t.toLocalDateTime() : o instanceof LocalDateTime t ? t : null; }
    private static boolean yes(Object o) { return o instanceof Boolean b ? b : o instanceof Number n && n.intValue()==1; }
    private static long num(Object o) { return o instanceof Number n ? n.longValue() : -1; }

    @Override public boolean authorize(Connection c, JackyunOrderLedger.Purpose purpose, JackyunSaleClient.Order sale, String actorId) throws SQLException {
        return decide(c,purpose,sale,actorId,true);
    }
    /** Read-side evaluation uses the same predicates without acquiring write locks. */
    boolean authorizeRead(Connection c,JackyunOrderLedger.Purpose purpose,JackyunSaleClient.Order sale,String actorId) throws SQLException {
        if (purpose!=JackyunOrderLedger.Purpose.PROJECT_RELEASE && purpose!=JackyunOrderLedger.Purpose.PROJECT_ABANDONED) return false;
        return decide(c,purpose,sale,actorId,false);
    }
    private boolean decide(Connection c, JackyunOrderLedger.Purpose purpose, JackyunSaleClient.Order sale, String actorId,boolean lock) throws SQLException {
        if (c==null || (lock && c.getAutoCommit()) || purpose==null || sale==null || !actor.equals(actorId)
                || purpose==JackyunOrderLedger.Purpose.RECOVER_INTERRUPTED) return false;
        try {
            var os=rows(c,lock,"SELECT * FROM cocoflash_purchase_order WHERE order_no=? AND tenant_id=? AND member_id=? FOR UPDATE",sale.source(),tenant,member);
            if (os.size()!=1) return false;
            var o=os.get(0); String quote=(String)o.get("quote_id");
            var users=rows(c,lock,"SELECT (status=0) AS enabled FROM yshop_user WHERE id=? AND tenant_id=? AND deleted=0 FOR UPDATE",member,tenant);
            if (users.size()!=1) return false;
            var bindings=rows(c,lock,"SELECT state,order_no FROM cocoflash_quote_order_binding WHERE tenant_id=? AND member_id=? AND quote_id=? FOR UPDATE",tenant,member,quote);
            if (bindings.size()!=1 || !eq("SINGLE",bindings.get(0).get("state")) || !eq(sale.source(),bindings.get(0).get("order_no"))) return false;
            var originals=rows(c,lock,"SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND quote_id=? FOR UPDATE",tenant,member,quote);
            if (originals.size()!=1 || !eq(sale.source(),originals.get(0).get("order_no"))) return false;
            var quotes=rows(c,lock,"SELECT snapshot_json FROM cocoflash_checkout_quote WHERE id=? AND tenant_id=? AND member_id=? FOR UPDATE",quote,tenant,member);
            JsonNode snap=json.readTree((String)o.get("snapshot_json"));
            if (quotes.size()!=1 || !snap.equals(json.readTree((String)quotes.get(0).get("snapshot_json")))) return false;
            CheckoutQuoteService.Snapshot snapshot=json.treeToValue(snap,CheckoutQuoteService.Snapshot.class);
            var stored=rows(c,lock,"SELECT line_id,sku_id,line_json FROM cocoflash_purchase_order_line WHERE order_no=? ORDER BY sku_id FOR UPDATE",sale.source());
            if (snapshot.lines()==null || stored.size()!=snapshot.lines().size() || stored.isEmpty()) return false;
            List<PurchaseOrderStore.OrderLine> lines=new ArrayList<>(); Set<Long> seen=new HashSet<>();
            for (var row:stored) {
                var l=json.readValue((String)row.get("line_json"),CheckoutQuoteService.QuoteLine.class);
                if (num(row.get("sku_id"))!=l.skuId() || !seen.add(l.skuId())) return false;
                var original=snapshot.lines().stream().filter(x->x.skuId()==l.skuId()).toList();
                if (original.size()!=1 || !original.get(0).equals(l)) return false;
                lines.add(new PurchaseOrderStore.OrderLine((String)row.get("line_id"),l.skuId(),l.productId(),l.displayName(),l.values(),l.erpInstance(),l.erpSkuId(),l.boxes(),l.unitFen(),l.lineFen(),l.availableBoxes(),l.buyable(),l.reason()));
            }
            var view=new PurchaseOrderStore.OrderView(true,sale.source(),(String)o.get("state"),time(o.get("payment_deadline")),"",List.of(),lines,snapshot,false,null,0,null,null,null,null,null,null,yes(o.get("cancel_requested")),Map.of());
            var mapped=JackyunCheckoutOrder.from(view);
            if (!mapped.equals(sale.localIdentity())) return false;
            if (purpose==JackyunOrderLedger.Purpose.OBSERVE_INTERRUPTED) return true;
            if (purpose==JackyunOrderLedger.Purpose.ABANDON_PRE_DISPATCH) return true;
            var trades=rows(c,lock,"SELECT * FROM cocoflash_mock_wechat_trade WHERE order_no=? FOR UPDATE",sale.source());
            var receipts=rows(c,lock,"SELECT * FROM cocoflash_payment_receipt WHERE order_no=? FOR UPDATE",sale.source());
            if (trades.size()>1 || receipts.size()>1) return false;
            Map<String,Object> trade=trades.isEmpty()?null:trades.get(0);
            LocalDateTime now=LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
            boolean merchant=trade!=null && trade.get("request_id") instanceof String request && request.matches("[0-9a-f]{32}") && eq("LOCAL-MERCHANT",trade.get("merchant_id")) && eq("LOCAL-APP",trade.get("app_id"))
                    && eq("CNY",trade.get("currency")) && num(trade.get("amount_fen"))==sale.totalFen();
            LocalDateTime requestedAt=trade==null?null:time(trade.get("created_at"));
            LocalDateTime paidAt=trade==null?null:time(trade.get("paid_at"));
            boolean paid=merchant && requestedAt!=null && paidAt!=null && !requestedAt.isAfter(paidAt) && !paidAt.isAfter(now)
                    && eq("SUCCESS",trade.get("state")) && trade.get("transaction_id") instanceof String txn && txn.matches("[0-9a-f]{32}")
                    && receipts.size()==1 && eq(trade.get("transaction_id"),receipts.get(0).get("transaction_id"))
                    && num(receipts.get(0).get("amount_fen"))==sale.totalFen() && eq(time(trade.get("paid_at")),time(receipts.get(0).get("paid_at")))
                    && time(receipts.get(0).get("observed_at"))!=null && !time(receipts.get(0).get("observed_at")).isBefore(paidAt)
                    && !time(receipts.get(0).get("observed_at")).isAfter(now);
            String state=(String)o.get("state"); LocalDateTime deadline=time(o.get("payment_deadline"));
            if (purpose==JackyunOrderLedger.Purpose.CREATE)
                return yes(users.get(0).get("enabled")) && Set.of("LOCK_PENDING","LOCK_UNKNOWN").contains(state) && yes(o.get("send_started")) && !yes(o.get("cancel_requested")) && deadline==null && trade==null && receipts.isEmpty() && eligible(c,snapshot,lock);
            if (purpose==JackyunOrderLedger.Purpose.AUDIT || purpose==JackyunOrderLedger.Purpose.REAUDIT || purpose==JackyunOrderLedger.Purpose.PROJECT_WAREHOUSE) {
                var heldRows=rows(c,lock,"SELECT held_observed_at FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE",sale.source());
                LocalDateTime held=heldRows.size()==1?time(heldRows.get(0).get("held_observed_at")):null;
                if (held==null || held.isAfter(now) || deadline==null || !deadline.equals(held.plusMinutes(15)) || requestedAt==null || requestedAt.isBefore(held) || paidAt==null || paidAt.isBefore(held)) return false;
                if (purpose!=JackyunOrderLedger.Purpose.AUDIT && !PaymentChronology.valid(c,sale.source(),true,lock)) return false;
                return yes(users.get(0).get("enabled")) && (purpose==JackyunOrderLedger.Purpose.PROJECT_WAREHOUSE ? Set.of("PAID_PENDING_HANDOFF","PAYMENT_CHECK_PENDING","REVIEW_ALLOWED").contains(state) && JackyunDurableEvidence.terminal(c,sale,true) : Set.of("PAID_PENDING_HANDOFF","REVIEW_ALLOWED").contains(state)) && !yes(o.get("cancel_requested")) && paid
                        && deadline!=null && time(trade.get("paid_at")).isBefore(deadline) && eligible(c,snapshot,lock)
                        && rows(c,lock,"SELECT refund_no FROM cocoflash_mock_refund WHERE order_no=? FOR UPDATE",sale.source()).isEmpty();
            }
            if (purpose==JackyunOrderLedger.Purpose.PROJECT_ABANDONED) {
                if (!JackyunDurableEvidence.abandoned(c,sale)) return false;
                var ledger=rows(c,lock,"SELECT phase,order_json,trade_no,trade_id,observation_json,held_observed_at,wms_job_no,wms_observed_at,active_action,preflight_owner FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE",sale.source());
                if (ledger.size()!=1 || !eq("ABANDONED",ledger.get(0).get("phase")) || !sale.equals(json.readValue((String)ledger.get(0).get("order_json"),JackyunSaleClient.Order.class))) return false;
                if (java.util.stream.Stream.of("trade_no","trade_id","observation_json","held_observed_at","wms_job_no","wms_observed_at","active_action","preflight_owner").anyMatch(k -> ledger.get(0).get(k)!=null)) return false;
                return yes(o.get("send_started")) && trades.isEmpty() && receipts.isEmpty()
                    && rows(c,lock,"SELECT refund_no FROM cocoflash_mock_refund WHERE order_no=? FOR UPDATE",sale.source()).isEmpty()
                    && rows(c,lock,"SELECT action FROM cocoflash_jky_sale_command WHERE source_no=? FOR UPDATE",sale.source()).isEmpty()
                    && rows(c,lock,"SELECT sku_id FROM cocoflash_jky_sale_sku_guard WHERE owner_source=? FOR UPDATE",sale.source()).isEmpty();
            }
            if (purpose==JackyunOrderLedger.Purpose.CANCEL || purpose==JackyunOrderLedger.Purpose.PROJECT_RELEASE) {
                boolean projection=purpose==JackyunOrderLedger.Purpose.PROJECT_RELEASE;
                if (!Set.of("CANCEL_REQUESTED","RELEASE_PENDING","CANCEL_PENDING_PAYMENT_CHECK","REFUND_PENDING").contains(state) && !(projection && Set.of("CANCELLED","REFUNDED","SHORTAGE").contains(state))) return false;
                var ledger=rows(c,lock,projection ? "SELECT phase,order_json,observation_json,trade_no,trade_id,active_action,partial_observation_json FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE" : "SELECT phase FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE",sale.source());
                if (projection) {
                    if (!JackyunDurableEvidence.terminal(c,sale,false)) return false;
                    if (ledger.size()!=1 || !eq("RELEASED",ledger.get(0).get("phase")) || !eq("CANCEL",ledger.get(0).get("active_action"))
                            || !sale.equals(json.readValue((String)ledger.get(0).get("order_json"),JackyunSaleClient.Order.class))) return false;
                    var obs=json.readValue((String)ledger.get(0).get("observation_json"),JackyunSaleClient.Result.class);
                    if (!JackyunOrderLedger.token(obs.tradeNo()) || !JackyunOrderLedger.token(obs.tradeId()) || obs.state()!=JackyunSaleClient.State.RELEASED || !eq(obs.tradeNo(),ledger.get(0).get("trade_no")) || !eq(obs.tradeId(),ledger.get(0).get("trade_id"))) return false;
                    var commands=rows(c,lock,"SELECT action FROM cocoflash_jky_sale_command WHERE source_no=? FOR UPDATE",sale.source());
                    if (commands.stream().filter(row->eq("CANCEL",row.get("action"))).count()!=1 || commands.stream().anyMatch(row->eq("AUDIT",row.get("action")) || eq("REAUDIT",row.get("action")))) return false;
                }
                boolean partial=ledger.size()==1 && (eq("HELD_OR_PARTIAL",ledger.get(0).get("phase")) || projection && Set.of("RELEASE_PENDING","SHORTAGE").contains(state));
                if (projection && Set.of("RELEASE_PENDING","SHORTAGE").contains(state) && !yes(o.get("cancel_requested"))) {
                    Object saved=ledger.get(0).get("partial_observation_json");
                    if (!(saved instanceof String raw)) return false;
                    var prior=json.readValue(raw,JackyunSaleClient.Result.class);
                    if (prior.state()!=JackyunSaleClient.State.PARTIAL || !eq(prior.tradeNo(),ledger.get(0).get("trade_no")) || !eq(prior.tradeId(),ledger.get(0).get("trade_id")) || prior.deltas()==null || prior.deltas().size()!=sale.lines().size()) return false;
                    List<PurchaseOrderStore.Shortage> shortages=new ArrayList<>();
                    for (int i=0;i<sale.lines().size();i++) {
                        var item=sale.lines().get(i); var delta=prior.deltas().get(i);
                        if (!eq(item.skuId(),delta.skuId()) || delta.locked()<0 || delta.locked()>item.quantity()) return false;
                        var matched=lines.stream().filter(line->eq(line.lineId(),item.sourceLine())).toList();
                        if (matched.size()!=1 || matched.get(0).boxes()!=item.quantity()) return false;
                        var local=matched.get(0); int locked=Math.toIntExact(delta.locked());
                        if (locked<local.boxes()) shortages.add(new PurchaseOrderStore.Shortage(local.skuId(),local.boxes(),locked,local.boxes()-locked));
                    }
                    if (shortages.isEmpty() || !shortages.equals(Arrays.asList(json.readValue((String)o.get("shortages_json"),PurchaseOrderStore.Shortage[].class)))) return false;
                }
                boolean requested=yes(o.get("cancel_requested")) || partial || Set.of("REFUND_PENDING","REFUNDED").contains(state) || deadline!=null && !now.isBefore(deadline);
                if (!requested) return false;
                var refunds=rows(c,lock,"SELECT * FROM cocoflash_mock_refund WHERE order_no=? FOR UPDATE",sale.source());
                if (Set.of("REFUND_PENDING","REFUNDED").contains(state)) {
                    if (!paid || sale.totalFen()<=0 || refunds.size()!=1) return false;
                    var refund=refunds.get(0); LocalDateTime completed=time(refund.get("completed_at"));
                    return eq(UUID.nameUUIDFromBytes(("CANCEL_FULL:"+sale.source()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-",""),refund.get("refund_no"))
                            && eq("CANCEL_FULL",refund.get("purpose")) && eq("SUCCESS",refund.get("state"))
                            && eq(trade.get("transaction_id"),refund.get("transaction_id"))
                            && num(refund.get("amount_fen"))==sale.totalFen()
                            && completed!=null && !completed.isBefore(paidAt) && !completed.isAfter(now);
                }
                if (!refunds.isEmpty()) return false;
                if (trade==null) return receipts.isEmpty();
                if (!merchant || requestedAt==null || requestedAt.isAfter(now)) return false;
                return eq("CLOSED",trade.get("state")) && receipts.isEmpty()
                        && trade.get("transaction_id")==null && trade.get("paid_at")==null;
            }
            return false;
        } catch (SQLException e) { throw e; }
        catch (Exception e) { return false; }
    }
    private boolean eligible(Connection c, CheckoutQuoteService.Snapshot s, boolean lock) throws SQLException {
        var subjects=rows(c,lock,"SELECT id,buyer_role,state,valid_until FROM cocoflash_buyer_subject WHERE tenant_id=? AND member_id=? FOR UPDATE",tenant,member);
        var apps=rows(c,lock,"SELECT state FROM cocoflash_buyer_application WHERE tenant_id=? AND member_id=? FOR UPDATE",tenant,member);
        if (subjects.size()>1 || apps.size()>1) return false;
        Map<String,Object> subject=subjects.isEmpty()?null:subjects.get(0);
        String id=subject==null?null:(String)subject.get("id");
        boolean active=subject!=null && eq("ACTIVE",subject.get("state")) && apps.size()==1 && eq("APPROVED",apps.get(0).get("state"))
                && subject.get("valid_until") instanceof java.sql.Date d && !d.toLocalDate().isBefore(LocalDate.now(clock));
        String role=active?(String)subject.get("buyer_role"):"RETAIL";
        return eq(role,s.role()) && eq(id,s.subjectId());
    }
}
