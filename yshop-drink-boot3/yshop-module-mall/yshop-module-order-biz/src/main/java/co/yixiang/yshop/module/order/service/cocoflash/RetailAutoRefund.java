package co.yixiang.yshop.module.order.service.cocoflash;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/** Synthetic warehouse evidence and serialized per-buyer monthly reservations. */
@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class RetailAutoRefund {
    private final JdbcTemplate db;
    private final PurchaseOrderStore orders;
    private final SupplierPort erp;
    private final ShipmentReadback shipments;
    public RetailAutoRefund(JdbcTemplate db, PurchaseOrderStore orders, SupplierPort erp, ShipmentReadback shipments) { this.db=db; this.orders=orders; this.erp=erp; this.shipments=shipments; }
    private static LocalDateTime time(Object v) { return v instanceof LocalDateTime t?t:v instanceof Timestamp t?t.toLocalDateTime():null; }
    private static boolean yes(Object v) { return v instanceof Boolean b?b:v instanceof Number n&&n.intValue()!=0; }
    private LocalDateTime accepted(String no) {
        var h=db.queryForList("SELECT accepted_at FROM cocoflash_mock_handoff WHERE order_no=? AND state='ACCEPTED'",no);
        return h.size()==1?time(h.get(0).get("accepted_at")):null;
    }
    public boolean early(PurchaseOrderStore.OrderView order, LocalDateTime applied) {
        if (erp.isNative()) return false;
        return RetailRefundPolicy.early(order.snapshot().role(),accepted(order.orderNo()),applied);
    }
    /** Called while the original order is locked, after its application lines are persisted. */
    public void choose(long tenant,long member,PurchaseOrderStore.OrderView order,String id,LocalDateTime applied) {
        if (erp.isNative() || !"RETAIL".equals(order.snapshot().role())) return;
        boolean priority=early(order,applied);
        if (!priority && !wholeEligible(tenant,member,order,id)) return;
        String rule=priority?"WITHIN_60":"MONTHLY_WHOLE";
        if (!priority) {
            var user=db.queryForList("SELECT id FROM yshop_user WHERE id=? AND tenant_id=? FOR UPDATE",member,tenant);
            if (user.size()!=1) return;
            String month=YearMonth.from(applied).toString();
            var active=db.queryForList("SELECT after_sale_no FROM cocoflash_retail_auto_claim WHERE tenant_id=? AND member_id=? AND application_month=? AND rule_name='MONTHLY_WHOLE' AND state IN ('IN_FLIGHT','SUCCESS') FOR UPDATE",tenant,member,month);
            if (active.size()>=3) return;
        }
        db.update("INSERT INTO cocoflash_retail_auto_claim(after_sale_no,tenant_id,member_id,application_month,rule_name,state,created_at,updated_at) VALUES (?,?,?,?,?,'IN_FLIGHT',?,?)",id,tenant,member,YearMonth.from(applied).toString(),rule,applied,applied);
        db.update("UPDATE cocoflash_after_sale SET state='AUTO_STOP_PENDING',decision_reason=?,updated_at=? WHERE after_sale_no=?",rule,LocalDateTime.now(),id);
    }
    private boolean wholeEligible(long tenant,long member,PurchaseOrderStore.OrderView order,String id) {
        var lines=db.queryForList("SELECT line_id,SUM(boxes) AS boxes FROM cocoflash_after_sale_line WHERE after_sale_no=? GROUP BY line_id",id);
        if (lines.size()!=order.lines().size()) return false;
        for (var line:order.lines()) {
            long count=lines.stream().filter(r->line.lineId().equals(r.get("line_id"))).mapToLong(r->((Number)r.get("boxes")).longValue()).sum();
            if (count!=line.boxes()) return false;
        }
        SupplierPort.Sale sale;
        try { sale=erp.read(order.orderNo()); } catch (RuntimeException unavailable) { return false; }
        if (sale==null || !"LOCKED".equals(sale.state()) || !orders.consistent(order,sale)) return false;
        var shipping=shipments.member(tenant,member,order.orderNo());
        return RetailRefundPolicy.monthly(order.snapshot().role(),true,shipping.incompleteReason()==null && "NOT_SHIPPED".equals(shipping.state()),evidence(order,true),true,false);
    }
    private boolean evidence(PurchaseOrderStore.OrderView order, boolean requireStock) {
        var handoff=db.queryForList("SELECT handoff_no FROM cocoflash_mock_handoff WHERE order_no=? AND state='ACCEPTED'",order.orderNo());
        var job=db.queryForList("SELECT handoff_no,read_complete FROM cocoflash_mock_shipment_job WHERE order_no=?",order.orderNo());
        if (handoff.size()!=1 || job.size()!=1 || !Objects.equals(handoff.get(0).get("handoff_no"),job.get(0).get("handoff_no")) || !yes(job.get(0).get("read_complete"))) return false;
        String h=(String)handoff.get(0).get("handoff_no");
        var source=db.queryForList("SELECT * FROM cocoflash_mock_retail_source WHERE order_no=?",order.orderNo());
        if (source.size()!=order.lines().size()) return false;
        for (var l:order.lines()) {
            var match=source.stream().filter(x->l.lineId().equals(x.get("line_id"))).toList();
            if (match.size()!=1) return false;
            var row=match.get(0);
            if (!Objects.equals(h,row.get("handoff_no")) || !Objects.equals(l.erpInstance(),text(row.get("erp_instance"))) || !Objects.equals(l.erpSkuId(),text(row.get("erp_sku_id"))) || ((Number)row.get("boxes")).intValue()!=l.boxes() || !yes(row.get("read_complete")) || !yes(row.get("stop_available")) || (requireStock && (!yes(row.get("in_stock")) || !yes(row.get("resellable"))))) return false;
        }
        var parcels=db.queryForList("SELECT handoff_no,dispatched_at,picked_up_at,signed_at FROM cocoflash_mock_parcel WHERE order_no=?",order.orderNo());
        for (var p:parcels) {
            if (!Objects.equals(h,p.get("handoff_no"))) return false;
            if (requireStock && (p.get("dispatched_at")!=null || p.get("picked_up_at")!=null || p.get("signed_at")!=null)) return false;
        }
        return true;
    }
    /** Read back the same original and atomically persist one local stop per requested line. */
    public boolean stop(long tenant,long member,String id) {
        if (erp.isNative()) return false;
        var claims=db.queryForList("SELECT rule_name FROM cocoflash_retail_auto_claim WHERE after_sale_no=? AND state='IN_FLIGHT' FOR UPDATE",id);
        if (claims.size()!=1) return false;
        var rows=db.queryForList("SELECT order_no FROM cocoflash_after_sale WHERE after_sale_no=? AND tenant_id=? AND member_id=? FOR UPDATE",id,tenant,member);
        if (rows.size()!=1) return false;
        String no=(String)rows.get(0).get("order_no"); var order=orders.get(tenant,member,no);
        if (!evidence(order,"MONTHLY_WHOLE".equals(claims.get(0).get("rule_name")))) return false;
        SupplierPort.Sale sale;
        try { sale=erp.read(no); } catch (RuntimeException unavailable) { return false; }
        if (sale==null || !orders.consistent(order,sale)) return false;
        var shipping=shipments.member(tenant,member,no);
        if (shipping.incompleteReason()!=null || "UNKNOWN".equals(shipping.state())) return false;
        var requested=db.queryForList("SELECT line_id,SUM(boxes) AS boxes FROM cocoflash_after_sale_line WHERE after_sale_no=? GROUP BY line_id",id);
        // A package on another original line says nothing about this line.
        // When the same line is partly dispatched and the request does not
        // identify which physical boxes it concerns, retain it for review.
        record StopPlan(String line,int boxes,boolean intercept,Map<String,Object> original) {}
        List<StopPlan> plans=new ArrayList<>();
        for (var item:requested) {
            String line=(String)item.get("line_id"); int boxes=((Number)item.get("boxes")).intValue();
            var prior=db.queryForList("SELECT boxes FROM cocoflash_mock_retail_stop WHERE after_sale_no=? AND line_id=?",id,line);
            if (!prior.isEmpty()) { if (prior.size()!=1 || ((Number)prior.get(0).get("boxes")).intValue()!=boxes) throw new IllegalStateException("停发明细待核实"); continue; }
            var original=db.queryForList("SELECT erp_instance,erp_sku_id,locked_boxes,released_boxes FROM cocoflash_mock_sale_line WHERE order_no=? AND order_line_id=? FOR UPDATE",no,line);
            if (original.size()!=1) throw new IllegalStateException("原销售单明细待核实");
            var o=original.get(0); int locked=((Number)o.get("locked_boxes")).intValue(),released=((Number)o.get("released_boxes")).intValue();
            if (boxes<=0 || boxes>locked-released) throw new IllegalStateException("原销售单锁货数量待核实");
            int shipped=0;
            for (var parcel:shipping.packages()) for (var shippedLine:parcel.lines())
                if (line.equals(shippedLine.lineId())) shipped=Math.addExact(shipped,shippedLine.boxes());
            int unshipped=locked-released-shipped;
            if (unshipped<0 || (shipped>0 && unshipped>0)) return false;
            plans.add(new StopPlan(line,boxes,shipped>0,o));
        }
        boolean releasedAny=false;
        for (var plan:plans) {
            if (!plan.intercept()) {
                int changed=db.update("UPDATE cocoflash_mock_inventory SET available_boxes=available_boxes+? WHERE erp_instance=? AND erp_sku_id=?",plan.boxes(),plan.original().get("erp_instance"),plan.original().get("erp_sku_id"));
                if (changed!=1) throw new IllegalStateException("原库存待核实");
                db.update("UPDATE cocoflash_mock_sale_line SET released_boxes=released_boxes+? WHERE order_no=? AND order_line_id=?",plan.boxes(),no,plan.line());
                releasedAny=true;
            }
            db.update("INSERT INTO cocoflash_mock_retail_stop(after_sale_no,order_no,line_id,boxes,outcome,created_at) VALUES (?,?,?,?,?,?)",id,no,plan.line(),plan.boxes(),plan.intercept()?"INTERCEPT_PENDING":"STOPPED_RELEASED",LocalDateTime.now());
        }
        if (releasedAny) {
            Integer remaining=db.queryForObject("SELECT COALESCE(SUM(locked_boxes-released_boxes),0) FROM cocoflash_mock_sale_line WHERE order_no=?",Integer.class,no);
            db.update("UPDATE cocoflash_mock_sale SET state=? WHERE order_no=?",remaining!=null && remaining==0?"RELEASED":"PARTIAL",no);
        }
        db.update("UPDATE cocoflash_after_sale SET state='REFUND_PENDING',approved_fen=reserved_fen,approved_remedy='REFUND_ONLY',updated_at=? WHERE after_sale_no=? AND state='AUTO_STOP_PENDING'",LocalDateTime.now(),id);
        return true;
    }
    public void refundResult(String id,String state) {
        if ("SUCCESS".equals(state)) db.update("UPDATE cocoflash_retail_auto_claim SET state='SUCCESS',updated_at=? WHERE after_sale_no=? AND state='IN_FLIGHT'",LocalDateTime.now(),id);
        else if ("FAILED".equals(state)) db.update("UPDATE cocoflash_retail_auto_claim SET state='FAILED',updated_at=? WHERE after_sale_no=? AND state='IN_FLIGHT'",LocalDateTime.now(),id);
    }
    private static String text(Object x) { return x instanceof byte[] b?new String(b,java.nio.charset.StandardCharsets.UTF_8):Objects.toString(x,null); }
}
