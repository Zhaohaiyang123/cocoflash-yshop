package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.PurchaseOrderStore.OrderView;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunShipmentBook;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.time.ZoneId;
import java.util.*;

/** Local projections only. A buyer receipt is separate from the carrier timeline. */
@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class BuyerOrderCenter {
    public record Payment(long amountFen,long paidAt,String transactionId,String channel) {}
    public record Review(int score,String comment) {}
    public record Confirm(String orderNo,String shipmentVersion) {}
    public record Rate(String orderNo,JsonNode score,JsonNode comment) {}
    public record Entry(OrderView order,String category,String statusText,long createdAt,boolean hasAfterSale,
                        boolean canConfirm,boolean canReview,String shipmentVersion,Long confirmedAt,Review review,Payment payment,
                        ShipmentReadback.Result confirmationShipment) {}
    public record Page(List<Entry> list,int total,Map<String,Integer> counts) {}
    private record Original(String no,long createdAt) {}
    private record Receipt(String version,long confirmedAt,Review review) {}
    private record Status(String category,String text,String version,ShipmentReadback.Result confirmationShipment) {
        Status(String category,String text) { this(category,text,null,null); }
    }
    private static final List<String> FILTERS=List.of("ALL","PAY","SHIP","RECEIVE","REVIEW","AFTER_SALE","CLOSED");
    private static final Status CHECK=new Status("CHECK","订单资料待核实");
    private static final String ORIGINAL="SELECT order_no,created_at FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=?";
    private static final org.springframework.jdbc.core.RowMapper<Original> ROW=(rs,n)->new Original(rs.getString(1),
            rs.getTimestamp(2).toLocalDateTime().atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli());
    private final JdbcTemplate db;
    private final PurchaseOrderStore orders;
    private final ShipmentReadback shipments;
    private final OrdinaryAfterSaleService cases;
    private final SupplierPort supplier;
    private final OriginalPaymentFacts ledger;
    private final ObjectMapper json;

    public BuyerOrderCenter(JdbcTemplate db,PurchaseOrderStore orders,ShipmentReadback shipments,
                            OrdinaryAfterSaleService cases,SupplierPort supplier,ObjectMapper json) {
        this.db=db; this.orders=orders; this.shipments=shipments; this.cases=cases;
        this.supplier=supplier; this.ledger=new OriginalPaymentFacts(db); this.json=json;
    }

    public Page page(long tenant,long member,int page,int size,String filter,String query) {
        if (page<1 || size<1 || size>100 || !FILTERS.contains(filter) || query.length()>200)
            throw new IllegalArgumentException("请检查筛选条件和页码");
        String q=query.strip().toLowerCase(Locale.ROOT);
        Map<String,Integer> counts=new LinkedHashMap<>();
        FILTERS.forEach(key->counts.put(key,0));
        List<Entry> result=new ArrayList<>();
        long skip=(long)(page-1)*size;
        // Let each cached shipment read release its own locks before inspecting the next original.
        for (var row:db.query(ORIGINAL+" ORDER BY created_at DESC,order_no DESC",ROW,tenant,member)) {
            var order=orders.centerView(tenant,member,row.no());
            if (!matches(order,q)) continue;
            Entry entry=project(tenant,member,row,order,receipt(tenant,member,row.no()));
            for (String key:FILTERS) {
                if ("ALL".equals(key) || key.equals(entry.category()) || ("AFTER_SALE".equals(key) && entry.hasAfterSale())) {
                    int count=counts.merge(key,1,Integer::sum);
                    if (filter.equals(key) && count>skip && result.size()<size) result.add(entry);
                }
            }
        }
        return new Page(result,counts.get(filter),counts);
    }

    private static boolean matches(OrderView order,String q) {
        if (q.isEmpty() || order.orderNo().contains(q)) return true;
        for (var line:order.lines()) {
            if (line.displayName()!=null && line.displayName().toLowerCase(Locale.ROOT).contains(q)) return true;
            if (line.values()!=null && line.values().values().stream().anyMatch(v->v!=null && v.toLowerCase(Locale.ROOT).contains(q))) return true;
        }
        return false;
    }

    private Original original(long tenant,long member,String no,boolean lock) {
        if (!PurchaseOrderStore.validOrderNo(no)) throw new IllegalArgumentException("订单不存在");
        var rows=db.query(ORIGINAL+" AND order_no=?"+(lock?" FOR UPDATE":""),ROW,tenant,member,no);
        if (rows.size()!=1 || !no.equals(rows.get(0).no())) throw new IllegalArgumentException("订单不存在");
        return rows.get(0);
    }

    private Receipt receipt(long tenant,long member,String no) {
        var rows=db.query("SELECT shipment_version,confirmed_ms,score,review_comment FROM cocoflash_buyer_receipt WHERE tenant_id=? AND member_id=? AND order_no=?",
                (rs,n)->new Receipt(rs.getString(1),rs.getLong(2),rs.getObject(3)==null?null:new Review(rs.getInt(3),rs.getString(4))),tenant,member,no);
        return rows.isEmpty()?null:rows.get(0);
    }

    public Entry detail(long tenant,long member,String no) {
        return entry(tenant,member,original(tenant,member,no,false),receipt(tenant,member,no));
    }

    private Entry entry(long tenant,long member,Original row,Receipt saved) {
        return project(tenant,member,row,orders.centerView(tenant,member,row.no()),saved);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Entry confirm(long tenant,long member,Confirm request) {
        String no=request.orderNo();
        var row=original(tenant,member,no,true);
        var saved=receipt(tenant,member,no);
        Entry current=entry(tenant,member,row,saved);
        if (saved!=null && saved.version().equals(request.shipmentVersion())) return current;
        if (!current.canConfirm() || !current.shipmentVersion().equals(request.shipmentVersion()))
            throw new IllegalArgumentException("包裹或订单状态已变化，请刷新后核对");
        db.update("INSERT INTO cocoflash_buyer_receipt(tenant_id,member_id,order_no,shipment_version,confirmed_ms) VALUES(?,?,?,?,?)",
                tenant,member,no,current.shipmentVersion(),System.currentTimeMillis());
        return detail(tenant,member,no);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Entry review(long tenant,long member,Rate request) {
        JsonNode score=request.score(), comment=request.comment();
        if (score==null || !score.isIntegralNumber() || !score.canConvertToInt() || score.intValue()<1 || score.intValue()>5)
            throw new IllegalArgumentException("请选择一至五星");
        if (comment!=null && !comment.isNull() && !comment.isTextual()) throw new IllegalArgumentException("请填写文字评价");
        String text=comment==null || comment.isNull()?"":comment.textValue();
        if (text.codePointCount(0,text.length())>500 || text.codePoints().anyMatch(c->c>=0xd800 && c<=0xdfff))
            throw new IllegalArgumentException("评价限500字以内");
        String no=request.orderNo();
        var row=original(tenant,member,no,true);
        var saved=receipt(tenant,member,no);
        Entry current=entry(tenant,member,row,saved);
        if (new Review(score.intValue(),text).equals(current.review())) return current;
        if (!current.canReview()) throw new IllegalArgumentException("当前订单不可评价或已经评价");
        int changed=db.update("UPDATE cocoflash_buyer_receipt SET score=?,review_comment=?,reviewed_ms=? WHERE tenant_id=? AND member_id=? AND order_no=? AND score IS NULL",
                score.intValue(),text,System.currentTimeMillis(),tenant,member,no);
        if (changed!=1) throw new IllegalArgumentException("评价已变化，请刷新后核对");
        return detail(tenant,member,no);
    }

    private Entry project(long tenant,long member,Original row,OrderView order,Receipt saved) {
        var facts=ledger.read(row.no(),order.snapshot()==null?null:order.snapshot().totalFen());
        var history=db.queryForList("SELECT after_sale_no,state,refund_no,refund_actor,refund_requested_at FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND order_no=?",tenant,member,row.no());
        boolean refund=!db.queryForList("SELECT refund_no FROM cocoflash_mock_refund WHERE order_no=? LIMIT 1",row.no()).isEmpty();
        boolean blocked=refund || history.stream().anyMatch(a->!cases.inactiveDecline(a));
        Payment payment=facts.paid() && !facts.trade().request().equals(facts.trade().transaction())
                ?new Payment(facts.trade().amount(),facts.paidMillis(),facts.trade().transaction(),"LOCAL_SIMULATOR"):null;
        Status status=status(tenant,member,order,facts,payment,saved,blocked);
        boolean pay="PAY".equals(status.category());
        Long paid=payment==null?null:payment.paidAt();
        // The legacy simulator view can contain a receipt without a matching merchant record.
        if (!Objects.equals(order.paidAt(),paid) || order.canPay()!=pay || !Objects.equals(order.refundState(),facts.refundState())) {
            order=new OrderView(true,row.no(),order.state(),order.paymentDeadline(),order.reason(),order.shortages(),order.lines(),
                    order.snapshot(),pay,paid,order.serverNow(),facts.refundState(),order.inventoryReleaseState(),order.handoffNo(),
                    order.warehouseAcceptedAt(),order.originalState(),order.originalReason(),order.cancelRequested(),order.retailLensConsent());
        }
        return new Entry(order,status.category(),status.text(),row.createdAt(),refund || !history.isEmpty(),
                "RECEIVE".equals(status.category()),"REVIEW".equals(status.category()),status.version(),
                saved==null?null:saved.confirmedAt(),saved==null?null:saved.review(),payment,status.confirmationShipment());
    }

    private Status status(long tenant,long member,OrderView order,OriginalPaymentFacts.Facts facts,Payment payment,Receipt saved,boolean blocked) {
        String state=order.state();
        if (order.snapshot()==null || "HISTORIC_REVIEW".equals(state)) return CHECK;
        if ("REFUNDED".equals(state) && payment!=null && "SUCCESS".equals(facts.refundState()) && "RELEASED".equals(order.inventoryReleaseState()))
            return new Status("CLOSED","已退款");
        if (Set.of("CANCELLED","SHORTAGE").contains(state) && (!facts.attempted() || facts.closedUnpaid())
                && (order.inventoryReleaseState()==null || "RELEASED".equals(order.inventoryReleaseState())))
            return new Status("CLOSED","SHORTAGE".equals(state)?"库存不足，已关闭":"已取消");
        if (order.cancelRequested() || state.startsWith("CANCEL")) return new Status("CHECK","取消进度待核实");
        if ("WAIT_PAY".equals(state) && order.canPay() && !blocked && saved==null && (!facts.attempted() || facts.unpaid())
                && (supplier.isNative() || "LOCKED".equals(order.inventoryReleaseState()))) return new Status("PAY","待付款");
        if ("WAIT_PAY".equals(state) || state.startsWith("PAYMENT")) return new Status("CHECK","付款确认中");
        if (payment==null) return CHECK;
        if ("REFUND_PENDING".equals(state)) return new Status("CHECK","退款进度待核实");
        if ("QUALIFICATION_HOLD".equals(state)) return new Status("CHECK","已付款，待核实进货资格");
        if (order.paymentDeadline()==null || !facts.trade().paid().isBefore(order.paymentDeadline())
                || !Objects.equals(order.paidAt(),payment.paidAt())) return CHECK;
        if ("PAID_PENDING_HANDOFF".equals(state) && state.equals(order.originalState()) && saved==null)
            return new Status("SHIP","已付款，待安排发货");
        if (!Set.of("PAID_WAIT_WAREHOUSE","PAID","SHIPPED","COMPLETED").contains(state)
                || !present(order.handoffNo()) || order.warehouseAcceptedAt()==null || order.warehouseAcceptedAt()<payment.paidAt()
                || order.warehouseAcceptedAt()>System.currentTimeMillis() || !order.shortages().isEmpty()
                || (supplier.isNative()?order.inventoryReleaseState()!=null:!"LOCKED".equals(order.inventoryReleaseState()))) return CHECK;
        var shipment=shipments.memberReadOnly(tenant,member,order.orderNo());
        if (saved==null && shipment.packages().isEmpty() && Set.of("PAID_WAIT_WAREHOUSE","PAID").contains(state))
            return new Status("SHIP","NOT_SHIPPED".equals(shipment.state()) && shipment.incompleteReason()==null?"待发货":"仓库已接单，发货待核实");
        if (saved==null && "PARTIAL".equals(shipment.state()) && shipment.shippedBoxes()!=null && shipment.shippedBoxes()>0)
            return new Status("SHIP",shipment.incompleteReason()==null?"部分发货":"部分发货，物流待核实");
        if (blocked) return new Status("CHECK","请查看退款售后进度");
        String version=dispatchVersion(tenant,member,order,shipment,payment);
        if (version==null) return new Status("CHECK","物流资料待核实");
        if (saved==null) return new Status("RECEIVE","待收货",version,shipment);
        if (!version.equals(saved.version()) || saved.confirmedAt()<payment.paidAt() || saved.confirmedAt()>System.currentTimeMillis()) return CHECK;
        return saved.review()==null?new Status("REVIEW","待评价",version,shipment):new Status("DONE","已评价",version,null);
    }

    private static boolean present(String value) {
        return value!=null && !Set.of("","null","undefined","none","-","0").contains(value.strip().toLowerCase(Locale.ROOT));
    }

    private boolean reliable(long tenant,long member,ShipmentReadback.Result shipment) {
        if (!supplier.isNative()) return shipment.incompleteReason()==null;
        var attempts=db.query("SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE tenant_id=? AND member_id=? AND order_no=? AND applied_run=next_run",
                (r,n)->r.getString(1),tenant,member,shipment.orderNo());
        if (attempts.size()!=1 || attempts.get(0)==null) return false;
        try {
            var attempt=json.readValue(attempts.get(0),JackyunShipmentBook.Attempt.class);
            if (attempt==null || attempt.shipment()!=co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunParcelNormalizer.Shipment.SHIPPED) return false;
            if (attempt.outcome()==JackyunShipmentBook.AttemptOutcome.RECONCILED) return shipment.incompleteReason()==null;
            // A missing lot does not invalidate the actual waybill and quantities. No other gap is eligible.
            return attempt.outcome()==JackyunShipmentBook.AttemptOutcome.PARTIAL && attempt.reasons()!=null
                    && attempt.reasons().stream().anyMatch(r->r!=null && "LOT_MISSING".equals(r.code()))
                    && attempt.reasons().stream().allMatch(r->r!=null && r.code()!=null && Set.of("READ_PARTIAL","WMS_LOT_UNAVAILABLE","LOT_MISSING").contains(r.code()));
        } catch (java.io.IOException invalid) { return false; }
    }

    private String dispatchVersion(long tenant,long member,OrderView order,ShipmentReadback.Result shipment,Payment payment) {
        if (!order.orderNo().equals(shipment.orderNo()) || !"SHIPPED".equals(shipment.state()) || shipment.packages().isEmpty()
                || !Objects.equals(shipment.shippedBoxes(),order.snapshot().boxes()) || shipment.orderedBoxes()!=order.snapshot().boxes()
                || !Objects.equals(shipment.outstandingBoxes(),0) || !reliable(tenant,member,shipment)) return null;
        Map<String,PurchaseOrderStore.OrderLine> originals=new HashMap<>();
        Map<String,Integer> remaining=new HashMap<>();
        for (var line:order.lines()) {
            originals.put(line.lineId(),line);
            remaining.put(line.lineId(),line.boxes());
        }
        var parcels=new TreeMap<String,Object>();
        var tracking=new HashSet<String>();
        long now=System.currentTimeMillis();
        for (var p:shipment.packages()) {
            if (!present(p.parcelId()) || !present(p.carrier()) || !present(p.trackingNo()) || !tracking.add(p.trackingNo().strip())
                    || p.dispatchedAt()==null || p.dispatchedAt()<payment.paidAt() || p.dispatchedAt()>now || p.lines().isEmpty()
                    // Native WMS observation can follow dispatch. Only the simulator records actual acceptance.
                    || !supplier.isNative() && p.dispatchedAt()<order.warehouseAcceptedAt()
                    || p.pickedUpAt()!=null && (p.pickedUpAt()<p.dispatchedAt() || p.pickedUpAt()>now)
                    || p.signedAt()!=null && (p.pickedUpAt()==null || p.signedAt()<p.pickedUpAt() || p.signedAt()>now)) return null;
            var boxes=new TreeMap<String,Integer>();
            for (var line:p.lines()) {
                var original=originals.get(line.lineId());
                if (original==null || !Objects.equals(original.erpInstance(),line.erpInstance()) || !Objects.equals(original.erpSkuId(),line.erpSkuId())
                        || line.boxes()<1 || line.boxes()>remaining.get(line.lineId())) return null;
                remaining.merge(line.lineId(),-line.boxes(),Integer::sum);
                boxes.merge(line.lineId(),line.boxes(),Integer::sum);
            }
            if (parcels.put(p.parcelId().strip(),List.of(p.carrier(),p.trackingNo(),p.dispatchedAt(),boxes))!=null) return null;
        }
        if (remaining.values().stream().anyMatch(n->n!=0)) return null;
        // Later carrier milestones and lot enrichment do not create a different dispatch.
        try {
            byte[] data=json.writeValueAsBytes(List.of(order.orderNo(),payment.transactionId(),order.handoffNo(),parcels));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException("无法核对包裹",error);
        }
    }
}
