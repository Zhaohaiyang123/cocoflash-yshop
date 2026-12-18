package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Preserves observed waybills while refusing to infer missing fulfillment facts. */
public final class JackyunParcelNormalizer {
    public enum Status { COMPLETE, PARTIAL, AMBIGUOUS, CONFLICT }
    public enum Dispatch { DISPATCHED, TRACKING_OBSERVED, UNKNOWN }
    public enum CarrierMilestone { UNKNOWN }
    public enum Shipment { SHIPPED, PARTIAL, UNKNOWN }
    public enum EvidenceKind { COMPLETE, PARTIAL, UNKNOWN, READ_INCOMPLETE, CONTRADICTION }
    public record Line(String sku, String unit, BigDecimal boxes, String lot) {}
    public record Parcel(String packNo, String carrier, String tracking, Dispatch dispatch,
                         Long dispatchTime, List<String> observedTrackingIds, CarrierMilestone pickup,
                         CarrierMilestone signature, List<Line> lines) {}
    public enum Source { OMS, WMS, COMBINED }
    public enum FindingCode { OBSERVED, PACK_OBSERVED, PACKAGE_OBSERVED, LOT_UNAVAILABLE, UNAVAILABLE, INVALID_RESPONSE, JOB_SCOPE_INVALID, JOB_MISSING, PACK_UNAVAILABLE, PACK_INVALID, CHRONOLOGY_INVALID, SCOPE_INVALID, PACKAGE_DUPLICATE, JOB_LINE_IDENTITY, JOB_LINE_INVALID, JOB_ORDER_OVERCOUNT, SKU_OVERCOUNT, PACKAGE_LINE_IDENTITY, PACKAGE_LINE_DUPLICATE, PACKED_EXCEEDS_ORDER, JOB_ACTUAL_MISMATCH, QUANTITY_OVERCOUNT, INVALID_RECORD, RECONCILIATION_INVALID, PACKAGE_SCOPE_INVALID, TRACKING_DUPLICATE, QUANTITY_MISMATCH }
    public record SourceFinding(Source source, FindingCode code, String reference) {}
    public record Result(Status status, Shipment shipment, List<String> diagnostics, List<Parcel> parcels, Set<String> trustedPacks, EvidenceKind kind, Set<String> ownershipPacks, List<SourceFinding> sourceFindings) {
        public Result(Status s,Shipment sh,List<String> d,List<Parcel> p,Set<String> t,EvidenceKind k,Set<String> o) { this(s,sh,d,p,t,k,o,List.of()); }
        public Result(Status s,Shipment sh,List<String> d,List<Parcel> p,Set<String> t,EvidenceKind k) { this(s,sh,d,p,t,k,t,List.of()); }
        public Result(Status s,Shipment sh,List<String> d,List<Parcel> p,Set<String> t) { this(s,sh,d,p,t,classify(s,sh)); }
        public Result(Status s,Shipment sh,List<String> d,List<Parcel> p) { this(s,sh,d,p,Set.of()); }
    }
    private static EvidenceKind classify(Status status, Shipment shipment) {
        if(status==Status.CONFLICT || status==Status.AMBIGUOUS) return EvidenceKind.CONTRADICTION;
        if(shipment==Shipment.UNKNOWN) return EvidenceKind.UNKNOWN;
        return status==Status.COMPLETE ? EvidenceKind.COMPLETE : EvidenceKind.PARTIAL;
    }
    private Status status = Status.COMPLETE;
    private final List<String> issues = new ArrayList<>();
    private boolean untrusted;
    private boolean incompleteRead;
    private void issue(Status s, String why) {
        if (s.ordinal() > status.ordinal()) status = s;
        if (!why.startsWith("lot unavailable ") && !why.startsWith("dispatch unproven ") && !why.startsWith("package lines unavailable ") && !why.equals("original boxes not fully accounted for") && !why.equals("job completion unproven")) untrusted = true;
        issues.add(why);
    }
    static Result failed(String why) { return new Result(Status.PARTIAL, Shipment.UNKNOWN, List.of(why), List.of(), Set.of(), EvidenceKind.READ_INCOMPLETE); }
    static Result contradictory(String why) { return new Result(Status.CONFLICT, Shipment.UNKNOWN, List.of(why), List.of(), Set.of(), EvidenceKind.CONTRADICTION); }
    static String text(JsonNode n, String key) {
        JsonNode v = n.path(key); if (!v.isTextual() && !v.isIntegralNumber()) return null;
        String s = v.asText().trim(); return s.isEmpty() ? null : s;
    }
    private static boolean exactInt(JsonNode n, int expected) {
        return n.isIntegralNumber() && n.bigIntegerValue().equals(java.math.BigInteger.valueOf(expected));
    }
    private static boolean nonnegativeInt(JsonNode n) {
        return n.isIntegralNumber() && n.canConvertToInt() && n.intValue() >= 0;
    }
    private static void fields(JsonNode node, Set<String> allowed, String label) {
        node.fieldNames().forEachRemaining(name -> { if (!allowed.contains(name)) throw new IllegalArgumentException("unknown " + label + " field: " + name); });
    }
    static List<JsonNode> rows(JsonNode response) {
        if (response == null || !response.isObject() || !exactInt(response.path("code"), 200)) throw new IllegalArgumentException("response code");
        fields(response, Set.of("code", "msg", "subCode", "result", "developerInfo"), "envelope");
        JsonNode result = response.path("result");
        if (!result.isObject() || !result.path("data").isArray()) throw new IllegalArgumentException("response data");
        fields(result, Set.of("contextId", "data", "pageInfo", "noPrivilegeItem", "desensitizationItem", "handlerInfo", "scrollId"), "result");
        if (text(result, "contextId") == null) throw new IllegalArgumentException("missing contextId");
        JsonNode page = result.path("pageInfo"), data = result.path("data");
        if (!page.isMissingNode() && !page.isNull()) {
            if (!page.isObject()) throw new IllegalArgumentException("invalid page");
            fields(page, Set.of("total", "hasMore", "pageIndex", "offset", "pageSize"), "page");
            if (!exactInt(page.path("total"), data.size())
                    || (page.has("hasMore") && (!page.path("hasMore").isBoolean() || page.path("hasMore").booleanValue()))
                    || (page.has("pageIndex") && !exactInt(page.path("pageIndex"), 0))
                    || (page.has("offset") && !exactInt(page.path("offset"), 0))
                    || (page.has("pageSize") && (!nonnegativeInt(page.path("pageSize")) || page.path("pageSize").intValue() == 0 || page.path("pageSize").intValue() < data.size())))
                throw new IllegalArgumentException("incomplete page");
        }
        if (!empty(result.path("scrollId")) || !empty(result.path("noPrivilegeItem")) || !empty(result.path("desensitizationItem")) || !empty(result.path("handlerInfo")))
            throw new IllegalArgumentException("incomplete privilege or cursor metadata");
        List<JsonNode> out = new ArrayList<>();
        data.forEach(row -> { if (!row.isObject()) throw new IllegalArgumentException("bad row"); out.add(row); });
        return out;
    }
    private static boolean empty(JsonNode n) { return n.isMissingNode() || n.isNull() || (n.isTextual() && n.asText().isBlank()) || ((n.isArray() || n.isObject()) && n.isEmpty()); }
    public static Result normalize(JackyunParcelReader.Scope scope, JsonNode omsResponse, JsonNode jobResponse, Map<String, JsonNode> wmsResponses) {
        JackyunParcelNormalizer n = new JackyunParcelNormalizer();
        try { return n.run(scope, rows(omsResponse), rows(jobResponse), wmsResponses); }
        catch (IllegalArgumentException e) { return failed("incomplete or invalid response: " + e.getMessage()); }
    }
    private boolean scalars(JsonNode row, String... fields) {
        if (row == null) return true;
        boolean valid = true;
        for (String field : fields) {
            JsonNode value = row.path(field);
            if (!value.isMissingNode() && !value.isNull() && !value.isTextual() && !value.isIntegralNumber()) {
                issue(Status.PARTIAL, "invalid field " + field); valid = false;
            }
        }
        return valid;
    }
    private boolean match(JsonNode row, String field, String expected) {
        String actual = text(row, field);
        if (actual == null) { issue(Status.PARTIAL, "missing " + field); return false; }
        if (!expected.equals(actual)) { issue(Status.CONFLICT, "mismatched " + field); return false; }
        return true;
    }
    private Instant suppliedTime(JsonNode row, String field, String label) {
        if (row == null || row.path(field).isMissingNode() || row.path(field).isNull()) return null;
        String value = text(row, field);
        if(value==null) {
            JsonNode supplied=row.path(field);
            if(!supplied.isTextual()) issue(Status.CONFLICT, "invalid shipment chronology " + label + " " + field);
            return null;
        }
        Instant parsed = instant(value);
        if (parsed == null) issue(Status.CONFLICT, "invalid shipment chronology " + label + " " + field);
        return parsed;
    }
    private boolean ordered(Instant first, Instant second, String label) {
        if (first != null && second != null && first.isAfter(second)) {
            issue(Status.CONFLICT, "invalid shipment chronology " + label);
            return false;
        }
        return true;
    }
    private Result run(JackyunParcelReader.Scope scope, List<JsonNode> oms, List<JsonNode> jobs, Map<String, JsonNode> responses) {
        List<SourceFinding> sourceFindings=sourceLocal(scope,oms,jobs,responses);
        Map<String, JsonNode> left = new LinkedHashMap<>(), right = new LinkedHashMap<>(), jobsById = new HashMap<>();
        Set<String> seenJobs = new HashSet<>();
        for (JsonNode row : oms) {
            if (!match(row, "tradeNo", scope.saleNo())) continue;
            add(left, row, "OMS");
        }
        if (jobs.size() > 10) issue(Status.PARTIAL, "too many WMS jobs");
        for (JsonNode job : jobs) {
            String id = text(job, "orderNo");
            if (!nonnegativeInt(job.path("orderStatus"))) issue(Status.PARTIAL, "missing or invalid job status");
            boolean valid = match(job, "erporderNo", scope.saleNo()) & match(job, "platOrderNo", scope.sourceNo())
                    & match(job, "warehouseId", scope.warehouseId()) & match(job, "shopId", scope.shopId());
            String code = text(job, "warehouseCode");
            if (!empty(job.path("warehouseCode")) && code == null) { issue(Status.PARTIAL, "invalid warehouseCode"); valid = false; }
            if (code != null && !scope.warehouseCode().equals(code)) { issue(Status.CONFLICT, "mismatched warehouseCode"); valid = false; }
            if (id == null || !scope.jobNos().contains(id) || !seenJobs.add(id)) { issue(Status.AMBIGUOUS, "missing or duplicate job"); continue; }
            jobsById.put(id, job);
            JsonNode response = responses.get(id);
            if (response == null) { incompleteRead=true; issue(Status.PARTIAL, "missing WMS response"); continue; }
            try {
                for (JsonNode row : rows(response)) if (valid && match(row, "orderNo", id) & match(row, "relNo", scope.saleNo())) add(right, row, "WMS");
            } catch (IllegalArgumentException badPage) { incompleteRead=true; issue(Status.PARTIAL, "invalid WMS package response"); }
        }
        if (!seenJobs.equals(scope.jobNos())) issue(Status.PARTIAL, "authorized job missing");
        if (!responses.keySet().equals(seenJobs)) issue(Status.PARTIAL, "unexpected or missing WMS response");
        if (!left.keySet().equals(right.keySet())) issue(Status.PARTIAL, "OMS and WMS package sets differ");
        Set<String> ids = new LinkedHashSet<>(left.keySet()); ids.addAll(right.keySet());
        Map<String, Map<String, BigDecimal>> packedByJob = new HashMap<>();
        int beforeParcels = issues.size();
        Set<String> locallyTrusted = new HashSet<>();
        List<Parcel> parcels = new ArrayList<>(); Map<String, BigDecimal> totals = new HashMap<>();
        for (String id : ids) {
            int beforeParcel = issues.size();
            JsonNode a = left.get(id), b = right.get(id);
            scalars(a, "logisticName", "mainPostid", "consignTime", "sendTime");
            scalars(b, "logisticName", "logisticNo", "finishTime", "sendTime");
            if (a != null && !a.path("breedCount").isMissingNode() && !a.path("breedCount").isNull() && !nonnegativeInt(a.path("breedCount"))) issue(Status.PARTIAL, "invalid breedCount " + id);
            String ac = a == null ? null : text(a, "logisticName"), bc = b == null ? null : text(b, "logisticName");
            String at = a == null ? null : text(a, "mainPostid"), bt = b == null ? null : text(b, "logisticNo");
            if ((ac != null && bc != null && !ac.equals(bc)) || (at != null && bt != null && !at.equals(bt))) issue(Status.CONFLICT, "carrier or tracking mismatch " + id);
            if (sentinel(at) || sentinel(bt)) issue(Status.CONFLICT, "invalid tracking sentinel " + id);
            String carrier = ac != null ? ac : bc, tracking = at != null ? at : bt;
            String consign = a == null ? null : text(a, "consignTime"), finish = b == null ? null : text(b, "finishTime");
            Instant sent = instant(consign);
            boolean inWindow = sent != null && !sent.isBefore(instant(scope.start())) && !sent.isAfter(instant(scope.end()));
            boolean timesMatch = inWindow && sent.equals(instant(finish));
            int issueCount = issues.size();
            Instant omsSent = suppliedTime(a, "consignTime", id), omsSend = suppliedTime(a, "sendTime", id);
            if(a!=null && ((!empty(a.path("consignTime")) && instant(text(a,"consignTime"))==null) || (!empty(a.path("sendTime")) && instant(text(a,"sendTime"))==null)))
                issue(Status.CONFLICT, "OMS chronology invalid " + id);
            Instant packCreate = suppliedTime(b, "gmtCreate", id), packFinish = suppliedTime(b, "finishTime", id), packSend = suppliedTime(b, "sendTime", id);
            JsonNode job = b == null ? null : jobsById.get(text(b, "orderNo"));
            Instant jobCreate = suppliedTime(job, "gmtCreate", id), jobPack = suppliedTime(job, "packTime", id);
            Instant jobFinish = suppliedTime(job, "finishTime", id), jobSend = suppliedTime(job, "sendTime", id);
            ordered(packCreate, packFinish, id); ordered(packCreate, packSend, id);
            if (!ordered(omsSent, omsSend, id)) issue(Status.CONFLICT, "OMS chronology invalid " + id);
            ordered(packFinish, packSend, id); ordered(jobCreate, jobPack, id); ordered(jobCreate, jobFinish, id);
            ordered(jobCreate, jobSend, id); ordered(jobPack, jobFinish, id); ordered(jobPack, jobSend, id); ordered(jobFinish, jobSend, id);
            ordered(jobCreate, packCreate, id); ordered(jobCreate, packFinish, id); ordered(jobCreate, packSend, id);
            ordered(jobCreate, omsSent, id); ordered(jobCreate, omsSend, id); ordered(packCreate, omsSent, id);
            ordered(packFinish, jobFinish, id); ordered(packFinish, jobSend, id); ordered(omsSent, jobFinish, id); ordered(omsSent, jobSend, id);
            boolean chronologyValid = issues.size() == issueCount;
            if (consign != null && finish != null && !timesMatch) issue(Status.AMBIGUOUS, "dispatch times differ or invalid " + id);
            Dispatch dispatch = chronologyValid && timesMatch && tracking != null && !sentinel(at) && !sentinel(bt) && at != null && at.equals(bt) && ac != null && ac.equals(bc) ? Dispatch.DISPATCHED : tracking != null ? Dispatch.TRACKING_OBSERVED : Dispatch.UNKNOWN;
            if (dispatch != Dispatch.DISPATCHED) issue(Status.PARTIAL, "dispatch unproven " + id);
            List<Line> lines = new ArrayList<>(); Set<String> lineKeys = new HashSet<>(); JsonNode detail = b == null ? null : b.path("packDetailList");
            if (detail == null || !detail.isArray() || detail.isEmpty()) {
                if (emptyPrepack(a, b)) issue(Status.PARTIAL, "package lines unavailable " + id);
                else issue(Status.PARTIAL, "missing required package lines " + id);
            }
            else for (JsonNode line : detail) {
                boolean validFields = scalars(line, "packNo", "skuId", "unitName", "goodsNo", "skuBarcode", "skuName", "batchNo");
                String observedSku = text(line, "skuId"), unit = text(line, "unitName"); JsonNode q = line.path("packCount");
                if (!validFields || !match(line, "packNo", id) || unit == null || !nonnegativeInt(q) || q.intValue() == 0) { issue(Status.PARTIAL, "invalid package line " + id); continue; }
                String goods = text(line, "goodsNo"), barcode = text(line, "skuBarcode"), name = text(line, "skuName");
                List<String> candidates = scope.boxesBySku().entrySet().stream().filter(e ->
                        (observedSku == null || observedSku.equals(e.getKey())) && unit.equals(e.getValue().unit())
                        && (goods == null || goods.equals(e.getValue().goodsNo()))
                        && (barcode == null || barcode.equals(e.getValue().barcode()))
                        && (name == null || name.equals(e.getValue().skuName()))).map(Map.Entry::getKey).toList();
                if (observedSku == null && (goods == null || barcode == null || name == null)) { issue(Status.PARTIAL, "line identity missing " + id); continue; }
                if (candidates.size() != 1) { issue(candidates.isEmpty() ? Status.CONFLICT : Status.AMBIGUOUS, "line identity not unique " + id); continue; }
                String sku = candidates.get(0), lot = text(line, "batchNo");
                if (sentinel(lot)) lot = null;
                if (!lineKeys.add(sku + "\u0000" + Objects.toString(lot, ""))) issue(Status.CONFLICT, "duplicate package line " + id);
                if (lot == null) issue(Status.PARTIAL, "lot unavailable " + id);
                BigDecimal amount = q.decimalValue(); lines.add(new Line(sku, unit, amount, lot));
                totals.merge(sku, amount, BigDecimal::add);
                packedByJob.computeIfAbsent(text(b, "orderNo"), k -> new HashMap<>()).merge(sku, amount, BigDecimal::add);
            }
            if (a != null) {
                JsonNode variety = a.path("breedCount");
                if (!variety.isMissingNode() && !variety.isNull() && nonnegativeInt(variety) && variety.intValue() != lines.stream().map(Line::sku).distinct().count()) issue(Status.CONFLICT, "package variety mismatch " + id);
                JsonNode quantity = a.path("sellCount");
                if (!nonnegativeInt(quantity)) issue(Status.PARTIAL, "invalid OMS package total " + id);
                else if (!lines.isEmpty()) {
                    BigDecimal sum = lines.stream().map(Line::boxes).reduce(BigDecimal.ZERO, BigDecimal::add);
                    if (sum.compareTo(quantity.decimalValue()) != 0) issue(Status.CONFLICT, "package total mismatch " + id);
                }
                JsonNode detailA = a.path("packageDetailList");
                if (!detailA.isMissingNode() && !detailA.isNull() && !detailA.isArray()) issue(Status.PARTIAL, "invalid OMS details " + id);
            }
            if (a != null && a.path("packageDetailList").isArray() && !a.path("packageDetailList").isEmpty()) {
                Map<String, BigDecimal> omsLines = new HashMap<>(), wmsLines = new HashMap<>();
                for (JsonNode line : a.path("packageDetailList")) {
                    String sku = text(line, "specId"), unit = text(line, "unit"); JsonNode qty = line.path("sellCount");
                    if (sku == null || unit == null || !nonnegativeInt(qty) || qty.intValue() == 0) { issue(Status.PARTIAL, "invalid OMS line " + id); continue; }
                    if (omsLines.putIfAbsent(sku + "\u0000" + unit, qty.decimalValue()) != null) issue(Status.CONFLICT, "duplicate OMS line " + id);
                }
                for (Line line : lines) wmsLines.merge(line.sku() + "\u0000" + line.unit(), line.boxes(), BigDecimal::add);
                if (!lines.isEmpty() && !sameAmounts(omsLines, wmsLines)) issue(Status.CONFLICT, "OMS and WMS lines differ " + id);
            }
            List<String> observedTracking = new ArrayList<>();
            if (at != null) observedTracking.add(at);
            if (bt != null && !bt.equals(at)) observedTracking.add(bt);
            parcels.add(new Parcel(id, carrier, tracking, dispatch, sent == null ? null : sent.toEpochMilli(), List.copyOf(observedTracking),
                    CarrierMilestone.UNKNOWN, CarrierMilestone.UNKNOWN, List.copyOf(lines)));
            if (dispatch == Dispatch.DISPATCHED && !lines.isEmpty() && issues.subList(beforeParcel, issues.size()).stream().allMatch(x -> x.startsWith("lot unavailable "))) locallyTrusted.add(id);
        }
        Map<String,List<String>> trackRefs=new HashMap<>();
        for(Parcel parcel:parcels) if(locallyTrusted.contains(parcel.packNo()) && parcel.tracking()!=null)
            trackRefs.computeIfAbsent(parcel.tracking().toLowerCase(Locale.ROOT),x->new ArrayList<>()).add(parcel.packNo());
        for(var refs:trackRefs.values()) if(refs.size()>1) {
            issue(Status.AMBIGUOUS,"repeated tracking");
            for(String ref:refs) issue(Status.AMBIGUOUS,"duplicate tracking " + ref);
        }
        int afterParcels = issues.size();
        for (var entry : totals.entrySet()) if (entry.getValue().compareTo(BigDecimal.valueOf(scope.boxesBySku().get(entry.getKey()).boxes())) > 0) issue(Status.CONFLICT, "extra boxes " + entry.getKey());
        boolean covered = totals.size() == scope.boxesBySku().size() && scope.boxesBySku().entrySet().stream()
                .allMatch(e -> totals.getOrDefault(e.getKey(), BigDecimal.ZERO).compareTo(BigDecimal.valueOf(e.getValue().boxes())) == 0);
        if (!covered) issue(Status.PARTIAL, "original boxes not fully accounted for");
        Map<String, BigDecimal> orderedByJobs = new HashMap<>();
        for (JsonNode job : jobs) {
            String jobId = text(job, "orderNo"); JsonNode amount = job.path("packAmount");
            JsonNode goods = job.path("goodsDetail"); Map<String, BigDecimal> jobLines = new HashMap<>();
            if (!goods.isArray() || goods.isEmpty()) issue(Status.PARTIAL, "missing job lines");
            else for (JsonNode line : goods) {
                String sku = text(line, "skuId"), unit = text(line, "unit"); JsonNode ordered = line.path("sellCount"), actual = line.path("actualCount");
                var original = sku == null ? null : scope.boxesBySku().get(sku);
                if (sku==null || unit==null || text(line,"goodsNo")==null || text(line,"skuBarcode")==null || text(line,"skuName")==null) { issue(Status.PARTIAL, "job line identity incomplete"); continue; }
                if (original == null || !Objects.equals(unit, original.unit()) || !Objects.equals(text(line, "goodsNo"), original.goodsNo()) || !Objects.equals(text(line, "skuBarcode"), original.barcode()) || !Objects.equals(text(line, "skuName"), original.skuName())) { issue(Status.CONFLICT, "job line identity mismatch"); continue; }
                if (!nonnegativeInt(ordered) || ordered.intValue() == 0 || ordered.intValue() > original.boxes() || jobLines.putIfAbsent(sku, ordered.decimalValue()) != null) { issue(Status.CONFLICT, "invalid or duplicate job line"); continue; }
                orderedByJobs.merge(sku, ordered.decimalValue(), BigDecimal::add);
                BigDecimal packed = packedByJob.getOrDefault(jobId, Map.of()).getOrDefault(sku, BigDecimal.ZERO);
                if (packed.compareTo(ordered.decimalValue()) > 0) issue(Status.CONFLICT, "packed exceeds job order");
                if (!actual.isMissingNode() && !actual.isNull() && (!nonnegativeInt(actual) || actual.decimalValue().compareTo(packed) != 0)) issue(Status.CONFLICT, "job actual quantity mismatch");
            }
            if (!jobLines.keySet().containsAll(packedByJob.getOrDefault(jobId, Map.of()).keySet())) issue(Status.CONFLICT, "unmatched packed job line");
            if (!exactInt(job.path("orderStatus"), 7)) issue(Status.PARTIAL, "job completion unproven");
            if (!nonnegativeInt(amount)) { issue(Status.PARTIAL, "missing or invalid job package count"); continue; }
            long actual = right.entrySet().stream().filter(e -> Objects.equals(jobId, text(e.getValue(), "orderNo")))
                    .filter(e -> !emptyPrepack(left.get(e.getKey()), e.getValue())).count();
            if (amount.longValue() != actual) issue(Status.PARTIAL, "job package count mismatch");
        }
        for (var e : orderedByJobs.entrySet()) if (e.getValue().compareTo(BigDecimal.valueOf(scope.boxesBySku().get(e.getKey()).boxes())) > 0) issue(Status.CONFLICT, "job orders exceed original");
        boolean safeGlobal = issues.subList(0, beforeParcels).stream().allMatch(JackyunParcelNormalizer::benignGlobal)
                && issues.subList(afterParcels, issues.size()).stream().allMatch(JackyunParcelNormalizer::benignGlobal)
                && issues.stream().noneMatch(x -> x.equals("repeated tracking"));
        // An explicitly empty prepack is excluded only after both sources and the completed job
        // establish the remaining packages and all original box quantities.
        if (covered && !untrusted && status.ordinal() < Status.AMBIGUOUS.ordinal() && jobs.size() == 1 && left.keySet().equals(right.keySet())) {
            List<Parcel> empty = parcels.stream().filter(p -> emptyPrepack(left.get(p.packNo()), right.get(p.packNo()))).toList();
            long shipped = parcels.stream().filter(p -> p.dispatch() == Dispatch.DISPATCHED).count();
            JsonNode job = jobs.get(0), amount = job.path("packAmount");
            if (empty.size() == 1 && shipped == parcels.size() - 1 && shipped > 0
                    && nonnegativeInt(amount) && amount.longValue() == shipped
                    && exactInt(job.path("orderStatus"), 7)) {
                Parcel prepack = empty.get(0);
                parcels.remove(prepack);
                issues.remove("dispatch unproven " + prepack.packNo());
                issues.remove("package lines unavailable " + prepack.packNo());
                if (issues.isEmpty()) status = Status.COMPLETE;
                issues.add("verified empty prepack omitted");
            }
        }
        Shipment shipment = untrusted || status.ordinal() >= Status.AMBIGUOUS.ordinal() ? Shipment.UNKNOWN
                : covered && jobs.stream().allMatch(job -> exactInt(job.path("orderStatus"), 7)) && !parcels.isEmpty() && parcels.stream().allMatch(p -> p.dispatch() == Dispatch.DISPATCHED)
                ? Shipment.SHIPPED : parcels.stream().anyMatch(p -> p.dispatch() == Dispatch.DISPATCHED) ? Shipment.PARTIAL : Shipment.UNKNOWN;
        return new Result(status, shipment, List.copyOf(issues), List.copyOf(parcels), safeGlobal ? Set.copyOf(locallyTrusted) : Set.of(), incompleteRead ? EvidenceKind.READ_INCOMPLETE : classify(status, shipment), Set.copyOf(locallyTrusted), List.copyOf(sourceFindings));
    }
    /** Each finding below depends solely on its own validated source and the immutable original. */
    static List<SourceFinding> sourceLocal(JackyunParcelReader.Scope scope,List<JsonNode> oms,List<JsonNode> jobs,Map<String,JsonNode> responses) {
        List<SourceFinding> facts=new ArrayList<>();
        localOmsTotals(scope,oms,facts);
        Map<String,Integer> omsIds=new HashMap<>(),wmsIds=new HashMap<>();
        Map<String,String> omsTracks=new HashMap<>(),wmsTracks=new HashMap<>();
        Map<String,Integer> wmsFrequency=new HashMap<>();
        for(var response:responses.values()) try { for(JsonNode pack:rows(response)) { String key=text(pack,"packNo"); if(key!=null) wmsFrequency.merge(key,1,Integer::sum); } } catch(RuntimeException incomplete) { /* no claims from an incomplete page */ }
        Map<String,java.math.BigInteger> orderedTotals=new HashMap<>(),packedTotals=new HashMap<>();
        for(JsonNode row:oms) {
            String id=text(row,"packNo"),trade=text(row,"tradeNo");
            if(trade!=null && !scope.saleNo().equals(trade)) { fact(facts,Source.OMS,FindingCode.SCOPE_INVALID,id); continue; }
            if(trade==null) continue;
            if(id!=null && omsIds.merge(id,1,Integer::sum)>1) fact(facts,Source.OMS,FindingCode.PACKAGE_DUPLICATE,id);
            localTimes(facts,Source.OMS,id,row,"consignTime","sendTime");
            localTracking(facts,Source.OMS,id,text(row,"mainPostid"),omsTracks);
            localLines(scope,facts,Source.OMS,id,row.path("packageDetailList"),"specId","unit","sellCount",row.path("sellCount"));
        }
        for(JsonNode job:jobs) {
            String id=text(job,"orderNo");
            if(id==null || !scope.jobNos().contains(id)) continue;
            if(explicitMismatch(job,"erporderNo",scope.saleNo()) || explicitMismatch(job,"platOrderNo",scope.sourceNo()) || explicitMismatch(job,"warehouseId",scope.warehouseId()) || explicitMismatch(job,"shopId",scope.shopId())) continue;
            localTimes(facts,Source.WMS,id,job,"gmtCreate","packTime","finishTime","sendTime");
            JsonNode goods=job.path("goodsDetail"); Set<String> jobSkus=new HashSet<>();
            Map<String,java.math.BigInteger> jobOrdered=new HashMap<>(),jobActual=new HashMap<>(),jobPacked=new HashMap<>();
            Map<String,Integer> goodsFrequency=new HashMap<>();
            if(goods.isArray()) for(JsonNode line:goods) { String sku=text(line,"skuId"); if(sku!=null) goodsFrequency.merge(sku,1,Integer::sum); }
            if(goods.isArray()) for(JsonNode line:goods) {
                String sku=text(line,"skuId"); if(sku==null) continue;
                var original=scope.boxesBySku().get(sku);
                if(original==null || explicitMismatch(line,"unit",original.unit()) || explicitMismatch(line,"goodsNo",original.goodsNo()) || explicitMismatch(line,"skuBarcode",original.barcode()) || explicitMismatch(line,"skuName",original.skuName())) fact(facts,Source.WMS,FindingCode.JOB_LINE_IDENTITY,null);
                JsonNode n=line.path("sellCount");
                if(!jobSkus.add(sku)) fact(facts,Source.WMS,FindingCode.JOB_LINE_INVALID,null);
                if(original!=null && n.isIntegralNumber()) {
                    if(n.bigIntegerValue().signum()<=0 || n.bigIntegerValue().compareTo(java.math.BigInteger.valueOf(original.boxes()))>0) fact(facts,Source.WMS,FindingCode.JOB_LINE_INVALID,null);
                    else if(goodsFrequency.getOrDefault(sku,0)==1) { orderedTotals.merge(sku,n.bigIntegerValue(),java.math.BigInteger::add); jobOrdered.put(sku,n.bigIntegerValue()); }
                }
                JsonNode actual=line.path("actualCount"); if(goodsFrequency.getOrDefault(sku,0)==1 && actual.isIntegralNumber() && actual.bigIntegerValue().signum()>=0) jobActual.put(sku,actual.bigIntegerValue());
            }
            JsonNode response=responses.get(id); if(response==null) continue;
            List<JsonNode> packs; try { packs=rows(response); } catch(RuntimeException incomplete) { continue; }
            boolean completeCounts=true;
            for(JsonNode pack:packs) {
                String packId=text(pack,"packNo");
                boolean scopeConflict=explicitMismatch(pack,"orderNo",id) || explicitMismatch(pack,"relNo",scope.saleNo());
                if(scopeConflict) fact(facts,Source.WMS,FindingCode.PACKAGE_SCOPE_INVALID,packId);
                if(scopeConflict || text(pack,"orderNo")==null || text(pack,"relNo")==null) { completeCounts=false; continue; }
                if(packId!=null && wmsIds.merge(packId,1,Integer::sum)>1) fact(facts,Source.WMS,FindingCode.PACKAGE_DUPLICATE,packId);
                localTimes(facts,Source.WMS,packId,pack,"gmtCreate","finishTime","sendTime");
                localTracking(facts,Source.WMS,packId,text(pack,"logisticNo"),wmsTracks);
                localLines(scope,facts,Source.WMS,packId,pack.path("packDetailList"),"skuId","unitName","packCount",null);
                if(text(pack,"orderNo")==null || text(pack,"relNo")==null || explicitMismatch(pack,"orderNo",id) || explicitMismatch(pack,"relNo",scope.saleNo()) || packId==null || wmsFrequency.getOrDefault(packId,0)!=1 || !pack.path("packDetailList").isArray()) { completeCounts=false; continue; }
                Map<String,Integer> lineFrequency=new HashMap<>();
                for(JsonNode line:pack.path("packDetailList")) { String sku=text(line,"skuId"),unit=text(line,"unitName"); if(sku!=null && unit!=null) lineFrequency.merge(sku+"\u0000"+unit+"\u0000"+Objects.toString(text(line,"batchNo"),""),1,Integer::sum); }
                for(JsonNode line:pack.path("packDetailList")) {
                    String sku=text(line,"skuId"),unit=text(line,"unitName"); JsonNode quantity=line.path("packCount");
                    if(!Objects.equals(packId,text(line,"packNo"))) { completeCounts=false; continue; }
                    if(sku!=null && unit!=null && lineFrequency.getOrDefault(sku+"\u0000"+unit+"\u0000"+Objects.toString(text(line,"batchNo"),""),0)!=1) { completeCounts=false; continue; }
                    var original=sku==null?null:scope.boxesBySku().get(sku);
                    if(original!=null && original.unit().equals(unit) && quantity.isIntegralNumber() && quantity.bigIntegerValue().signum()>0) { packedTotals.merge(sku,quantity.bigIntegerValue(),java.math.BigInteger::add); jobPacked.merge(sku,quantity.bigIntegerValue(),java.math.BigInteger::add); }
                    else completeCounts=false;
                }
            }
            for(var entry:jobPacked.entrySet()) if(jobOrdered.containsKey(entry.getKey()) && entry.getValue().compareTo(jobOrdered.get(entry.getKey()))>0) fact(facts,Source.WMS,FindingCode.PACKED_EXCEEDS_ORDER,null);
            if(completeCounts) for(var entry:jobActual.entrySet()) if(!entry.getValue().equals(jobPacked.getOrDefault(entry.getKey(),java.math.BigInteger.ZERO))) fact(facts,Source.WMS,FindingCode.JOB_ACTUAL_MISMATCH,null);
        }
        for(var entry:orderedTotals.entrySet()) if(entry.getValue().compareTo(java.math.BigInteger.valueOf(scope.boxesBySku().get(entry.getKey()).boxes()))>0) fact(facts,Source.WMS,FindingCode.JOB_ORDER_OVERCOUNT,null);
        for(var entry:packedTotals.entrySet()) if(entry.getValue().compareTo(java.math.BigInteger.valueOf(scope.boxesBySku().get(entry.getKey()).boxes()))>0) fact(facts,Source.WMS,FindingCode.SKU_OVERCOUNT,null);
        return facts;
    }
    private static void localOmsTotals(JackyunParcelReader.Scope scope,List<JsonNode> rows,List<SourceFinding> facts) {
        java.math.BigInteger total=java.math.BigInteger.ZERO;
        java.math.BigInteger maximum=scope.boxesBySku().values().stream().map(x->java.math.BigInteger.valueOf(x.boxes())).reduce(java.math.BigInteger.ZERO,java.math.BigInteger::add);
        Map<String,java.math.BigInteger> perSku=new HashMap<>(); Map<String,Integer> frequency=new HashMap<>();
        for(JsonNode row:rows) if(scope.saleNo().equals(text(row,"tradeNo"))) { String id=text(row,"packNo"); if(id!=null) frequency.merge(id,1,Integer::sum); }
        for(JsonNode row:rows) {
            if(!scope.saleNo().equals(text(row,"tradeNo"))) continue;
            String pack=text(row,"packNo"); if(pack==null || frequency.getOrDefault(pack,0)!=1) continue;
            JsonNode count=row.path("sellCount");
            if(count.isIntegralNumber() && count.bigIntegerValue().signum()<0) fact(facts,Source.OMS,FindingCode.QUANTITY_MISMATCH,pack);
            if(!count.isIntegralNumber() || count.bigIntegerValue().signum()<0) { fact(facts,Source.OMS,FindingCode.INVALID_RECORD,null); continue; }
            total=total.add(count.bigIntegerValue()); JsonNode details=row.path("packageDetailList");
            if(details.isArray()) {
                Map<String,java.math.BigInteger> local=new HashMap<>(); Set<String> duplicates=new HashSet<>();
                for(JsonNode line:details) {
                    String sku=text(line,"specId"),unit=text(line,"unit"); JsonNode amount=line.path("sellCount"); var original=sku==null?null:scope.boxesBySku().get(sku);
                    if(original==null || unit==null || !unit.equals(original.unit()) || !amount.isIntegralNumber() || amount.bigIntegerValue().signum()<=0) continue;
                    if(local.putIfAbsent(sku,amount.bigIntegerValue())!=null) duplicates.add(sku);
                }
                duplicates.forEach(local::remove); local.forEach((sku,amount)->perSku.merge(sku,amount,java.math.BigInteger::add));
            }
        }
        if(total.compareTo(maximum)>0 || perSku.entrySet().stream().anyMatch(e->e.getValue().compareTo(java.math.BigInteger.valueOf(scope.boxesBySku().get(e.getKey()).boxes()))>0)) fact(facts,Source.OMS,FindingCode.QUANTITY_OVERCOUNT,null);
    }
    private static boolean explicitMismatch(JsonNode row,String field,String expected) {
        String actual=text(row,field); return actual!=null && !actual.equals(expected);
    }
    private static void fact(List<SourceFinding> facts,Source source,FindingCode code,String reference) {
        SourceFinding item=new SourceFinding(source,code,reference); if(!facts.contains(item)) facts.add(item);
    }
    private static void localTimes(List<SourceFinding> facts,Source source,String id,JsonNode row,String... fields) {
        Instant previous=null;
        for(String field:fields) {
            JsonNode value=row.path(field); if(value.isMissingNode() || value.isNull()) continue;
            String text=text(row,field);
            if(text==null) { if(!value.isTextual()) fact(facts,source,FindingCode.CHRONOLOGY_INVALID,id); continue; }
            Instant current=instant(text);
            if(current==null || (previous!=null && previous.isAfter(current))) fact(facts,source,FindingCode.CHRONOLOGY_INVALID,id);
            if(current!=null) previous=current;
        }
    }
    private static void localTracking(List<SourceFinding> facts,Source source,String id,String tracking,Map<String,String> seen) {
        if(id==null || tracking==null || sentinel(tracking)) return;
        String previous=seen.putIfAbsent(tracking.toLowerCase(Locale.ROOT),id);
        if(previous!=null && !previous.equals(id)) { fact(facts,source,FindingCode.TRACKING_DUPLICATE,previous); fact(facts,source,FindingCode.TRACKING_DUPLICATE,id); }
    }
    private static void localLines(JackyunParcelReader.Scope scope,List<SourceFinding> facts,Source source,String pack,JsonNode details,String skuField,String unitField,String quantityField,JsonNode total) {
        if(!details.isArray() || details.isEmpty()) return;
        Set<String> seen=new HashSet<>(); java.math.BigInteger sum=java.math.BigInteger.ZERO; boolean complete=true;
        for(JsonNode line:details) {
            String sku=text(line,skuField),unit=text(line,unitField); JsonNode quantity=line.path(quantityField);
            if(source==Source.WMS && pack!=null && explicitMismatch(line,"packNo",pack)) fact(facts,source,FindingCode.PACKAGE_SCOPE_INVALID,pack);
            if(quantity.isIntegralNumber() && quantity.bigIntegerValue().signum()<0) fact(facts,source,FindingCode.QUANTITY_MISMATCH,pack);
            var original=sku==null?null:scope.boxesBySku().get(sku);
            if(sku!=null && (original==null || (unit!=null && !unit.equals(original.unit()))
                    || source==Source.WMS && original!=null && (explicitMismatch(line,"goodsNo",original.goodsNo()) || explicitMismatch(line,"skuBarcode",original.barcode()) || explicitMismatch(line,"skuName",original.skuName())))) fact(facts,source,FindingCode.PACKAGE_LINE_IDENTITY,pack);
            if(sku==null || unit==null || !quantity.isIntegralNumber() || quantity.bigIntegerValue().signum()<=0) { complete=false; continue; }
            String key=sku+"\u0000"+unit+(source==Source.WMS?"\u0000"+Objects.toString(text(line,"batchNo"),""):"");
            if(!seen.add(key)) fact(facts,source,FindingCode.PACKAGE_LINE_DUPLICATE,pack);
            sum=sum.add(quantity.bigIntegerValue());
        }
        if(source==Source.OMS && complete && total!=null && total.isIntegralNumber() && total.bigIntegerValue().signum()>=0 && !sum.equals(total.bigIntegerValue())) fact(facts,source,FindingCode.QUANTITY_MISMATCH,pack);
    }
    private static boolean benignGlobal(String issue) {
        return issue.equals("OMS and WMS package sets differ") || issue.equals("missing WMS response")
                || issue.equals("unexpected or missing WMS response") || issue.equals("authorized job missing")
                || issue.equals("original boxes not fully accounted for") || issue.equals("job completion unproven")
                || issue.equals("job package count mismatch") || issue.equals("missing or invalid job package count")
                || issue.equals("missing or invalid job status") || issue.equals("verified empty prepack omitted");
    }
    private static boolean emptyPrepack(JsonNode a, JsonNode b) {
        if (a == null || b == null || !a.has("mainPostid") || !b.has("logisticNo") || !a.has("consignTime")
                || !b.has("finishTime") || !a.has("goodsList") || !a.has("packageDetailList")
                || !(a.path("goodsList").isNull() || a.path("goodsList").isTextual() && a.path("goodsList").asText().isBlank())
                || !(a.path("packageDetailList").isNull() || a.path("packageDetailList").isArray() && a.path("packageDetailList").isEmpty())
                || !exactInt(a.path("sellCount"), 0)
                || text(a, "mainPostid") != null || text(b, "logisticNo") != null || text(a, "consignTime") != null
                || text(b, "finishTime") != null || text(a, "sendTime") != null || text(b, "sendTime") != null
                || !empty(a.path("goodsList")) || !empty(a.path("packageDetailList"))
                || (!a.path("breedCount").isMissingNode() && !a.path("breedCount").isNull() && !exactInt(a.path("breedCount"), 0))
                || !b.path("packDetailList").isArray() || !b.path("packDetailList").isEmpty()) return false;
        String carrier = text(a, "logisticName"); return carrier != null && carrier.equals(text(b, "logisticName"));
    }
    private static boolean sentinel(String value) { return value != null && Set.of("null", "undefined", "none", "-", "0").contains(value.toLowerCase(Locale.ROOT)); }
    private static boolean sameAmounts(Map<String, BigDecimal> a, Map<String, BigDecimal> b) {
        return a.keySet().equals(b.keySet()) && a.entrySet().stream().allMatch(e -> e.getValue().compareTo(b.get(e.getKey())) == 0);
    }
    static Instant instant(String value) {
        if (value == null) return null;
        try {
            if (value.matches("[0-9]{13}")) return Instant.ofEpochMilli(Long.parseLong(value));
            return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT))
                    .atZone(ZoneId.of("Asia/Shanghai")).toInstant();
        } catch (RuntimeException e) { return null; }
    }
    private void add(Map<String, JsonNode> target, JsonNode row, String source) {
        String id = text(row, "packNo");
        if (id == null) issue(Status.PARTIAL, "missing " + source + " packNo");
        else if (target.putIfAbsent(id, row) != null) issue(Status.AMBIGUOUS, "duplicate " + source + " packNo");
    }
}
