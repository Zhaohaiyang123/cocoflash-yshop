package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/** Durable evidence projection. ScopeResolver is an internal trusted ledger boundary. */
public final class JackyunShipmentBook {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final DataSource db;
    private final ScopeResolver resolver;
    /** Must derive and validate the original, sale, jobs and exact SKU boxes from the native ledger on this transaction. */
    @FunctionalInterface public interface ScopeResolver {
        JackyunParcelReader.Scope resolve(Connection connection, long tenant, long member, String orderNo) throws Exception;
    }
    public record Ticket(long tenant, long member, String orderNo, long run, JackyunParcelReader.Scope scope) {}
    public enum AttemptOutcome { RECONCILED, PARTIAL, UNKNOWN, READ_INCOMPLETE, CONTRADICTION }
    public record Reason(String code, String packNo) {}
    public record Attempt(JackyunParcelNormalizer.Status status, JackyunParcelNormalizer.Shipment shipment, AttemptOutcome outcome, List<Reason> reasons, List<JackyunParcelNormalizer.SourceFinding> sources) {
        public Attempt(JackyunParcelNormalizer.Status status, JackyunParcelNormalizer.Shipment shipment, AttemptOutcome outcome, List<Reason> reasons) { this(status,shipment,outcome,reasons,List.of()); }
        public Attempt(JackyunParcelNormalizer.Status status, JackyunParcelNormalizer.Shipment shipment, AttemptOutcome outcome) { this(status, shipment, outcome, List.of()); }
    }
    private record Merge(JackyunParcelNormalizer.Result evidence, AttemptOutcome issue, List<Reason> reasons) {}
    public record View(long appliedRun, Attempt lastAttempt,
                       JackyunParcelNormalizer.Result evidence) {}
    public JackyunShipmentBook(DataSource db, ScopeResolver resolver) {
        this.db=Objects.requireNonNull(db); this.resolver=Objects.requireNonNull(resolver);
    }
    @FunctionalInterface private interface Work<T> { T run(Connection c) throws Exception; }
    private <T> T tx(Work<T> work) throws IOException {
        try (Connection c=db.getConnection()) { c.setAutoCommit(false);
            try { T result=work.run(c); c.commit(); return result; }
            catch(Exception e) { c.rollback(); throw e; }
        } catch(Exception e) { if(e instanceof IOException x) throw x; throw new IOException("SHIPMENT_BOOK_TRANSACTION",e); }
    }
    private static void bind(PreparedStatement p,Object... values) throws SQLException { for(int i=0;i<values.length;i++) p.setObject(i+1,values[i]); }
    private static int execute(Connection c,String sql,Object... values) throws SQLException {
        try(PreparedStatement p=c.prepareStatement(sql)) { bind(p,values); return p.executeUpdate(); }
    }
    private static void owner(long tenant,long member,String order) {
        if(tenant<=0 || member<=0 || order==null || !order.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("invalid owner or order");
    }
    private static void sameScope(JackyunParcelReader.Scope a,JackyunParcelReader.Scope b) throws IOException {
        if(!a.sourceNo().equals(b.sourceNo()) || !a.saleNo().equals(b.saleNo()) || !a.warehouseId().equals(b.warehouseId())
                || !a.warehouseCode().equals(b.warehouseCode()) || !a.shopId().equals(b.shopId())
                || !a.jobNos().equals(b.jobNos()) || !a.boxesBySku().equals(b.boxesBySku())
                || !Objects.equals(a.tradeId(),b.tradeId()) || !Objects.equals(a.wmsObservedAt(),b.wmsObservedAt())) throw new IOException("SHIPMENT_SCOPE_CHANGED");
    }
    public Ticket begin(long tenant,long member,String order) throws IOException {
        owner(tenant,member,order);
        return tx(c -> {
            JackyunParcelReader.Scope scope=Objects.requireNonNull(resolver.resolve(c,tenant,member,order));
            String encoded=JSON.writeValueAsString(scope);
            execute(c,"INSERT INTO cocoflash_jky_shipment_book(order_no,tenant_id,member_id,scope_json) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE order_no=order_no",order,tenant,member,encoded);
            try(PreparedStatement p=c.prepareStatement("SELECT tenant_id,member_id,scope_json,next_run FROM cocoflash_jky_shipment_book WHERE order_no=? FOR UPDATE")) {
                bind(p,order); try(ResultSet r=p.executeQuery()) {
                    if(!r.next() || r.getLong(1)!=tenant || r.getLong(2)!=member) throw new IOException("SHIPMENT_OWNER_MISMATCH");
                    sameScope(scope,JSON.readValue(r.getString(3),JackyunParcelReader.Scope.class));
                    long run=Math.addExact(r.getLong(4),1);
                    execute(c,"UPDATE cocoflash_jky_shipment_book SET next_run=? WHERE order_no=?",run,order);
                    return new Ticket(tenant,member,order,run,scope);
                }
            }
        });
    }
    /** Apply only a latest-started read; unknown attempts never erase the last verified snapshot. */
    public boolean finish(Ticket ticket,JackyunParcelNormalizer.Result result) throws IOException {
        Objects.requireNonNull(ticket); Objects.requireNonNull(result); owner(ticket.tenant(),ticket.member(),ticket.orderNo());
        int applied = tx(c -> {
            sameScope(ticket.scope(),Objects.requireNonNull(resolver.resolve(c,ticket.tenant(),ticket.member(),ticket.orderNo())));
            try(PreparedStatement stmt=c.prepareStatement("SELECT scope_json,next_run,applied_run,evidence_json FROM cocoflash_jky_shipment_book WHERE order_no=? AND tenant_id=? AND member_id=? FOR UPDATE")) {
                bind(stmt,ticket.orderNo(),ticket.tenant(),ticket.member()); try(ResultSet r=stmt.executeQuery()) {
                    if(!r.next()) throw new IOException("SHIPMENT_BOOK_NOT_FOUND");
                    sameScope(ticket.scope(),JSON.readValue(r.getString(1),JackyunParcelReader.Scope.class));
                    if(ticket.run()!=r.getLong(2) || ticket.run()<=r.getLong(3)) return 0;
                    String prior=r.getString(4);
                    JackyunParcelNormalizer.Result old=prior==null?null:JSON.readValue(prior,JackyunParcelNormalizer.Result.class);
                    Merge merged=merge(old,result,ticket.scope());
                    JackyunParcelNormalizer.Result next=merged.evidence();
                    AttemptOutcome outcome=combine(attemptOutcome(result.kind()),merged.issue());
                    List<Reason> reasons=new ArrayList<>(merged.reasons());
                    if(result.kind()!=null && result.kind()!=JackyunParcelNormalizer.EvidenceKind.COMPLETE) reasons.add(new Reason("READ_"+result.kind().name(),null));
                    for(var p:result.parcels()) if(result.trustedPacks()!=null && result.trustedPacks().contains(p.packNo()) && p.lines().stream().anyMatch(l->l.lot()==null)) reasons.add(new Reason("LOT_MISSING",p.packNo()));
                    for(var p:result.parcels()) {
                        if(result.ownershipPacks()!=null && result.ownershipPacks().contains(p.packNo()) && p.lines().stream().anyMatch(l->result.diagnostics().contains("extra boxes "+l.sku()))) { reasons.add(new Reason("SKU_OVERCOUNT",p.packNo())); outcome=AttemptOutcome.CONTRADICTION; }
                        if(result.diagnostics().contains("duplicate tracking "+p.packNo())) { reasons.add(new Reason("TRACKING_DUPLICATE",p.packNo())); outcome=AttemptOutcome.CONTRADICTION; }
                        if((result.sourceFindings()==null || result.sourceFindings().isEmpty()) && result.diagnostics().contains("OMS chronology invalid "+p.packNo())) { reasons.add(new Reason("OMS_CHRONOLOGY_INVALID",p.packNo())); outcome=AttemptOutcome.CONTRADICTION; }
                    }
                    if(result.sourceFindings()!=null) for(var finding:result.sourceFindings()) {
                        if(finding==null || finding.source()==null || finding.code()==null) throw new IOException("SHIPMENT_SOURCE_FINDING_INVALID");
                        if(finding.code()==JackyunParcelNormalizer.FindingCode.OBSERVED || finding.code()==JackyunParcelNormalizer.FindingCode.PACK_OBSERVED || finding.code()==JackyunParcelNormalizer.FindingCode.PACKAGE_OBSERVED) continue;
                        String code=finding.source().name()+"_"+finding.code().name();
                        if(finding.code()==JackyunParcelNormalizer.FindingCode.CHRONOLOGY_INVALID && finding.source()==JackyunParcelNormalizer.Source.OMS) code="OMS_CHRONOLOGY_INVALID";
                        if(finding.code()==JackyunParcelNormalizer.FindingCode.JOB_SCOPE_INVALID) code="WMS_JOB_SCOPE_INVALID";
                        reasons.add(new Reason(code,finding.reference()));
                        switch(finding.code()) {
                            case JOB_SCOPE_INVALID, CHRONOLOGY_INVALID, SCOPE_INVALID, PACKAGE_DUPLICATE, PACKAGE_SCOPE_INVALID, TRACKING_DUPLICATE, QUANTITY_MISMATCH, JOB_LINE_IDENTITY, JOB_LINE_INVALID, JOB_ORDER_OVERCOUNT, SKU_OVERCOUNT, PACKAGE_LINE_IDENTITY, PACKAGE_LINE_DUPLICATE, PACKED_EXCEEDS_ORDER, JOB_ACTUAL_MISMATCH, QUANTITY_OVERCOUNT -> outcome=AttemptOutcome.CONTRADICTION;
                            default -> { }
                        }
                    }
                    if(result.sourceFindings()==null || result.sourceFindings().isEmpty()) for(String diagnostic:result.diagnostics()) if(diagnostic.startsWith("OMS chronology invalid ")) {
                        reasons.add(new Reason("OMS_CHRONOLOGY_INVALID",diagnostic.substring("OMS chronology invalid ".length())));
                        outcome=AttemptOutcome.CONTRADICTION;
                    }
                    if(result.sourceFindings()==null || result.sourceFindings().isEmpty()) for(String[] independent:List.of(new String[]{"WMS job scope invalid","WMS_JOB_SCOPE_INVALID"},new String[]{"job line identity mismatch","JOB_LINE_IDENTITY"},new String[]{"invalid or duplicate job line","JOB_LINE_INVALID"},new String[]{"job orders exceed original","JOB_ORDER_OVERCOUNT"})) if(result.diagnostics().contains(independent[0])) { reasons.add(new Reason(independent[1],null)); outcome=AttemptOutcome.CONTRADICTION; }
                    execute(c,"INSERT INTO cocoflash_jky_shipment_tracking_guard(tenant_id) VALUES(?) ON DUPLICATE KEY UPDATE tenant_id=tenant_id",ticket.tenant());
                    Savepoint beforeLinks=c.setSavepoint();
                    boolean linkConflict=false;
                    List<JackyunParcelNormalizer.Parcel> incoming=result.parcels().stream().filter(p->((result.ownershipPacks()!=null && result.ownershipPacks().contains(p.packNo())) || (result.trustedPacks()!=null && result.trustedPacks().contains(p.packNo())) || result.diagnostics().contains("duplicate tracking "+p.packNo())) && p.dispatch()==JackyunParcelNormalizer.Dispatch.DISPATCHED && p.tracking()!=null && !p.tracking().isBlank()).sorted(Comparator.comparing(JackyunParcelNormalizer.Parcel::tracking).thenComparing(JackyunParcelNormalizer.Parcel::packNo)).toList();
                    for(var parcel:incoming) {
                        if(parcel.tracking().length()>128 || parcel.packNo().length()>128) throw new IOException("INVALID_TRACKING");
                        boolean duplicated=result.diagnostics().contains("duplicate tracking "+parcel.packNo());
                        if(!duplicated) execute(c,"INSERT INTO cocoflash_jky_shipment_tracking(tenant_id,tracking,order_no,pack_no) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE tracking=tracking",ticket.tenant(),parcel.tracking(),ticket.orderNo(),parcel.packNo());
                        try(PreparedStatement q=c.prepareStatement("SELECT order_no,pack_no FROM cocoflash_jky_shipment_tracking WHERE tenant_id=? AND tracking=? FOR UPDATE")) {
                            bind(q,ticket.tenant(),parcel.tracking()); try(ResultSet x=q.executeQuery()) {
                                boolean found=x.next();
                                if((!found && !duplicated) || (found && (!ticket.orderNo().equals(x.getString(1)) || !parcel.packNo().equals(x.getString(2))))) { linkConflict=true; reasons.add(new Reason("TRACKING_COLLISION",parcel.packNo())); }
                            }
                        }
                    }
                    c.rollback(beforeLinks);
                    beforeLinks=c.setSavepoint();
                    if(linkConflict) { next=old; outcome=AttemptOutcome.CONTRADICTION; }
                    if(!linkConflict && next!=old && next!=null) {
                        for(var parcel:next.parcels()) if(parcel.dispatch()==JackyunParcelNormalizer.Dispatch.DISPATCHED) {
                            if(parcel.tracking()==null || parcel.tracking().length()>128 || parcel.packNo().length()>128) throw new IOException("INVALID_TRACKING");
                            execute(c,"INSERT INTO cocoflash_jky_shipment_tracking(tenant_id,tracking,order_no,pack_no) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE tracking=tracking",ticket.tenant(),parcel.tracking(),ticket.orderNo(),parcel.packNo());
                            boolean collision;
                            try(PreparedStatement q=c.prepareStatement("SELECT order_no,pack_no FROM cocoflash_jky_shipment_tracking WHERE tenant_id=? AND tracking=? FOR UPDATE")) {
                                bind(q,ticket.tenant(),parcel.tracking()); try(ResultSet x=q.executeQuery()) { collision=!x.next() || !ticket.orderNo().equals(x.getString(1)) || !parcel.packNo().equals(x.getString(2)); }
                            }
                            if(collision) { linkConflict=true; reasons.add(new Reason("TRACKING_COLLISION",parcel.packNo())); }
                        }
                        if(linkConflict) {
                            c.rollback(beforeLinks);
                            next=old;
                            outcome=AttemptOutcome.CONTRADICTION;
                        }
                    }
                    reasons=new ArrayList<>(new LinkedHashSet<>(reasons));
                    reasons.sort(Comparator.comparing(Reason::code).thenComparing(Reason::packNo,Comparator.nullsFirst(Comparator.naturalOrder())));
                    execute(c,"UPDATE cocoflash_jky_shipment_book SET applied_run=?,attempt_json=?,evidence_json=? WHERE order_no=?",ticket.run(),JSON.writeValueAsString(new Attempt(result.status(),result.shipment(),outcome,List.copyOf(reasons),result.sourceFindings()==null?List.of():List.copyOf(result.sourceFindings()))),next==null?null:JSON.writeValueAsString(next),ticket.orderNo());
                    return linkConflict ? 2 : 1;
                }
            }
        });
        if(applied==2) throw new IOException("TRACKING_CONFLICT");
        return applied==1;
    }
    private static AttemptOutcome combine(AttemptOutcome read, AttemptOutcome merge) {
        if(merge==AttemptOutcome.CONTRADICTION || read==AttemptOutcome.CONTRADICTION) return AttemptOutcome.CONTRADICTION;
        if(read==AttemptOutcome.READ_INCOMPLETE || read==AttemptOutcome.UNKNOWN) return read;
        if(merge==AttemptOutcome.PARTIAL) return merge;
        return read;
    }
    private static AttemptOutcome attemptOutcome(JackyunParcelNormalizer.EvidenceKind kind) {
        if(kind==null) return AttemptOutcome.UNKNOWN;
        return switch(kind) {
            case COMPLETE -> AttemptOutcome.RECONCILED;
            case PARTIAL -> AttemptOutcome.PARTIAL;
            case UNKNOWN -> AttemptOutcome.UNKNOWN;
            case READ_INCOMPLETE -> AttemptOutcome.READ_INCOMPLETE;
            case CONTRADICTION -> AttemptOutcome.CONTRADICTION;
        };
    }
    private static Merge merge(JackyunParcelNormalizer.Result old,JackyunParcelNormalizer.Result fresh,JackyunParcelReader.Scope scope) {
        List<Reason> reasons=new ArrayList<>();
        Map<String,JackyunParcelNormalizer.Parcel> prior=new TreeMap<>(), candidates=new TreeMap<>();
        if(old!=null) old.parcels().forEach(p -> prior.put(p.packNo(),p));
        Set<String> duplicate=new HashSet<>();
        if(fresh.parcels()!=null && fresh.trustedPacks()!=null) for(var p:fresh.parcels()) {
            if(!fresh.trustedPacks().contains(p.packNo()) || p.dispatch()!=JackyunParcelNormalizer.Dispatch.DISPATCHED || p.lines().isEmpty()) continue;
            if(candidates.putIfAbsent(p.packNo(),p)!=null) duplicate.add(p.packNo());
        }
        duplicate.forEach(k -> { reasons.add(new Reason("DUPLICATE_PARCEL",k)); candidates.remove(k); });
        Set<String> present=new HashSet<>(); if(fresh.parcels()!=null) fresh.parcels().forEach(p->present.add(p.packNo()));
        for(var e:prior.entrySet()) if(!present.contains(e.getKey())) reasons.add(new Reason("PARCEL_MISSING",e.getKey()));
        Map<String,JackyunParcelNormalizer.Parcel> accepted=new TreeMap<>(prior);
        for(var e:candidates.entrySet()) {
            var p=e.getValue(); var previous=prior.get(e.getKey());
            if(previous!=null && !previous.equals(p)) {
                if(enriches(previous,p)) accepted.put(e.getKey(),p);
                else if(lessComplete(previous,p) && !changedKnownLots(previous,p)) { reasons.add(new Reason("LOT_MISSING",e.getKey())); accepted.put(e.getKey(),mergeConsistentRows(previous,p)); }
                else {
                    if(hasMissingLots(previous,p)) reasons.add(new Reason("LOT_MISSING",e.getKey()));
                    reasons.add(new Reason("PARCEL_CONTRADICTION",e.getKey()));
                    accepted.put(e.getKey(),mergeConsistentRows(previous,p));
                }
            } else accepted.put(e.getKey(),p);
        }
        Map<String,List<String>> tracks=new HashMap<>(); Map<String,java.math.BigDecimal> totals=new HashMap<>();
        Set<String> invalid=new HashSet<>();
        for(var e:accepted.entrySet()) {
            var p=e.getValue();
            if(p.tracking()==null || p.tracking().isBlank()) { reasons.add(new Reason("TRACKING_MISSING",e.getKey())); invalid.add(e.getKey()); }
            else tracks.computeIfAbsent(p.tracking(),x->new ArrayList<>()).add(e.getKey());
            for(var line:p.lines()) {
                var original=scope.boxesBySku().get(line.sku());
                if(original==null || !original.unit().equals(line.unit()) || line.boxes()==null || line.boxes().signum()<=0) {
                    reasons.add(new Reason("SKU_OR_BOX_INVALID",e.getKey())); invalid.add(e.getKey());
                } else totals.merge(line.sku(),line.boxes(),java.math.BigDecimal::add);
            }
        }
        tracks.values().stream().filter(v->v.size()>1).forEach(v->v.forEach(k->{ reasons.add(new Reason("TRACKING_DUPLICATE",k)); invalid.add(k); }));
        Set<String> over=new HashSet<>(); totals.forEach((sku,n)->{ if(n.compareTo(java.math.BigDecimal.valueOf(scope.boxesBySku().get(sku).boxes()))>0) over.add(sku); });
        for(var e:accepted.entrySet()) if(e.getValue().lines().stream().anyMatch(l->over.contains(l.sku()))) { reasons.add(new Reason("SKU_OVERCOUNT",e.getKey())); invalid.add(e.getKey()); }
        for(String k:invalid) { if(prior.containsKey(k)) accepted.put(k,prior.get(k)); else accepted.remove(k); }
        boolean contradiction=reasons.stream().anyMatch(r-> !r.code().equals("PARCEL_MISSING") && !r.code().equals("LOT_MISSING"));
        AttemptOutcome issue=contradiction?AttemptOutcome.CONTRADICTION:reasons.isEmpty()?null:AttemptOutcome.PARTIAL;
        if(accepted.isEmpty()) return new Merge(old,issue,reasons);
        Map<String,java.math.BigDecimal> retainedTotals=new HashMap<>();
        accepted.values().forEach(p->p.lines().forEach(l->retainedTotals.merge(l.sku(),l.boxes(),java.math.BigDecimal::add)));
        boolean exact=retainedTotals.size()==scope.boxesBySku().size() && scope.boxesBySku().entrySet().stream().allMatch(e->retainedTotals.getOrDefault(e.getKey(),java.math.BigDecimal.ZERO).compareTo(java.math.BigDecimal.valueOf(e.getValue().boxes()))==0);
        if(!exact && fresh.shipment()==JackyunParcelNormalizer.Shipment.SHIPPED) { reasons.add(new Reason("ORIGINAL_BOXES_UNACCOUNTED",null)); if(issue==null) issue=AttemptOutcome.PARTIAL; }
        boolean freshFull=fresh.shipment()==JackyunParcelNormalizer.Shipment.SHIPPED && issue==null && exact && fresh.kind()!=JackyunParcelNormalizer.EvidenceKind.CONTRADICTION && fresh.kind()!=JackyunParcelNormalizer.EvidenceKind.READ_INCOMPLETE;
        boolean wasFull=old!=null && old.shipment()==JackyunParcelNormalizer.Shipment.SHIPPED;
        boolean complete=freshFull || wasFull;
        JackyunParcelNormalizer.Status evidenceStatus=freshFull ? fresh.status() : wasFull ? old.status() : JackyunParcelNormalizer.Status.PARTIAL;
        return new Merge(new JackyunParcelNormalizer.Result(evidenceStatus,complete?JackyunParcelNormalizer.Shipment.SHIPPED:JackyunParcelNormalizer.Shipment.PARTIAL,List.of(),List.copyOf(accepted.values()),Set.copyOf(accepted.keySet())),issue,reasons);
    }
    private static JackyunParcelNormalizer.Parcel mergeConsistentRows(JackyunParcelNormalizer.Parcel old,JackyunParcelNormalizer.Parcel fresh) {
        if(!Objects.equals(old.packNo(),fresh.packNo()) || !Objects.equals(old.carrier(),fresh.carrier()) || !Objects.equals(old.tracking(),fresh.tracking()) || old.dispatch()!=fresh.dispatch() || !Objects.equals(old.dispatchTime(),fresh.dispatchTime()) || !Objects.equals(old.observedTrackingIds(),fresh.observedTrackingIds()) || old.pickup()!=fresh.pickup() || old.signature()!=fresh.signature()) return old;
        Map<SkuUnit,List<JackyunParcelNormalizer.Line>> before=new HashMap<>(),after=new HashMap<>();
        for(var l:old.lines()) before.computeIfAbsent(new SkuUnit(l.sku(),l.unit()),x->new ArrayList<>()).add(l);
        for(var l:fresh.lines()) after.computeIfAbsent(new SkuUnit(l.sku(),l.unit()),x->new ArrayList<>()).add(l);
        if(!before.keySet().equals(after.keySet())) return old;
        List<JackyunParcelNormalizer.Line> merged=new ArrayList<>();
        for(var key:before.keySet().stream().sorted(Comparator.comparing(SkuUnit::sku).thenComparing(SkuUnit::unit)).toList()) {
            var a=before.get(key); var b=after.get(key);
            if(a.stream().map(JackyunParcelNormalizer.Line::boxes).reduce(java.math.BigDecimal.ZERO,java.math.BigDecimal::add).compareTo(b.stream().map(JackyunParcelNormalizer.Line::boxes).reduce(java.math.BigDecimal.ZERO,java.math.BigDecimal::add))!=0 || b.stream().map(l->Objects.toString(l.lot(),"\u0000")).distinct().count()!=b.size()) return old;
            var pa=new JackyunParcelNormalizer.Parcel(old.packNo(),old.carrier(),old.tracking(),old.dispatch(),old.dispatchTime(),old.observedTrackingIds(),old.pickup(),old.signature(),a);
            var pb=new JackyunParcelNormalizer.Parcel(fresh.packNo(),fresh.carrier(),fresh.tracking(),fresh.dispatch(),fresh.dispatchTime(),fresh.observedTrackingIds(),fresh.pickup(),fresh.signature(),b);
            if(enriches(pa,pb)) merged.addAll(b);
            else if(lessComplete(pa,pb) && !changedKnownLots(pa,pb)) merged.addAll(a);
            else merged.addAll(a);
        }
        return new JackyunParcelNormalizer.Parcel(old.packNo(),old.carrier(),old.tracking(),old.dispatch(),old.dispatchTime(),old.observedTrackingIds(),old.pickup(),old.signature(),List.copyOf(merged));
    }
    private static JackyunParcelNormalizer.Parcel combineLots(JackyunParcelNormalizer.Parcel old,JackyunParcelNormalizer.Parcel fresh) {
        Map<SkuUnit,java.math.BigDecimal> total=new HashMap<>(); Map<LotKey,java.math.BigDecimal> known=new HashMap<>();
        for(var l:old.lines()) { var k=new SkuUnit(l.sku(),l.unit()); total.merge(k,l.boxes(),java.math.BigDecimal::add); if(l.lot()!=null) known.merge(new LotKey(l.sku(),l.unit(),l.lot()),l.boxes(),java.math.BigDecimal::add); }
        Map<LotKey,java.math.BigDecimal> newer=new HashMap<>();
        for(var l:fresh.lines()) if(l.lot()!=null) newer.merge(new LotKey(l.sku(),l.unit(),l.lot()),l.boxes(),java.math.BigDecimal::add);
        newer.forEach((k,v)->known.merge(k,v,java.math.BigDecimal::max));
        List<JackyunParcelNormalizer.Line> lines=new ArrayList<>();
        known.entrySet().stream().sorted(Comparator.comparing((Map.Entry<LotKey,java.math.BigDecimal> e)->e.getKey().sku()).thenComparing(e->e.getKey().unit()).thenComparing(e->e.getKey().lot())).forEach(e->{ var k=e.getKey(); lines.add(new JackyunParcelNormalizer.Line(k.sku(),k.unit(),e.getValue(),k.lot())); total.merge(new SkuUnit(k.sku(),k.unit()),e.getValue().negate(),java.math.BigDecimal::add); });
        total.entrySet().stream().sorted(Comparator.comparing((Map.Entry<SkuUnit,java.math.BigDecimal> e)->e.getKey().sku()).thenComparing(e->e.getKey().unit())).filter(e->e.getValue().signum()>0).forEach(e->lines.add(new JackyunParcelNormalizer.Line(e.getKey().sku(),e.getKey().unit(),e.getValue(),null)));
        return new JackyunParcelNormalizer.Parcel(old.packNo(),old.carrier(),old.tracking(),old.dispatch(),old.dispatchTime(),old.observedTrackingIds(),old.pickup(),old.signature(),List.copyOf(lines));
    }
    private static boolean hasMissingLots(JackyunParcelNormalizer.Parcel old,JackyunParcelNormalizer.Parcel fresh) {
        Map<LotKey,java.math.BigDecimal> before=new HashMap<>(),after=new HashMap<>(); Set<SkuUnit> unknown=new HashSet<>();
        for(var l:old.lines()) if(l.lot()!=null) before.merge(new LotKey(l.sku(),l.unit(),l.lot()),l.boxes(),java.math.BigDecimal::add);
        for(var l:fresh.lines()) if(l.lot()==null) unknown.add(new SkuUnit(l.sku(),l.unit())); else after.merge(new LotKey(l.sku(),l.unit(),l.lot()),l.boxes(),java.math.BigDecimal::add);
        return before.entrySet().stream().anyMatch(e->unknown.contains(new SkuUnit(e.getKey().sku(),e.getKey().unit())) && e.getValue().compareTo(after.getOrDefault(e.getKey(),java.math.BigDecimal.ZERO))>0);
    }
    private static boolean changedKnownLots(JackyunParcelNormalizer.Parcel old,JackyunParcelNormalizer.Parcel fresh) {
        Map<LotKey,java.math.BigDecimal> before=new HashMap<>(), after=new HashMap<>(); Map<SkuUnit,java.math.BigDecimal> unknown=new HashMap<>();
        for(var l:old.lines()) if(l.lot()==null) unknown.merge(new SkuUnit(l.sku(),l.unit()),l.boxes(),java.math.BigDecimal::add); else before.merge(new LotKey(l.sku(),l.unit(),l.lot()),l.boxes(),java.math.BigDecimal::add);
        for(var l:fresh.lines()) if(l.lot()!=null) after.merge(new LotKey(l.sku(),l.unit(),l.lot()),l.boxes(),java.math.BigDecimal::add);
        Map<SkuUnit,java.math.BigDecimal> extra=new HashMap<>();
        after.forEach((k,v)->{ var delta=v.subtract(before.getOrDefault(k,java.math.BigDecimal.ZERO)); if(delta.signum()>0) extra.merge(new SkuUnit(k.sku(),k.unit()),delta,java.math.BigDecimal::add); });
        return extra.entrySet().stream().anyMatch(e->e.getValue().compareTo(unknown.getOrDefault(e.getKey(),java.math.BigDecimal.ZERO))>0);
    }

    private record SkuUnit(String sku,String unit) {}
    private record LotKey(String sku,String unit,String lot) {}
    private static boolean enriches(JackyunParcelNormalizer.Parcel old,JackyunParcelNormalizer.Parcel fresh) {
        if(!Objects.equals(old.packNo(),fresh.packNo()) || !Objects.equals(old.carrier(),fresh.carrier())
                || !Objects.equals(old.tracking(),fresh.tracking()) || old.dispatch()!=fresh.dispatch()
                || !Objects.equals(old.dispatchTime(),fresh.dispatchTime())
                || !Objects.equals(old.observedTrackingIds(),fresh.observedTrackingIds())
                || old.pickup()!=fresh.pickup() || old.signature()!=fresh.signature()) return false;
        Map<SkuUnit,java.math.BigDecimal> before=new HashMap<>(),after=new HashMap<>();
        Map<LotKey,java.math.BigDecimal> knownBefore=new HashMap<>(),knownAfter=new HashMap<>();
        for(var line:old.lines()) {
            before.merge(new SkuUnit(line.sku(),line.unit()),line.boxes(),java.math.BigDecimal::add);
            if(line.lot()!=null) knownBefore.merge(new LotKey(line.sku(),line.unit(),line.lot()),line.boxes(),java.math.BigDecimal::add);
        }
        for(var line:fresh.lines()) {
            after.merge(new SkuUnit(line.sku(),line.unit()),line.boxes(),java.math.BigDecimal::add);
            if(line.lot()!=null) knownAfter.merge(new LotKey(line.sku(),line.unit(),line.lot()),line.boxes(),java.math.BigDecimal::add);
        }
        if(!before.keySet().equals(after.keySet()) || before.entrySet().stream().anyMatch(e -> e.getValue().compareTo(after.get(e.getKey()))!=0)) return false;
        return knownBefore.entrySet().stream().allMatch(e -> knownAfter.containsKey(e.getKey()) && knownAfter.get(e.getKey()).compareTo(e.getValue())>=0);
    }
    private static boolean lessComplete(JackyunParcelNormalizer.Parcel old,JackyunParcelNormalizer.Parcel fresh) {
        if(!Objects.equals(old.packNo(),fresh.packNo()) || !Objects.equals(old.carrier(),fresh.carrier())
                || !Objects.equals(old.tracking(),fresh.tracking()) || old.dispatch()!=fresh.dispatch()
                || !Objects.equals(old.dispatchTime(),fresh.dispatchTime()) || !Objects.equals(old.observedTrackingIds(),fresh.observedTrackingIds())
                || old.pickup()!=fresh.pickup() || old.signature()!=fresh.signature()) return false;
        Map<SkuUnit,java.math.BigDecimal> before=new HashMap<>(),after=new HashMap<>(),unknown=new HashMap<>(),deficit=new HashMap<>();
        Map<LotKey,java.math.BigDecimal> oldLots=new HashMap<>(),newLots=new HashMap<>();
        for(var line:old.lines()) {
            var key=new SkuUnit(line.sku(),line.unit()); before.merge(key,line.boxes(),java.math.BigDecimal::add);
            if(line.lot()!=null) oldLots.merge(new LotKey(line.sku(),line.unit(),line.lot()),line.boxes(),java.math.BigDecimal::add);
        }
        for(var line:fresh.lines()) {
            var key=new SkuUnit(line.sku(),line.unit()); after.merge(key,line.boxes(),java.math.BigDecimal::add);
            if(line.lot()==null) unknown.merge(key,line.boxes(),java.math.BigDecimal::add);
            else newLots.merge(new LotKey(line.sku(),line.unit(),line.lot()),line.boxes(),java.math.BigDecimal::add);
        }
        if(!before.keySet().equals(after.keySet()) || before.entrySet().stream().anyMatch(e -> e.getValue().compareTo(after.get(e.getKey()))!=0)) return false;
        for(var e:oldLots.entrySet()) {
            var missing=e.getValue().subtract(newLots.getOrDefault(e.getKey(),java.math.BigDecimal.ZERO));
            if(missing.signum()>0) deficit.merge(new SkuUnit(e.getKey().sku(),e.getKey().unit()),missing,java.math.BigDecimal::add);
        }
        return !deficit.isEmpty() && deficit.entrySet().stream().allMatch(e -> e.getValue().compareTo(unknown.getOrDefault(e.getKey(),java.math.BigDecimal.ZERO))<=0);
    }
    public Optional<View> find(long tenant,long member,String order) throws IOException {
        owner(tenant,member,order);
        return tx(c -> findLocked(c,tenant,member,order));
    }
    /** Caller must hold an open transaction until finished using the returned evidence. */
    public Optional<View> findLocked(Connection c,long tenant,long member,String order) throws Exception {
        owner(tenant,member,order);
        if(c.getAutoCommit()) throw new IOException("SHIPMENT_TRANSACTION_REQUIRED");
        JackyunParcelReader.Scope current=Objects.requireNonNull(resolver.resolve(c,tenant,member,order));
        try(PreparedStatement p=c.prepareStatement("SELECT applied_run,attempt_json,evidence_json,scope_json FROM cocoflash_jky_shipment_book WHERE tenant_id=? AND member_id=? AND order_no=? FOR UPDATE")) {
            bind(p,tenant,member,order); try(ResultSet r=p.executeQuery()) { if(!r.next()) return Optional.empty();
                sameScope(current,JSON.readValue(r.getString(4),JackyunParcelReader.Scope.class));
                String a=r.getString(2),e=r.getString(3); return Optional.of(new View(r.getLong(1),a==null?null:JSON.readValue(a,Attempt.class),e==null?null:JSON.readValue(e,JackyunParcelNormalizer.Result.class))); }
        }
    }
    public Optional<View> findByTracking(long tenant,long member,String tracking) throws IOException {
        if(tenant<=0 || member<=0 || tracking==null || tracking.isBlank() || tracking.length()>128) throw new IllegalArgumentException("invalid tracking scope");
        String order=tx(c -> { try(PreparedStatement p=c.prepareStatement("SELECT b.order_no FROM cocoflash_jky_shipment_tracking t JOIN cocoflash_jky_shipment_book b ON b.order_no=t.order_no AND b.tenant_id=t.tenant_id WHERE t.tenant_id=? AND b.member_id=? AND t.tracking=?")) {
            bind(p,tenant,member,tracking); try(ResultSet r=p.executeQuery()) { return r.next()?r.getString(1):null; }
        }});
        return order==null?Optional.empty():find(tenant,member,order);
    }
}
