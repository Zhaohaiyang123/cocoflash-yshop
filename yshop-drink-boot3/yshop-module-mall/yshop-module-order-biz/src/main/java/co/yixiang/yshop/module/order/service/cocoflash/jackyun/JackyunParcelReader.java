package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Isolated exact-original reader. No network or Spring configuration is provided here. */
public final class JackyunParcelReader {
    @FunctionalInterface public interface Transport { JsonNode call(String method, ObjectNode body) throws IOException; }
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Transport transport;
    public JackyunParcelReader(Transport transport) { this.transport = Objects.requireNonNull(transport); }
    public record Original(int boxes, String unit, String goodsNo, String barcode, String skuName) {
        public Original { if (boxes <= 0 || unit == null || unit.isBlank() || goodsNo == null || goodsNo.isBlank()
                || barcode == null || barcode.isBlank() || skuName == null || skuName.isBlank()) throw new IllegalArgumentException("invalid original line"); }
    }
    public record Scope(String sourceNo, String saleNo, String warehouseId, String warehouseCode,
                        String shopId, String start, String end, Set<String> jobNos, Map<String, Original> boxesBySku,
                        String tradeId, String wmsObservedAt) {
        public Scope(String sourceNo,String saleNo,String warehouseId,String warehouseCode,String shopId,String start,String end,Set<String> jobNos,Map<String,Original> boxesBySku) {
            this(sourceNo,saleNo,warehouseId,warehouseCode,shopId,start,end,jobNos,boxesBySku,null,null);
        }
        public Scope {
            for (String v : List.of(sourceNo, saleNo, warehouseId, warehouseCode, shopId, start, end))
                if (v == null || v.isBlank()) throw new IllegalArgumentException("missing scope");
            try {
                DateTimeFormatter fmt = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT);
                if (LocalDateTime.parse(start, fmt).isAfter(LocalDateTime.parse(end, fmt)))
                    throw new IllegalArgumentException("reversed window");
            } catch (java.time.DateTimeException e) { throw new IllegalArgumentException("invalid window", e); }
            jobNos = Set.copyOf(jobNos);
            if (jobNos.isEmpty() || jobNos.stream().anyMatch(String::isBlank)) throw new IllegalArgumentException("missing authorized jobs");
            boxesBySku = Map.copyOf(boxesBySku);
            if (boxesBySku.isEmpty() || boxesBySku.entrySet().stream().anyMatch(e -> e.getKey().isBlank() || e.getValue() == null || e.getValue().boxes() <= 0))
                throw new IllegalArgumentException("missing original boxes");
        }
    }
    public JackyunParcelNormalizer.Result read(Scope scope) {
        Objects.requireNonNull(scope);
        List<JackyunParcelNormalizer.SourceFinding> facts=new ArrayList<>();
        JsonNode oms=null,jobs=null; boolean omsValid=false,jobsValid=false,scopeValid=true;
        ObjectNode query=JSON.createObjectNode().put("startConsignTime",scope.start()).put("endConsignTime",scope.end());
        query.putArray("tradeNos").add(scope.saleNo());
        try { oms=transport.call("oms.trade.package.querylist",query); }
        catch(IOException | RuntimeException e) { add(facts,JackyunParcelNormalizer.Source.OMS,JackyunParcelNormalizer.FindingCode.UNAVAILABLE,null); }
        if(oms!=null) try { JackyunParcelNormalizer.rows(oms); omsValid=true; }
        catch(RuntimeException e) { add(facts,JackyunParcelNormalizer.Source.OMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null); }
        if(omsValid) {
            add(facts,JackyunParcelNormalizer.Source.OMS,JackyunParcelNormalizer.FindingCode.OBSERVED,null);
            try { for(var finding:JackyunParcelNormalizer.sourceLocal(scope,JackyunParcelNormalizer.rows(oms),List.of(),Map.of())) if(!facts.contains(finding)) facts.add(finding); }
            catch(RuntimeException malformed) { omsValid=false; add(facts,JackyunParcelNormalizer.Source.OMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null); }
        }
        if(oms==null && facts.isEmpty()) add(facts,JackyunParcelNormalizer.Source.OMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null);
        try { jobs=transport.call("wms.order.query-info",JSON.createObjectNode().put("erpOrderNo",scope.saleNo())); }
        catch(IOException | RuntimeException e) { add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.UNAVAILABLE,null); }
        List<JsonNode> rows=List.of();
        if(jobs!=null) try { rows=JackyunParcelNormalizer.rows(jobs); jobsValid=true; }
        catch(RuntimeException e) { add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null); }
        if(jobsValid) add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.OBSERVED,null);
        if(jobs==null && facts.stream().noneMatch(x->x.source()==JackyunParcelNormalizer.Source.WMS)) add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null);
        Set<String> seen=new HashSet<>(); Map<String,JsonNode> packs=new LinkedHashMap<>();
        List<JsonNode> scopedJobs=new ArrayList<>();
        if(jobsValid && rows.size()>10) { add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null); jobsValid=false; }
        if(jobsValid) for(JsonNode job:rows) {
            String id=JackyunParcelNormalizer.text(job,"orderNo"),code=JackyunParcelNormalizer.text(job,"warehouseCode");
            JsonNode codeNode=job.path("warehouseCode");
            boolean valid=scope.saleNo().equals(JackyunParcelNormalizer.text(job,"erporderNo")) && scope.sourceNo().equals(JackyunParcelNormalizer.text(job,"platOrderNo"))
                && scope.warehouseId().equals(JackyunParcelNormalizer.text(job,"warehouseId")) && scope.shopId().equals(JackyunParcelNormalizer.text(job,"shopId"))
                && (codeNode.isMissingNode() || codeNode.isNull() || codeNode.isTextual() || codeNode.isIntegralNumber())
                && (code==null || scope.warehouseCode().equals(code)) && id!=null && scope.jobNos().contains(id) && seen.add(id);
            if(!valid) { scopeValid=false; add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.JOB_SCOPE_INVALID,null); }
            else scopedJobs.add(job);
            // Source-local job and package facts are inspected after the scoped reads.
        }
        if(jobsValid && !seen.equals(scope.jobNos())) { scopeValid=false; add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.JOB_MISSING,null); }
        if(jobsValid && scopeValid) for(String id:scope.jobNos().stream().sorted().toList()) {
            JsonNode response=null;
            try { response=transport.call("wms.order.packlist",JSON.createObjectNode().put("orderNo",id)); }
            catch(IOException | RuntimeException e) { add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.PACK_UNAVAILABLE,id); }
            if(response!=null) try { JackyunParcelNormalizer.rows(response); packs.put(id,response); add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.PACK_OBSERVED,id); }
            catch(RuntimeException e) { add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.PACK_INVALID,id); }
            if(response==null && facts.stream().noneMatch(x->x.code()==JackyunParcelNormalizer.FindingCode.PACK_UNAVAILABLE && id.equals(x.reference()))) add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.PACK_INVALID,id);
        }
        if(jobsValid) try {
            for(var finding:JackyunParcelNormalizer.sourceLocal(scope,List.of(),scopedJobs,packs)) if(!facts.contains(finding)) facts.add(finding);
        } catch(RuntimeException malformed) { jobsValid=false; add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null); }
        JsonNode empty=emptyEnvelope();
        JackyunParcelNormalizer.Result omsView=null;
        if(omsValid) try { omsView=JackyunParcelNormalizer.normalize(scope,oms,empty,Map.of()); }
        catch(RuntimeException malformed) { omsValid=false; add(facts,JackyunParcelNormalizer.Source.OMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null); }
        if(omsView!=null) for(var parcel:omsView.parcels()) add(facts,JackyunParcelNormalizer.Source.OMS,JackyunParcelNormalizer.FindingCode.PACKAGE_OBSERVED,parcel.packNo());
        if(omsView!=null && omsView.sourceFindings()!=null) for(var finding:omsView.sourceFindings()) if(!facts.contains(finding)) facts.add(finding);
        JackyunParcelNormalizer.Result wmsView=null;
        if(jobsValid && scopeValid) try { wmsView=JackyunParcelNormalizer.normalize(scope,empty,jobs,packs); }
        catch(RuntimeException malformed) { jobsValid=false; add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.INVALID_RESPONSE,null); }
        if(wmsView!=null) for(var parcel:wmsView.parcels()) add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.PACKAGE_OBSERVED,parcel.packNo());
        if(wmsView!=null && wmsView.sourceFindings()!=null) for(var finding:wmsView.sourceFindings()) if(!facts.contains(finding)) facts.add(finding);
        if(wmsView!=null) for(String diagnostic:wmsView.diagnostics()) if(diagnostic.startsWith("lot unavailable ")) add(facts,JackyunParcelNormalizer.Source.WMS,JackyunParcelNormalizer.FindingCode.LOT_UNAVAILABLE,diagnostic.substring("lot unavailable ".length()));
        boolean canPair=omsValid && jobsValid && scopeValid;
        JackyunParcelNormalizer.Result paired=null;
        if(canPair) try { paired=JackyunParcelNormalizer.normalize(scope,oms,jobs,packs); }
        catch(RuntimeException malformed) { add(facts,JackyunParcelNormalizer.Source.COMBINED,JackyunParcelNormalizer.FindingCode.RECONCILIATION_INVALID,null); }
        if(paired==null) {
            List<String> diagnostics=new ArrayList<>();
            if(omsView!=null) diagnostics.addAll(omsView.diagnostics());
            if(!scopeValid) diagnostics.add("WMS job scope invalid");
            List<JackyunParcelNormalizer.Parcel> partial=scopeValid && omsView!=null?omsView.parcels():List.of();
            return new JackyunParcelNormalizer.Result(scopeValid?JackyunParcelNormalizer.Status.PARTIAL:JackyunParcelNormalizer.Status.CONFLICT,JackyunParcelNormalizer.Shipment.UNKNOWN,List.copyOf(diagnostics),partial,Set.of(),JackyunParcelNormalizer.EvidenceKind.READ_INCOMPLETE,Set.of(),List.copyOf(facts));
        }
        return new JackyunParcelNormalizer.Result(paired.status(),paired.shipment(),paired.diagnostics(),paired.parcels(),paired.trustedPacks(),packs.size()==scope.jobNos().size()?paired.kind():JackyunParcelNormalizer.EvidenceKind.READ_INCOMPLETE,paired.ownershipPacks(),List.copyOf(facts));
    }
    private static JsonNode emptyEnvelope() {
        ObjectNode envelope=JSON.createObjectNode().put("code",200);
        envelope.putObject("result").put("contextId","independent").putArray("data");
        return envelope;
    }
    private static void add(List<JackyunParcelNormalizer.SourceFinding> facts,JackyunParcelNormalizer.Source source,JackyunParcelNormalizer.FindingCode code,String ref) {
        var finding=new JackyunParcelNormalizer.SourceFinding(source,code,ref);
        if(!facts.contains(finding)) facts.add(finding);
    }
}
