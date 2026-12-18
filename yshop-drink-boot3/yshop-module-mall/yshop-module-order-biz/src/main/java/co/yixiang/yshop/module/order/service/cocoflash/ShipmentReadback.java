package co.yixiang.yshop.module.order.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
public class ShipmentReadback {
    public record Line(String lineId, String erpInstance, String erpSkuId, int boxes, String lot) {}
    public record Parcel(String parcelId, String carrier, String trackingNo, Long dispatchedAt,
                         Long pickedUpAt, Long signedAt, List<Line> lines) {}
    public record Result(String orderNo, String state, int orderedBoxes, Integer shippedBoxes,
                         Integer outstandingBoxes, List<Parcel> packages, String incompleteReason) {}
    private final JdbcTemplate db;
    private final PurchaseOrderStore orders;
    private final ObjectMapper json;
    private final SupplierPort erp;
    private NativeShipmentBridge nativeShipments;
    @Autowired(required = false)
    public void setNativeShipments(NativeShipmentBridge bridge) { this.nativeShipments=bridge; }
    public ShipmentReadback(JdbcTemplate db, PurchaseOrderStore orders, ObjectMapper json, SupplierPort erp) {
        this.db=db; this.orders=orders; this.json=json; this.erp=erp;
    }
    @Transactional
    public Result member(long tenant, long member, String orderNo) {
        return read(orders.get(tenant,member,orderNo));
    }
    @Transactional
    public Result memberReadOnly(long tenant, long member, String orderNo) {
        var order=orders.get(tenant,member,orderNo);
        if (erp.isNative() && nativeShipments!=null && !"HISTORIC_REVIEW".equals(order.state())) {
            return nativeShipments.memberCached(tenant,member,orderNo).orElseGet(() ->
                    new Result(orderNo,"UNKNOWN",order.lines().stream().mapToInt(PurchaseOrderStore.OrderLine::boxes).sum(),
                            null,null,List.of(),"原包裹资料待核实"));
        }
        return read(order,false);
    }
    @Transactional
    public Result staff(long tenant, String orderNo) {
        var owners=db.query("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?", (rs,n)->rs.getLong(1),tenant,orderNo);
        if (owners.size()!=1) throw new IllegalArgumentException("订单不存在");
        return read(orders.get(tenant,owners.get(0),orderNo));
    }
    public record TraceOrder(String memberId, String orderNo, List<Parcel> packages, String incompleteReason) {}
    public record TracePage(String lot, List<TraceOrder> orders, String nextCursor) {}

    @Transactional
    public TracePage trace(long tenant, String lot, String cursor, int pageSize) {
        if (erp.isNative()) throw new IllegalStateException("原生货源批号查询尚未接入");
        if (blank(lot) || lot.length()>128 || pageSize<1 || pageSize>50 ||
                (cursor!=null && !cursor.matches("(?:[0-9a-f]{32}|[1-9][0-9]{0,19})"))) throw new IllegalArgumentException("批号或页码不正确");
        String after=cursor==null?"":cursor;
        // Page candidate originals, including stale cached positives and incomplete source jobs.
        // Page size applies to candidates, so a page can have no matches and still have a next cursor.
        var candidates=db.query("SELECT o.order_no,o.member_id FROM cocoflash_purchase_order o JOIN ("+
                "SELECT p.order_no FROM cocoflash_mock_parcel_line l JOIN cocoflash_mock_parcel p ON p.parcel_id=l.parcel_id WHERE l.lot=? OR l.lot IS NULL OR l.lot='' "+
                "UNION SELECT p.order_no FROM cocoflash_mock_parcel p WHERE p.dispatched_at IS NOT NULL AND NOT EXISTS (SELECT 1 FROM cocoflash_mock_parcel_line l WHERE l.parcel_id=p.parcel_id) "+
                "UNION SELECT p.order_no FROM cocoflash_mock_parcel p WHERE p.dispatched_at IS NULL AND (p.picked_up_at IS NOT NULL OR p.signed_at IS NOT NULL) "+
                "UNION SELECT order_no FROM cocoflash_shipment_proven_lot WHERE lot=? "+
                "UNION SELECT order_no FROM cocoflash_mock_shipment_job WHERE read_complete=0"+
                ") candidates ON candidates.order_no=o.order_no WHERE o.tenant_id=? AND o.order_no>? ORDER BY o.order_no LIMIT ?",
                (rs,n)->new AbstractMap.SimpleImmutableEntry<>(rs.getString(1),rs.getLong(2)),lot,lot,tenant,after,pageSize+1);
        boolean more=candidates.size()>pageSize;
        if (more) candidates=candidates.subList(0,pageSize);
        List<TraceOrder> found=new ArrayList<>();
        for (var candidate:candidates) {
            Result result=read(orders.get(tenant,candidate.getValue(),candidate.getKey()));
            List<Parcel> matches=new ArrayList<>();
            for (var parcel:result.packages()) {
                var lines=parcel.lines().stream().filter(line->lot.equals(line.lot())).toList();
                if (!lines.isEmpty()) matches.add(new Parcel(parcel.parcelId(),parcel.carrier(),parcel.trackingNo(),parcel.dispatchedAt(),parcel.pickedUpAt(),parcel.signedAt(),lines));
            }
            if (!matches.isEmpty() || result.incompleteReason()!=null)
                found.add(new TraceOrder(Long.toString(candidate.getValue()),candidate.getKey(),List.copyOf(matches),result.incompleteReason()));
        }
        return new TracePage(lot,List.copyOf(found),more?candidates.get(candidates.size()-1).getKey():null);
    }
    private Result read(PurchaseOrderStore.OrderView order) {
        return read(order,true);
    }
    private Result read(PurchaseOrderStore.OrderView order, boolean persist) {
        int total=order.lines().stream().mapToInt(PurchaseOrderStore.OrderLine::boxes).sum();
        if (erp.isNative()) return new Result(order.orderNo(),"UNKNOWN",total,null,null,List.of(),"原生货源包裹尚未接入");
        try {
            var sale=erp.read(order.orderNo());
            if (sale==null || !orders.consistent(order,sale)) throw new IllegalStateException("原销售单待核实");
            var handoffs=db.queryForList("SELECT handoff_no,accepted_at FROM cocoflash_mock_handoff WHERE order_no=? AND state='ACCEPTED'",order.orderNo());
            var jobs=db.queryForList("SELECT handoff_no,read_complete FROM cocoflash_mock_shipment_job WHERE order_no=?",order.orderNo());
            if (handoffs.size()!=1 || handoffs.get(0).get("accepted_at")==null || jobs.size()!=1 ||
                    !Objects.equals(handoffs.get(0).get("handoff_no"),jobs.get(0).get("handoff_no")) ||
                    !Boolean.TRUE.equals(asBoolean(jobs.get(0).get("read_complete")))) throw new IllegalStateException("仓作业或完整读取证据待核实");
            String handoff=(String)handoffs.get(0).get("handoff_no");
            Map<String,PurchaseOrderStore.OrderLine> originals=new HashMap<>();
            for (var line:order.lines()) originals.put(line.lineId(),line);
            Map<String,Integer> shipped=new HashMap<>();
            List<Parcel> parcels=new ArrayList<>();
            Set<String> tracking=new HashSet<>();
            var rows=db.queryForList("SELECT parcel_id,handoff_no,carrier,tracking_no,dispatched_at,picked_up_at,signed_at FROM cocoflash_mock_parcel WHERE order_no=? ORDER BY parcel_id",order.orderNo());
            for (var row:rows) {
                if (!Objects.equals(handoff,row.get("handoff_no"))) throw new IllegalStateException("包裹归属待核实");
                String id=(String)row.get("parcel_id");
                var detail=db.query("SELECT line_id,erp_instance,erp_sku_id,boxes,lot FROM cocoflash_mock_parcel_line WHERE parcel_id=? ORDER BY id", (rs,n)->new Line(rs.getString(1),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getString(5)),id);
                LocalDateTime dispatched=time(row.get("dispatched_at")), picked=time(row.get("picked_up_at")), signed=time(row.get("signed_at"));
                if (dispatched==null && picked==null && signed==null) continue;
                if (dispatched==null || detail.isEmpty() || blank((String)row.get("carrier")) || blank((String)row.get("tracking_no")) ||
                        (picked!=null && picked.isBefore(dispatched)) || (signed!=null && (picked==null || signed.isBefore(picked))))
                    throw new IllegalStateException("包裹出库、承运或明细待核实");
                if (!tracking.add((String)row.get("tracking_no"))) throw new IllegalStateException("重复运单待核实");
                for (var line:detail) {
                    var original=originals.get(line.lineId());
                    if (original==null || !Objects.equals(original.erpInstance(),line.erpInstance()) || !Objects.equals(original.erpSkuId(),line.erpSkuId()) || line.boxes()<=0 || blank(line.lot())) throw new IllegalStateException("包裹原行、数量或批号待核实");
                    int count=Math.addExact(shipped.getOrDefault(line.lineId(),0),line.boxes());
                    if (count>original.boxes()) throw new IllegalStateException("实发数量超过原单");
                    shipped.put(line.lineId(),count);
                }
                parcels.add(new Parcel(id,(String)row.get("carrier"),(String)row.get("tracking_no"),epoch(dispatched),epoch(picked),epoch(signed),List.copyOf(detail)));
            }
            int count=shipped.values().stream().mapToInt(Integer::intValue).sum();
            Result result=new Result(order.orderNo(),count==0?"NOT_SHIPPED":count==total?"SHIPPED":"PARTIAL",total,count,total-count,List.copyOf(parcels),null);
            var previous=db.query("SELECT snapshot_json FROM cocoflash_shipment_proven WHERE order_no=?",(rs,n)->rs.getString(1),order.orderNo());
            if (!previous.isEmpty()) {
                Result old=json.readValue(previous.get(0),Result.class);
                for (var prior:old.packages()) {
                    var current=parcels.stream().filter(p->p.parcelId().equals(prior.parcelId())).findFirst().orElseThrow();
                    if (!Objects.equals(prior.carrier(),current.carrier()) || !Objects.equals(prior.trackingNo(),current.trackingNo()) ||
                        !Objects.equals(prior.dispatchedAt(),current.dispatchedAt()) || !prior.lines().equals(current.lines()) ||
                        (prior.pickedUpAt()!=null && !Objects.equals(prior.pickedUpAt(),current.pickedUpAt())) ||
                        (prior.signedAt()!=null && !Objects.equals(prior.signedAt(),current.signedAt()))) throw new IllegalStateException("已确认包裹发生变化");
                }
            }
            if (persist) {
                db.update("INSERT INTO cocoflash_shipment_proven(order_no,snapshot_json) VALUES (?,?) ON DUPLICATE KEY UPDATE snapshot_json=VALUES(snapshot_json)",order.orderNo(),json.writeValueAsString(result));
                db.update("DELETE FROM cocoflash_shipment_proven_lot WHERE order_no=?",order.orderNo());
                var lots=new HashSet<String>();
                for (var parcel:parcels) for (var line:parcel.lines()) lots.add(line.lot());
                for (var lot:lots) db.update("INSERT INTO cocoflash_shipment_proven_lot(lot,order_no) VALUES (?,?)",lot,order.orderNo());
            }
            return result;
        } catch (Exception e) {
            if (e instanceof org.springframework.dao.DataAccessException failure) throw failure;
            var saved=db.query("SELECT snapshot_json FROM cocoflash_shipment_proven WHERE order_no=?",(rs,n)->rs.getString(1),order.orderNo());
            if (!saved.isEmpty()) try {
                Result old=json.readValue(saved.get(0),Result.class);
                return new Result(old.orderNo(),old.state(),old.orderedBoxes(),old.shippedBoxes(),old.outstandingBoxes(),old.packages(),reason(e));
            } catch (Exception ignored) { }
            return new Result(order.orderNo(),"UNKNOWN",total,null,null,List.of(),reason(e));
        }
    }
    private static String reason(Exception e) {
        return e instanceof IllegalStateException && e.getMessage()!=null ? e.getMessage() : "仓库资料不完整，请稍后重试";
    }
    private static Long epoch(LocalDateTime t) { return t==null?null:t.atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(); }
    private static Boolean asBoolean(Object value) { return value instanceof Boolean b?b:value instanceof Number n?n.intValue()!=0:false; }
    private static boolean blank(String s) { return s==null || s.isBlank(); }
    private static LocalDateTime time(Object value) { return value==null?null:value instanceof LocalDateTime t?t:((java.sql.Timestamp)value).toLocalDateTime(); }
}
