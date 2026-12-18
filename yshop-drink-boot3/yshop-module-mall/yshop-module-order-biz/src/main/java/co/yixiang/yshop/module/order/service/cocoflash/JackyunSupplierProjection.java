package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient;
import javax.sql.DataSource;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

/** Read-only facts from the accepted original-sale ledger; does not contact the supplier. */
public final class JackyunSupplierProjection {
    public record Line(String lineId, String erpInstance, String erpSkuId, int boxes, Integer unitFen, Long lineFen, long localSkuId) {}
    public record Facts(String saleId, String saleState, String releaseState, String warehouseJob) {}
    private final JackyunOrderLedger ledger;
    private final DataSource source;
    public JackyunSupplierProjection(DataSource source) { this.source=source; ledger = new JackyunOrderLedger(source); }
    public Facts read(String orderNo, List<Line> lines, Long totalFen) throws IOException {
        var snapshot = ledger.find(orderNo);
        if (!matches(snapshot,lines,totalFen)) return new Facts(null,null,null,null);
        Facts facts=project(snapshot);
        if (java.util.Set.of("HELD","HELD_OR_PARTIAL","REVIEWED","SUBMITTED").contains(snapshot.phase())) {
            try (var c=source.getConnection()) {
                c.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ); c.setReadOnly(true); c.setAutoCommit(false);
                var proof=co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunActiveEvidence.capture(c,snapshot.order(),snapshot.phase(),"worker",false);
                if(proof==null || !Objects.equals(proof.baseline(),snapshot.baseline()) || !Objects.equals(proof.observation(),snapshot.observation()) || !Objects.equals(proof.tradeNo(),snapshot.tradeNo()) || !Objects.equals(proof.tradeId(),snapshot.tradeId())) return new Facts(null,null,null,null);
            } catch(java.sql.SQLException e) { throw new IOException("ACTIVE_EVIDENCE_READ_FAILED",e); }
        }
        if ("RELEASED".equals(facts.saleState()) || "WAREHOUSE_CONFIRMED".equals(facts.saleState())) {
            try (var c=source.getConnection()) {
                c.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
                c.setReadOnly(true); c.setAutoCommit(false);
                boolean warehouse="WAREHOUSE_CONFIRMED".equals(facts.saleState());
                if (!JackyunDurableEvidence.terminal(c,snapshot.order(),warehouse)) return new Facts(null,null,null,null);
                if (!warehouse) {
                    try(var q=c.prepareStatement("SELECT tenant_id,member_id FROM cocoflash_purchase_order WHERE order_no=?")) {
                        q.setString(1,orderNo); try(var r=q.executeQuery()) {
                            if (!r.next()) return new Facts(null,null,null,null);
                            var authorizer=new JackyunPurchaseAuthorizer(r.getLong(1),r.getLong(2),"worker",new com.fasterxml.jackson.databind.ObjectMapper());
                            if (!authorizer.authorizeRead(c,JackyunOrderLedger.Purpose.PROJECT_RELEASE,snapshot.order(),"worker") || r.next()) return new Facts(null,null,null,null);
                        }
                    }
                }
            }
            catch (java.sql.SQLException e) { throw new IOException("SALE_EVIDENCE_READ_FAILED",e); }
        }
        if (facts.saleState()==null) return facts;
        if ("WAREHOUSE_CONFIRMED".equals(facts.saleState())) {
            var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
            var payment=new OriginalPaymentFacts(jdbc).read(orderNo,totalFen);
            var periods=jdbc.query("SELECT p.payment_deadline,s.held_observed_at,p.cancel_requested,(SELECT observed_at FROM cocoflash_payment_receipt WHERE order_no=p.order_no),(SELECT claimed_at FROM cocoflash_jky_sale_command WHERE source_no=p.order_no AND action='AUDIT') FROM cocoflash_purchase_order p JOIN cocoflash_jky_sale s ON s.source_no=p.order_no WHERE p.order_no=?",(r,n)->new Object[]{r.getTimestamp(1),r.getTimestamp(2),r.getBoolean(3),r.getTimestamp(4),r.getTimestamp(5)},orderNo);
            if (!payment.paid() || periods.size()!=1 || periods.get(0)[0]==null || periods.get(0)[1]==null || Boolean.TRUE.equals(periods.get(0)[2])) return new Facts(null,null,null,null);
            var deadline=((java.sql.Timestamp)periods.get(0)[0]).toLocalDateTime(); var held=((java.sql.Timestamp)periods.get(0)[1]).toLocalDateTime();
            if (periods.get(0)[3]==null || periods.get(0)[4]==null || ((java.sql.Timestamp)periods.get(0)[4]).before((java.sql.Timestamp)periods.get(0)[3]) || !deadline.equals(held.plusMinutes(15)) || payment.trade().created().isBefore(held) || payment.trade().paid().isBefore(held) || !payment.trade().paid().isBefore(deadline)) return new Facts(null,null,null,null);
        }
        try (var c=source.getConnection(); var p=c.prepareStatement("SELECT held_observed_at,wms_observed_at FROM cocoflash_jky_sale WHERE source_no=?")) {
            p.setString(1,orderNo);
            try (var r=p.executeQuery()) {
                if (!r.next()) return new Facts(null,null,null,null);
                var held=r.getTimestamp(1); var wms=r.getTimestamp(2); var now=java.time.LocalDateTime.now();
                if (java.util.Set.of("HELD","REVIEWED","SUBMITTED","WAREHOUSE_CONFIRMED").contains(facts.saleState()) && (held==null || held.toLocalDateTime().isAfter(now))) return new Facts(null,null,null,null);
                if (facts.warehouseJob()!=null && (wms==null || held==null || wms.toLocalDateTime().isBefore(held.toLocalDateTime()) || wms.toLocalDateTime().isAfter(now))) return new Facts(facts.saleId(),null,null,null);
                return facts;
            }
        } catch (java.sql.SQLException e) { throw new IOException("SALE_TIMES_READ_FAILED",e); }
    }
    private static boolean matches(JackyunOrderLedger.Snapshot snapshot, List<Line> lines, Long totalFen) {
        var original = snapshot.order();
        if (snapshot.isolationMarker()==null || !snapshot.isolationMarker().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}") || !("CFTEST-"+original.source()).equals(original.buyerAccount()) || !"内部测试".equals(original.buyerName()) || !"内部样品勿承运".equals(original.receiverName()) || !"00000000000".equals(original.mobile()) || !"内部测试地址，禁止配送".equals(original.address()) || original.logisticType()!=6) return false;
        if (totalFen == null || totalFen <= 0 || original.totalFen() != totalFen || lines == null || lines.isEmpty() || lines.size() != original.lines().size()) return false;
        var distinctLines = new java.util.HashSet<String>();
        var distinctSkus = new java.util.HashSet<String>();
        for (var line : lines) {
            if (!"jackyun-test-company-0002".equals(line.erpInstance()) || line.lineId()==null || !distinctLines.add(line.lineId()) || !distinctSkus.add(line.erpSkuId())) return false;
            if (line.boxes() <= 0 || line.unitFen() == null || line.unitFen() <= 0 || line.lineFen() == null || line.lineFen() != (long) line.boxes()*line.unitFen()) return false;
            long matches=original.lines().stream().filter(l -> Objects.equals(line.lineId(),l.sourceLine()) && Objects.equals(line.erpSkuId(),l.skuId()) && line.boxes()==l.quantity() && line.unitFen().longValue()==l.unitFen()).count();
            if (matches != 1) return false;
        }
        return true;
    }
    /** ABANDONED is durable only after an absent-original preflight and before any command. */
    public boolean abandoned(String orderNo, List<Line> lines, Long totalFen) throws IOException {
        var snapshot=ledger.find(orderNo);
        if (!"ABANDONED".equals(snapshot.phase()) || snapshot.observation()!=null || snapshot.tradeNo()!=null || snapshot.tradeId()!=null || snapshot.wmsJobNo()!=null || !matches(snapshot,lines,totalFen)) return false;
        try (var c=source.getConnection()) { return JackyunDurableEvidence.abandoned(c,snapshot.order()); }
        catch (java.sql.SQLException e) { throw new IOException("SALE_ABANDON_READ_FAILED",e); }
    }
    /** Derive pre-issue shortages only from the exact durable baseline. */
    public List<PurchaseOrderStore.Shortage> baselineShortages(String no,List<Line> lines,Long total) throws IOException {
        var snapshot=ledger.find(no);
        if (!matches(snapshot,lines,total) || !abandoned(no,lines,total) || snapshot.baseline()==null || snapshot.baseline().size()!=snapshot.order().lines().size()) return null;
        var missing=new java.util.ArrayList<PurchaseOrderStore.Shortage>();
        for(int i=0;i<snapshot.order().lines().size();i++) {
            var item=snapshot.order().lines().get(i); var stock=snapshot.baseline().get(i);
            if(stock==null || !item.skuId().equals(stock.skuId())) return null;
            var matched=lines.stream().filter(l->item.sourceLine().equals(l.lineId())).toList();
            if(matched.size()!=1) return null;
            if(stock.available()<item.quantity()) missing.add(new PurchaseOrderStore.Shortage(matched.get(0).localSkuId(),matched.get(0).boxes(),0,Math.toIntExact(item.quantity()-stock.available())));
        }
        return missing.isEmpty()?null:List.copyOf(missing);
    }

    public List<PurchaseOrderStore.Shortage> partialShortages(String no,List<Line> lines,Long total) throws IOException {
        var snapshot=ledger.find(no);
        if (!matches(snapshot,lines,total)) return null;
        try (var c=source.getConnection(); var p=c.prepareStatement("SELECT phase,partial_observation_json FROM cocoflash_jky_sale WHERE source_no=?")) {
            p.setString(1,no); try(var r=p.executeQuery()) {
                if (!r.next()) return null;
                String phase=r.getString(1), raw=r.getString(2);
                if ("RELEASED".equals(phase) && !JackyunDurableEvidence.terminal(c,snapshot.order(),false)) return null;
                JackyunSaleClient.Result partial="HELD_OR_PARTIAL".equals(phase)?snapshot.observation():raw==null?null:new com.fasterxml.jackson.databind.ObjectMapper().readValue(raw,JackyunSaleClient.Result.class);
                if (partial==null || partial.state()!=JackyunSaleClient.State.PARTIAL || !Objects.equals(snapshot.tradeNo(),partial.tradeNo()) || !Objects.equals(snapshot.tradeId(),partial.tradeId()) || partial.deltas()==null || partial.deltas().size()!=snapshot.order().lines().size()) return null;
                var missing=new java.util.ArrayList<PurchaseOrderStore.Shortage>();
                for(int i=0;i<partial.deltas().size();i++) {
                    var d=partial.deltas().get(i); var item=snapshot.order().lines().get(i);
                    if(d==null || !item.skuId().equals(d.skuId()) || d.locked()<0 || d.locked()>item.quantity()) return null;
                    var matched=lines.stream().filter(l->item.sourceLine().equals(l.lineId())).toList(); if(matched.size()!=1) return null;
                    if(d.locked()<item.quantity()) missing.add(new PurchaseOrderStore.Shortage(matched.get(0).localSkuId(),matched.get(0).boxes(),Math.toIntExact(d.locked()),Math.toIntExact(item.quantity()-d.locked())));
                }
                return missing.isEmpty()?null:List.copyOf(missing);
            }
        } catch (java.sql.SQLException | RuntimeException e) { throw new IOException("SALE_PARTIAL_READ_FAILED",e); }
    }
    public static Facts project(JackyunOrderLedger.Snapshot snapshot) {
        var observation = snapshot.observation();
        if (observation == null || observation.state() == JackyunSaleClient.State.UNKNOWN)
            return new Facts(null, null, null, null);
        if (snapshot.tradeId() == null || snapshot.tradeNo() == null ||
                !snapshot.tradeId().equals(observation.tradeId()) || !snapshot.tradeNo().equals(observation.tradeNo()))
            return new Facts(null, null, null, null);
        String expectedPhase = switch (observation.state()) {
            case HELD -> "HELD"; case PARTIAL -> "HELD_OR_PARTIAL"; case RELEASED -> "RELEASED";
            case REVIEWED -> "REVIEWED"; case SUBMITTED -> "SUBMITTED"; case WAREHOUSE_CONFIRMED -> "WAREHOUSE_CONFIRMED";
            default -> null;
        };
        if (!Objects.equals(expectedPhase, snapshot.phase()) || expectedPhase == null || !observation.tradeNo().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}") || !observation.tradeId().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) return new Facts(null,null,null,null);
        String id = observation.tradeNo();
        String release = "RELEASED".equals(snapshot.phase()) && observation.state() == JackyunSaleClient.State.RELEASED ? "RELEASED" : null;
        String job = "WAREHOUSE_CONFIRMED".equals(snapshot.phase()) && observation.state() == JackyunSaleClient.State.WAREHOUSE_CONFIRMED
                && JackyunOrderLedger.token(snapshot.wmsJobNo()) ? snapshot.wmsJobNo() : null;
        String saleState = observation.state() == JackyunSaleClient.State.WAREHOUSE_CONFIRMED && job == null ? null : observation.state().name();
        return new Facts(id, saleState, release, job);
    }
}
