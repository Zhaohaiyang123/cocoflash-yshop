package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.ShipmentReadback;
import com.fasterxml.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.io.IOException;
import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Internal, opt-in read-only feed. Identity and employee authorization come from the application. */
public final class JackyunShipmentFeed {
    @FunctionalInterface public interface StaffAuthority { boolean mayRead(long tenant, long staff); }
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId CHINA=ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter FORMAT=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private final DataSource db;
    private final JackyunTradeService.Transport transport;
    private final JackyunShipmentLedgerScope.WmsWitness witness;
    private final StaffAuthority staffAuthority;
    private final Clock clock;
    public JackyunShipmentFeed(DataSource db, JackyunTradeService.Transport transport,
                               JackyunShipmentLedgerScope.WmsWitness witness, StaffAuthority staffAuthority, Clock clock) {
        this.db=Objects.requireNonNull(db); this.transport=Objects.requireNonNull(transport);
        this.witness=Objects.requireNonNull(witness); this.staffAuthority=Objects.requireNonNull(staffAuthority); this.clock=Objects.requireNonNull(clock);
    }
    private void staff(long tenant,long actor) throws IOException {
        if(tenant<=0 || actor<=0 || !staffAuthority.mayRead(tenant,actor)) throw new IOException("SHIPMENT_STAFF_FORBIDDEN");
    }
    private long member(long tenant,String order) throws IOException {
        try(Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?")) {
            p.setLong(1,tenant); p.setString(2,order); try(ResultSet r=p.executeQuery()) { if(!r.next()) throw new IOException("SHIPMENT_ORIGINAL_MISSING"); return r.getLong(1); }
        } catch(SQLException e) { throw new IOException("SHIPMENT_ORIGINAL_READ",e); }
    }
    private JackyunShipmentLedgerScope resolver(long tenant,long member,String order) throws IOException {
        try(Connection c=db.getConnection()) {
            return resolver(c,tenant,member,order);
        } catch(SQLException e) { throw new IOException("SHIPMENT_WINDOW_READ",e); }
    }
    private JackyunShipmentLedgerScope resolver(Connection c,long tenant,long member,String order) throws IOException,SQLException {
        try(PreparedStatement p=c.prepareStatement("SELECT created_at FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=?")) {
            p.setLong(1,tenant); p.setLong(2,member); p.setString(3,order);
            try(ResultSet r=p.executeQuery()) {
                if(!r.next() || r.getTimestamp(1)==null) throw new IOException("SHIPMENT_ORIGINAL_MISSING");
                LocalDateTime start=r.getTimestamp(1).toLocalDateTime().minusDays(1);
                LocalDateTime end=LocalDateTime.ofInstant(clock.instant(),CHINA).plusMinutes(1);
                if(start.isAfter(end) || start.isBefore(end.minusDays(366))) throw new IOException("SHIPMENT_WINDOW_UNSUPPORTED");
                return new JackyunShipmentLedgerScope(FORMAT.format(start),FORMAT.format(end),witness);
            }
        }
    }
    public ShipmentReadback.Result refreshMember(long tenant,long member,String order) throws IOException {
        var resolver=resolver(tenant,member,order); var book=new JackyunShipmentBook(db,resolver);
        var ticket=book.begin(tenant,member,order);
        book.finish(ticket,new JackyunParcelReader(transport::call).read(ticket.scope()));
        return cachedMember(tenant,member,order);
    }
    public ShipmentReadback.Result refreshStaff(long tenant,long actor,String order) throws IOException {
        staff(tenant,actor); return refreshMember(tenant,member(tenant,order),order);
    }
    public ShipmentReadback.Result cachedStaff(long tenant,long actor,String order) throws IOException {
        staff(tenant,actor); return cachedMember(tenant,member(tenant,order),order);
    }
    public ShipmentReadback.Result cachedMember(long tenant,long member,String order) throws IOException {
        try(Connection c=db.getConnection()) {
            c.setAutoCommit(false);
            try {
                var result=cachedMember(c,tenant,member,order);
                c.commit();
                return result;
            } catch(Exception e) { c.rollback(); throw e; }
        } catch(Exception e) { if(e instanceof IOException x) throw x; throw new IOException("SHIPMENT_VIEW_FAILED",e); }
    }
    /** The caller owns the transaction and retains the original and parcel locks. */
    public ShipmentReadback.Result cachedMember(Connection c,long tenant,long member,String order) throws IOException,SQLException {
        try {
            var resolver=resolver(c,tenant,member,order);
            var book=new JackyunShipmentBook(db,resolver);
            var view=book.findLocked(c,tenant,member,order);
            var scope=resolver.resolve(c,tenant,member,order);
            Map<String,String> lineIds=new HashMap<>();
            try(PreparedStatement p=c.prepareStatement("SELECT line_id,line_json FROM cocoflash_purchase_order_line WHERE order_no=? FOR UPDATE")) {
                p.setString(1,order); try(ResultSet r=p.executeQuery()) { while(r.next()) lineIds.put(JSON.readTree(r.getString(2)).path("erpSkuId").asText(),r.getString(1)); }
            }
            int total=scope.boxesBySku().values().stream().mapToInt(JackyunParcelReader.Original::boxes).sum();
            var evidence=view.map(JackyunShipmentBook.View::evidence).orElse(null);
            List<ShipmentReadback.Parcel> packages=new ArrayList<>(); int shipped=0;
            if(evidence!=null) for(var p:evidence.parcels()) {
                List<ShipmentReadback.Line> lines=new ArrayList<>();
                for(var l:p.lines()) { String id=lineIds.get(l.sku()); if(id==null) throw new IOException("SHIPMENT_LINE_MISSING"); int boxes=l.boxes().intValueExact(); shipped=Math.addExact(shipped,boxes); lines.add(new ShipmentReadback.Line(id,"jackyun-test-company-0002",l.sku(),boxes,l.lot())); }
                packages.add(new ShipmentReadback.Parcel(p.packNo(),p.carrier(),p.tracking(),p.dispatchTime(),null,null,List.copyOf(lines)));
            }
            var attempt=view.map(JackyunShipmentBook.View::lastAttempt).orElse(null);
            String reason=reason(attempt,evidence!=null);
            String state=evidence==null?"UNKNOWN":evidence.shipment().name();
            return new ShipmentReadback.Result(order,state,total,evidence==null?null:shipped,evidence==null?null:total-shipped,List.copyOf(packages),reason);
        } catch(IOException | SQLException e) { throw e; }
        catch(Exception e) { throw new IOException("SHIPMENT_VIEW_FAILED",e); }
    }
    private static String reason(JackyunShipmentBook.Attempt attempt,boolean hasEarlierEvidence) {
        if(attempt==null) return "物流尚未核实";
        if(attempt.outcome()==JackyunShipmentBook.AttemptOutcome.RECONCILED) return null;
        boolean oms=attempt.reasons().stream().anyMatch(r->r.code().startsWith("OMS_") && (r.code().endsWith("UNAVAILABLE") || r.code().endsWith("INVALID_RESPONSE") || r.code().endsWith("INVALID_RECORD")));
        boolean lot=attempt.reasons().stream().anyMatch(r->r.code().equals("WMS_LOT_UNAVAILABLE") || r.code().equals("LOT_MISSING"));
        boolean wms=attempt.reasons().stream().anyMatch(r->r.code().startsWith("WMS_") && !r.code().equals("WMS_LOT_UNAVAILABLE") && (r.code().contains("UNAVAILABLE") || r.code().endsWith("INVALID_RESPONSE") || r.code().endsWith("PACK_INVALID") || r.code().endsWith("JOB_MISSING")));
        boolean conflict=attempt.outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION;
        String source=oms && wms?"销售和仓库资料读取不完整":oms?"销售资料读取不完整":wms?"仓库资料读取不完整":"物流资料尚未核实";
        if(conflict) source += "，发现资料不一致";
        if(lot) source += "，部分批号未提供";
        return hasEarlierEvidence ? source+"；已核实包裹仍可查看" : source;
    }
    public Optional<ShipmentReadback.Result> staffTracking(long tenant,long actor,String tracking) throws IOException {
        staff(tenant,actor);
        if(tracking==null || tracking.isBlank() || tracking.length()>128) throw new IllegalArgumentException("tracking");
        try(Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement("SELECT order_no FROM cocoflash_jky_shipment_tracking WHERE tenant_id=? AND tracking=?")) {
            p.setLong(1,tenant); p.setString(2,tracking); try(ResultSet r=p.executeQuery()) { return r.next()?Optional.of(cachedStaff(tenant,actor,r.getString(1))):Optional.empty(); }
        } catch(SQLException e) { throw new IOException("SHIPMENT_TRACKING_READ",e); }
    }
    public ShipmentReadback.TracePage staffTrace(long tenant,long actor,String lot,String cursor,int limit) throws IOException {
        staff(tenant,actor);
        if(lot==null || lot.isBlank() || lot.length()>128 || limit<1 || limit>50 || (cursor!=null && !cursor.matches("[1-9][0-9]{0,18}"))) throw new IllegalArgumentException("trace");
        List<String> orders=new ArrayList<>();
        try(Connection c=db.getConnection(); PreparedStatement p=c.prepareStatement("SELECT b.order_no FROM cocoflash_jky_shipment_book b WHERE b.tenant_id=? AND b.order_no>? AND EXISTS (SELECT 1 FROM JSON_TABLE(b.evidence_json, '$.parcels[*].lines[*]' COLUMNS (lot VARCHAR(1024) PATH '$.lot' NULL ON EMPTY NULL ON ERROR)) l WHERE BINARY l.lot=BINARY ?) ORDER BY b.order_no LIMIT ?")) {
            p.setLong(1,tenant); p.setString(2,cursor==null?"":cursor); p.setString(3,lot); p.setInt(4,limit+1); try(ResultSet r=p.executeQuery()) { while(r.next()) orders.add(r.getString(1)); }
        } catch(SQLException e) { throw new IOException("SHIPMENT_TRACE_READ",e); }
        boolean more=orders.size()>limit; if(more) orders.remove(orders.size()-1);
        List<ShipmentReadback.TraceOrder> found=new ArrayList<>();
        for(String order:orders) { staff(tenant,actor); long owner=member(tenant,order); var result=cachedMember(tenant,owner,order); List<ShipmentReadback.Parcel> matched=new ArrayList<>();
            for(var p:result.packages()) { var lines=p.lines().stream().filter(l->lot.equals(l.lot())).toList(); if(!lines.isEmpty()) matched.add(new ShipmentReadback.Parcel(p.parcelId(),p.carrier(),p.trackingNo(),p.dispatchedAt(),p.pickedUpAt(),p.signedAt(),lines)); }
            if(matched.isEmpty()) throw new IOException("SHIPMENT_TRACE_CHANGED");
            found.add(new ShipmentReadback.TraceOrder(Long.toString(owner),order,List.copyOf(matched),result.incompleteReason()));
        }
        return new ShipmentReadback.TracePage(lot,List.copyOf(found),more?orders.get(orders.size()-1):null);
    }
    /** Per-feed tenant cursor rotates over due originals even when a prior read failed. */
    private final Map<Long,String> dueCursor=new HashMap<>();
    public synchronized List<String> due(long tenant,int limit) throws IOException {
        if(tenant<=0 || limit<1 || limit>50) throw new IllegalArgumentException("due");
        Timestamp before=Timestamp.valueOf(LocalDateTime.ofInstant(clock.instant().minusSeconds(300),CHINA));
        String cursor=dueCursor.getOrDefault(tenant,"");
        List<String> result=new ArrayList<>();
        try(Connection c=db.getConnection()) {
            duePage(c,tenant,before,cursor,false,limit,result);
            if(result.size()<limit && !cursor.isEmpty()) duePage(c,tenant,before,cursor,true,limit-result.size(),result);
            if(!result.isEmpty()) dueCursor.put(tenant,result.get(result.size()-1));
            return List.copyOf(result);
        } catch(SQLException e) { throw new IOException("SHIPMENT_DUE_READ",e); }
    }
    private static void duePage(Connection c,long tenant,Timestamp before,String cursor,boolean wrap,int limit,List<String> result) throws SQLException {
        String comparison=wrap?"<=":">";
        String sql="SELECT o.order_no FROM cocoflash_purchase_order o JOIN cocoflash_jky_sale s ON s.source_no=o.order_no LEFT JOIN cocoflash_jky_shipment_book b ON b.order_no=o.order_no AND b.tenant_id=o.tenant_id AND b.member_id=o.member_id WHERE o.tenant_id=? AND s.phase='WAREHOUSE_CONFIRMED' AND s.wms_observed_at IS NOT NULL AND (b.order_no IS NULL OR b.updated_at<=?) AND o.order_no "+comparison+" ? ORDER BY o.order_no LIMIT ?";
        try(PreparedStatement p=c.prepareStatement(sql)) {
            p.setLong(1,tenant); p.setTimestamp(2,before); p.setString(3,cursor); p.setInt(4,limit);
            try(ResultSet r=p.executeQuery()) { while(r.next()) result.add(r.getString(1)); }
        }
    }
}
