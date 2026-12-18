package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import java.util.Set;

/** Isolated test-company native sale protocol. This class has no persistence or network configuration. */
public final class JackyunSaleClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WAREHOUSE = "CF0002W261201";
    private static final String GOODS = "CFH5G261127AE47";
    private static final String SHOP_ID = "2625123664451371264";
    private static final String SHOP_NAME = "可可闪电0002流程联调";
    private static final String WAREHOUSE_ID = "2625123451488633856";
    private static final String GOODS_ID = "2622093239546479488";
    private static final String BARCODE = "CFH5B261127AE47SKU";
    private static final String SKU = "2622093239546479489";
    private static final String GOODS2 = "CFH5NG261202A", GOODS_ID2 = "2625770019719971840", SKU2 = "2625770019728360448", BARCODE2 = "CFH5NG261202AB1";
    private static final String LOGISTIC_CODE = "CFWH261202T1", LOGISTIC_NAME = "可可闪电0002合成联调勿承运";
    private record Mapping(String goodsId, String goodsNo, String barcode, String spec) { }
    private static final Map<String, Mapping> MAPPINGS = Map.ofEntries(
        Map.entry(SKU, new Mapping(GOODS_ID, GOODS, BARCODE, "接口测试规格")),
        Map.entry(SKU2, new Mapping(GOODS_ID2, GOODS2, BARCODE2, "米白色 2只/盒")),
        Map.entry("2629054047417533953", new Mapping("2629054047417533952", "CFMT261207A", "CFMT261207AB", "12 月 7 日分包 A 盒")),
        Map.entry("2629054047417533955", new Mapping("2629054047417533954", "CFMT261207B", "CFMT261207BB", "12 月 7 日分包 B 盒")),
        Map.entry("2629076637729162753", new Mapping("2629076637729162752", "CFMT261207D", "CFMT261207DB", "12 月 7 日分包接续 D 盒")),
        Map.entry("2629076637729162755", new Mapping("2629076637729162754", "CFMT261207E", "CFMT261207EB", "12 月 7 日分包接续 E 盒")),
        Map.entry("2635585826081146369", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB01", "雾茶棕 0度")),
        Map.entry("2635585826081146371", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB02", "雾茶棕 100度")),
        Map.entry("2635585826089534976", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB03", "雾茶棕 125度")),
        Map.entry("2635585826089534978", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB04", "雾茶棕 150度")),
        Map.entry("2635585826089534980", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB05", "雾茶棕 200度")),
        Map.entry("2635585826089534982", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB06", "星河灰 0度")),
        Map.entry("2635585826089534984", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB07", "星河灰 100度")),
        Map.entry("2635585826089534986", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB08", "星河灰 125度")),
        Map.entry("2635585826089534988", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB09", "星河灰 150度")),
        Map.entry("2635585826089534990", new Mapping("2635585826081146368", "CFLENS261216A", "CFLENS261216AB10", "星河灰 200度")));
    private static final String FIELDS = "tradeNo,tradeId,onlineTradeNo,shopId,warehouseId,tradeStatus,logisticType,logisticName,mainPostid,payStatus,receivedTotal,payment,totalFee,receivedPostFee,chargeCurrencyCode,chargeType,customerAccount,goodsDetail.sourceTradeNo,goodsDetail.sourceSubtradeNo,goodsDetail.goodsNo,goodsDetail.goodsId,goodsDetail.specId,goodsDetail.sellCount,goodsDetail.sellPrice,goodsDetail.sellTotal,goodsDetail.unit,goodsDetail.inventoryWarehouseId";

    @FunctionalInterface public interface Transport { JsonNode call(String method, ObjectNode body) throws IOException; }
    /** Atomic durable claim. CREATE must reserve source and SKU scope; CANCEL must prove no payable WeChat request;
     * AUDIT and REAUDIT must prove trusted same-order payment and continuing eligibility. A claim is never reset
     * after dispatch uncertainty. Implementations must serialize cross-process operations for this order. */
    @FunctionalInterface public interface Claims { boolean claim(Action action, Order order, List<Stock> baseline, String tradeNo, String tradeId) throws IOException; }
    public enum Action { CREATE, CANCEL, AUDIT, REAUDIT }
    public enum Receipt { ACKNOWLEDGED_RECONCILE_ORIGINAL }
    public enum WriteOutcome { REJECTED, UNCERTAIN }
    /** Never contains raw upstream messages. Even REJECTED must be reconciled using the original. */
    public static final class WriteFailure extends IOException {
        private final Action action;
        private final WriteOutcome outcome;
        private WriteFailure(Action action, WriteOutcome outcome) { super("WRITE_" + outcome + "_RECONCILE_ORIGINAL"); this.action = action; this.outcome = outcome; }
        public Action action() { return action; }
        public WriteOutcome outcome() { return outcome; }
    }
    public enum State { ABSENT, HELD, PARTIAL, RELEASED, REVIEWED, SUBMITTED, WAREHOUSE_CONFIRMED, UNKNOWN }
    public record StockDelta(String skuId, long locked) { }
    public record Result(State state, String tradeNo, String tradeId, String diagnostic, List<StockDelta> deltas) {
        public Result(State state, String tradeNo, String tradeId, String diagnostic) { this(state,tradeNo,tradeId,diagnostic,null); }
    }
    public record WarehouseEvidence(Result result, String jobNo) { }
    /** These status meanings must be verified for the specific test account before use. */
    public record Statuses(int pending, int reviewed, int submitted, int cancelled, int wmsPending) {
        public Statuses {
            if (Set.of(pending, reviewed, submitted, cancelled).size() != 4) throw new IllegalArgumentException("status dictionary");
        }
    }
    public record Line(String sourceLine, String goodsId, String skuId, String goodsNo, String barcode,
                       String specName, String unit, long quantity, long unitFen) {
        public Line {
            Mapping mapping = MAPPINGS.get(skuId);
            if (sourceLine == null || !sourceLine.matches("[0-9a-f]{32}") || mapping == null
                    || !mapping.goodsNo().equals(goodsNo) || !mapping.goodsId().equals(goodsId)
                    || !mapping.barcode().equals(barcode) || !mapping.spec().equals(specName)
                    || !"盒".equals(unit) || quantity <= 0 || unitFen < 0) throw new IllegalArgumentException("line scope");
            Math.multiplyExact(quantity, unitFen);
        }
    }
    public record Order(String source, String shopId, String shopName, String warehouseId, String buyerAccount,
                        String buyerName, String receiverName, String mobile, String address, int logisticType,
                        long freightFen, List<Line> lines, String channelBinding) {
        public Order(String source, String shopId, String shopName, String warehouseId, String buyerAccount, String buyerName, String receiverName, String mobile, String address, int logisticType, long freightFen, List<Line> lines) {
            this(source,shopId,shopName,warehouseId,buyerAccount,buyerName,receiverName,mobile,address,logisticType,freightFen,lines,null);
        }
        public Order localIdentity() { return new Order(source,shopId,shopName,warehouseId,buyerAccount,buyerName,receiverName,mobile,address,logisticType,freightFen,lines,null); }
        Order bind(String binding) { return new Order(source,shopId,shopName,warehouseId,buyerAccount,buyerName,receiverName,mobile,address,logisticType,freightFen,lines,binding); }
        public Order {
            if (source == null || !source.matches("[1-9][0-9]{0,18}") || !identifier(shopId)
                    || !SHOP_ID.equals(shopId) || !SHOP_NAME.equals(shopName) || !WAREHOUSE_ID.equals(warehouseId) || blank(buyerAccount) || blank(buyerName)
                    || blank(receiverName) || blank(mobile) || blank(address) || logisticType != 6 || freightFen < 0
                    || lines == null || lines.isEmpty() || lines.size() > MAPPINGS.size() || (channelBinding != null && !channelBinding.matches("[0-9a-f]{64}"))) throw new IllegalArgumentException("order scope");
            lines = List.copyOf(lines);
            Set<String> skus = new HashSet<>(), sources = new HashSet<>();
            long total = freightFen;
            for (Line line : lines) {
                if (!skus.add(line.skuId()) || !sources.add(line.sourceLine())) throw new IllegalArgumentException("duplicate line");
                total = Math.addExact(total, Math.multiplyExact(line.quantity(), line.unitFen()));
            }
        }
        public long goodsFen() { long sum = 0; for (Line line : lines) sum = Math.addExact(sum, Math.multiplyExact(line.quantity(), line.unitFen())); return sum; }
        public long totalFen() { return Math.addExact(goodsFen(), freightFen); }
    }
    /** Persist exact baseline and exclusive synthetic SKU scope before any create attempt. */
    public record Stock(String skuId, String rowId, long current, long available, long locked, Long reserved) {
        public Stock(String skuId, String rowId, long current, long available, long locked) { this(skuId,rowId,current,available,locked,0L); }
        public Stock {
            if (reserved == null && !SKU.equals(skuId)) reserved = 0L;
            if (!MAPPINGS.containsKey(skuId) || !identifier(rowId) || current < 0 || available < 0 || locked < 0
                    || available > current || current - available != locked || (reserved != null && reserved < 0)) throw new IllegalArgumentException("stock baseline");
        }
    }
    private final Transport transport;
    private final Statuses statuses;
    private final Claims claims;
    private final ChannelIdentity channel;
    JackyunSaleClient(Transport transport, Statuses statuses, Claims claims) {
        this(transport,statuses,claims,ChannelIdentity.absent());
    }
    JackyunSaleClient(Transport transport, Statuses statuses, Claims claims, ChannelIdentity channel) {
        this.transport = Objects.requireNonNull(transport); this.statuses = Objects.requireNonNull(statuses); this.claims = Objects.requireNonNull(claims); this.channel=Objects.requireNonNull(channel);
    }

    /** Caller must durably serialize the synthetic SKU against all other changes while using this baseline. */
    List<Stock> baseline(Order order) throws IOException { List<Stock> out = new ArrayList<>(); for (Line line : order.lines()) out.add(stock(order, line)); return List.copyOf(out); }

    /** Read both independent source count and first page; absence is never inferred from a failed read. */
    Result findAbsent(Order order) throws IOException {
        int count = count(order.source());
        List<JsonNode> rows = page(true, order.source());
        if (count == 0 && rows.isEmpty()) return new Result(State.ABSENT, null, null, "ABSENT");
        return unknown("SOURCE_ALREADY_EXISTS_OR_AMBIGUOUS", null, null);
    }

    /**
     * Invoke only after a durable, one-shot create claim and immutable order/baseline were committed.
     * An IOException or malformed response means the write may have happened: inspect, never retry.
     */
    Receipt createOnce(Order order, List<Stock> baseline) throws IOException {
        if (!channel.verifies(order)) throw new IOException("CHANNEL_BINDING_UNRESOLVED");
        channel.account(order);
        JsonNode channelSnapshot = validateScope();
        if (channel.method(order) == 2) validateChannelMethod(channelSnapshot, 2);
        if (findAbsent(order).state() != State.ABSENT) throw new IOException("SOURCE_ALREADY_EXISTS_OR_AMBIGUOUS");
        if (baseline == null || !baseline(order).equals(baseline)) throw new IOException("BASELINE_CHANGED_OR_INSUFFICIENT");
        for (int i = 0; i < baseline.size(); i++) if (baseline.get(i).available() < order.lines().get(i).quantity()) throw new IOException("BASELINE_CHANGED_OR_INSUFFICIENT");
        if (order.logisticType() == 6) validateLogistic();
        if (!claims.claim(Action.CREATE, order, baseline, null, null)) throw new IOException("CREATE_CLAIM_DENIED");
        ObjectNode sale = JSON.createObjectNode().put("onlineTradeNo", order.source()).put("shopName", order.shopName())
                .put("warehouseCode", WAREHOUSE).put("tradeType", 1).put("logisticType", order.logisticType())
                .put("payStatus", 0).put("payment", money(order.totalFen())).put("totalFee", money(order.goodsFen()))
                .put("receivedPostFee", money(order.freightFen())).put("receivedTotal", BigDecimal.ZERO)
                .put("chargeType", channel.method(order)).put("chargeCurrency", "CNY").put("customerName", channel.name(order))
                .put("customerAccount", channel.account(order)).put("receiverName", order.receiverName())
                .put("mobile", order.mobile()).put("address", order.address());
        if (order.logisticType() == 6) sale.put("logisticName", LOGISTIC_NAME).put("mainPostid", "CFTEST-" + order.source());
        ArrayNode lines = sale.putArray("tradeOrderDetails");
        for (Line line : order.lines()) lines.addObject().put("sourceTradeNo", order.source())
                .put("sourceSubtradeNo", line.sourceLine()).put("goodsNo", line.goodsNo())
                .put("specName", line.specName()).put("barcode", line.barcode()).put("unit", line.unit())
                .put("sellCount", line.quantity()).put("sellPrice", money(line.unitFen()))
                .put("sellTotal", money(Math.multiplyExact(line.quantity(), line.unitFen())));
        return write(Action.CREATE, "oms.trade.ordercreate", JSON.createObjectNode().set("tradeOrder", sale));
    }

    /** Only valid with a persisted exclusive synthetic stock baseline and no concurrent stock changes. */
    Result inspect(Order order, List<Stock> baseline, String expectedTradeNo, String expectedTradeId) throws IOException {
        validateScope();
        if (count(order.source()) != 1) return unknown("SOURCE_COUNT", expectedTradeNo, expectedTradeId);
        List<JsonNode> bySource = page(true, order.source());
        if (bySource.size() != 1) return unknown("SOURCE_PAGE", expectedTradeNo, expectedTradeId);
        JsonNode first = bySource.get(0);
        String trade = id(first.path("tradeNo")); String tradeId = id(first.path("tradeId"));
        if (!identifier(trade) || !identifier(tradeId) || !sameOrder(order, first) || (expectedTradeNo != null && !expectedTradeNo.equals(trade))
                || (expectedTradeId != null && !expectedTradeId.equals(tradeId))) return unknown("TRADE_IDENTITY", trade, tradeId);
        List<JsonNode> byTrade = page(false, trade);
        if (byTrade.size() != 1 || !sameOrder(order, first) || !sameOrder(order, byTrade.get(0))
                || !trade.equals(id(byTrade.get(0).path("tradeNo"))) || !tradeId.equals(id(byTrade.get(0).path("tradeId")))
                || !first.path("tradeStatus").equals(byTrade.get(0).path("tradeStatus"))
                || !first.path("payStatus").equals(byTrade.get(0).path("payStatus"))) return unknown("ORDER_OR_LINES_MISMATCH", trade, tradeId);
        int status = integer(first.path("tradeStatus"));
        if (baseline == null || baseline.size() != order.lines().size()) return unknown("BASELINE_MISMATCH", trade, tradeId);
        boolean held = true, released = true, partial = false;
        List<StockDelta> deltas = new ArrayList<>();
        for (int i = 0; i < order.lines().size(); i++) {
            Line line = order.lines().get(i); Stock before = baseline.get(i), now = stock(order, line); long qty = line.quantity();
            if (!line.skuId().equals(before.skuId()) || !before.rowId().equals(now.rowId()) || before.current() != now.current()
                    || before.reserved() == null || !before.reserved().equals(now.reserved())
                    || now.available() > before.available() || now.locked() < before.locked()
                    || before.available() - now.available() != now.locked() - before.locked()
                    || before.available() - now.available() > qty) return unknown("STATUS_OR_STOCK_MISMATCH", trade, tradeId);
            long delta = before.available() - now.available();
            deltas.add(new StockDelta(line.skuId(),delta));
            held &= delta == qty; released &= delta == 0; partial |= delta > 0;
        }
        partial &= !held;
        if (status == statuses.pending() && held) return new Result(State.HELD, trade, tradeId, "SYNTHETIC_EXCLUSIVE_DELTA");
        if (status == statuses.pending() && partial) return new Result(State.PARTIAL, trade, tradeId, "SYNTHETIC_PARTIAL_DELTA", List.copyOf(deltas));
        if (status == statuses.cancelled() && released) return new Result(State.RELEASED, trade, tradeId, "CANCEL_AND_SYNTHETIC_RELEASE_READBACK");
        if (status == statuses.reviewed() && held) return new Result(State.REVIEWED, trade, tradeId, "REVIEWED_READBACK");
        if (status == statuses.submitted() && held) return new Result(State.SUBMITTED, trade, tradeId, "SALE_SUBMITTED_WMS_UNCONFIRMED");
        return unknown("STATUS_OR_STOCK_MISMATCH", trade, tradeId);
    }

    /** Caller commits a one-shot cancellation claim and proves WeChat cannot still charge first. */
    Receipt cancelOnce(Order order, List<Stock> baseline, String tradeNo, String tradeId) throws IOException {
        if (!identifier(tradeNo) || !identifier(tradeId)) throw new IOException("TRADE_IDENTITY_REQUIRED");
        State state = inspect(order, baseline, tradeNo, tradeId).state();
        if (state != State.HELD && state != State.PARTIAL) throw new IOException("NOT_HELD_OR_PARTIAL");
        if (!claims.claim(Action.CANCEL, order, baseline, tradeNo, tradeId)) throw new IOException("CANCEL_CLAIM_DENIED");
        return write(Action.CANCEL, "oms.trade.ordercancel", JSON.createObjectNode().put("tradeNos", tradeNo)
                .put("cancelReason", "CocoFlash sandbox order closed"));
    }
    /** Caller commits trusted same-order payment and a one-shot audit claim before invoking. */
    Receipt auditOnce(Order order, List<Stock> baseline, String tradeNo, String tradeId) throws IOException {
        if (!identifier(tradeNo) || !identifier(tradeId)) throw new IOException("TRADE_IDENTITY_REQUIRED");
        if (inspect(order, baseline, tradeNo, tradeId).state() != State.HELD) throw new IOException("NOT_HELD");
        if (!claims.claim(Action.AUDIT, order, baseline, tradeNo, tradeId)) throw new IOException("AUDIT_CLAIM_DENIED");
        ObjectNode request = JSON.createObjectNode().put("operator", "CocoFlash sandbox");
        request.putArray("tradeNos").add(tradeNo);
        return write(Action.AUDIT, "oms.trade.audit.pass", request);
    }
    /** Caller commits a one-shot re-audit claim before invoking; submission needs separate WMS confirmation. */
    Receipt reauditOnce(Order order, List<Stock> baseline, String tradeNo, String tradeId) throws IOException {
        if (!identifier(tradeNo) || !identifier(tradeId)) throw new IOException("TRADE_IDENTITY_REQUIRED");
        if (inspect(order, baseline, tradeNo, tradeId).state() != State.REVIEWED) throw new IOException("NOT_REVIEWED");
        if (!claims.claim(Action.REAUDIT, order, baseline, tradeNo, tradeId)) throw new IOException("REAUDIT_CLAIM_DENIED");
        return write(Action.REAUDIT, "oms.trade.order.reAudit", JSON.createObjectNode().put("tradeNos", tradeNo).put("operator", "CocoFlash sandbox"));
    }

    /** Separate WMS readback; a submitted sale alone never confirms warehouse acceptance. */
    WarehouseEvidence confirmWarehouse(Order order, List<Stock> baseline, String tradeNo, String tradeId) throws IOException {
        if (!identifier(tradeNo) || !identifier(tradeId)) return new WarehouseEvidence(unknown("TRADE_IDENTITY_REQUIRED", tradeNo, tradeId), null);
        Result sale = inspect(order, baseline, tradeNo, tradeId);
        if (sale.state() != State.SUBMITTED) return new WarehouseEvidence(sale, null);
        JsonNode result = result(transport.call("wms.order.query-info", JSON.createObjectNode().put("erpOrderNo", tradeNo)));
        JsonNode rows = result.path("data");
        if (!rows.isArray() || rows.size() != 1 || !complete(result, 1) || !pagePosition(result, 0)) return new WarehouseEvidence(unknown("WMS_PAGE", tradeNo, tradeId), null);
        JsonNode row = rows.get(0), details = row.path("goodsDetail");
        if (!tradeNo.equals(id(row.path("erporderNo"))) || !order.source().equals(id(row.path("platOrderNo")))
                || !order.shopId().equals(id(row.path("shopId"))) || !order.warehouseId().equals(id(row.path("warehouseId")))
                || !identifier(id(row.path("orderNo"))) || integer(row.path("orderStatus")) != statuses.wmsPending()
                || !consistentWmsName(row, statuses.wmsPending())
                || !row.has("finishTime") || !row.path("finishTime").isNull() || !row.has("sendTime") || !row.path("sendTime").isNull() || !details.isArray() || details.size() != order.lines().size())
            return new WarehouseEvidence(unknown("WMS_IDENTITY_OR_STATUS", tradeNo, tradeId), null);
        Map<String, Line> expected = new HashMap<>(); for (Line line : order.lines()) expected.put(line.skuId(), line);
        for (JsonNode d : details) {
            Line line = expected.remove(id(d.path("skuId")));
            if (line == null || !line.goodsNo().equals(text(d.path("goodsNo"))) || !line.barcode().equals(text(d.path("skuBarcode")))
                    || !line.unit().equals(text(d.path("unit"))) || !decimalEquals(d.path("sellCount"), BigDecimal.valueOf(line.quantity()))
                    || !d.has("actualCount") || !(d.path("actualCount").isNull() || decimalEquals(d.path("actualCount"), BigDecimal.ZERO))) return new WarehouseEvidence(unknown("WMS_LINES", tradeNo, tradeId), null);
        }
        return new WarehouseEvidence(new Result(State.WAREHOUSE_CONFIRMED, tradeNo, tradeId, "SYNTHETIC_WMS_READBACK"), id(row.path("orderNo")));
    }
    private static boolean consistentWmsName(JsonNode row, int status) {
        if (!row.has("orderStatusName")) return true;
        String expected = Map.of(0, "待作业", 1, "待配货", 3, "待验货", 4, "待打包", 5, "待称重", 6, "待分拨", 7, "已完成", 8, "已取消").get(status);
        return expected != null && expected.equals(text(row.path("orderStatusName")));
    }
    private static boolean complete(JsonNode node, int rows) { return complete(node, rows, rows, false); }
    private static boolean complete(JsonNode node, int rows, int totalExpected, boolean uncountedSales) {
        return complete(node, rows, totalExpected, uncountedSales, false);
    }
    private static boolean complete(JsonNode node, int rows, int totalExpected, boolean uncountedSales, boolean stockPointZero) {
        if (!node.isObject() || present(node.path("nextCursor")) || present(node.path("nextPage"))) return false;
        for (String key : List.of("noPrivilegeItem", "desensitizationItem")) {
            JsonNode value = node.path(key);
            if (!value.isMissingNode() && !value.isNull() && !(value.isArray() && value.isEmpty())) return false;
        }
        JsonNode handler = node.path("handlerInfo");
        if (!handler.isMissingNode() && !handler.isNull()) return false;
        JsonNode more = node.path("hasMore");
        if (!more.isMissingNode() && !more.isNull() && (!more.isBoolean() || more.booleanValue())) return false;
        JsonNode scroll = node.path("scrollId");
        if (!scroll.isMissingNode() && !scroll.isNull() && (!scroll.isTextual() || !scroll.textValue().isBlank())) return false;
        for (String key : List.of("totalResults", "totalRecords")) {
            JsonNode value = node.path(key);
            if (!value.isMissingNode() && !value.isNull() && (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() != totalExpected)) return false;
        }
        // The observed point-read pageInfo uses total=0 for one row; it is not a reliable count.
        JsonNode total = node.path("total");
        if (!total.isMissingNode() && !total.isNull() && (!total.isIntegralNumber() || !total.canConvertToInt() || (total.intValue() != totalExpected && !(stockPointZero && total.intValue() == 0) && !(uncountedSales && total.intValue() == -1)))) return false;
        JsonNode pageIndex = node.path("pageIndex"), offset = node.path("offset"), size = node.path("pageSize");
        for (JsonNode value : List.of(pageIndex, offset))
            if (!value.isMissingNode() && !value.isNull() && (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0)) return false;
        if (!size.isMissingNode() && !size.isNull() && (!size.isIntegralNumber() || !size.canConvertToInt() || size.intValue() <= 0 || size.intValue() < rows)) return false;
        if (pageIndex.isIntegralNumber() && offset.isIntegralNumber() && size.isIntegralNumber()
                && (long) pageIndex.intValue() * size.intValue() != offset.intValue()) return false;
        JsonNode page = node.path("pageInfo");
        return page.isMissingNode() || page.isNull() || page.isObject() && complete(page, rows, totalExpected, uncountedSales, stockPointZero);
    }
    private static boolean pagePosition(JsonNode node, int expected) {
        JsonNode index = node.path("pageIndex");
        if (!index.isMissingNode() && !index.isNull() && (!index.isIntegralNumber() || !index.canConvertToInt() || index.intValue() != expected)) return false;
        JsonNode offset = node.path("offset"), size = node.path("pageSize");
        if (!offset.isMissingNode() && !offset.isNull()) {
            if (!index.isIntegralNumber() || !offset.isIntegralNumber() || !offset.canConvertToLong() || !size.isIntegralNumber()
                    || !size.canConvertToInt() || size.intValue() <= 0 || offset.longValue() != (long) expected * size.intValue()) return false;
        }
        JsonNode page = node.path("pageInfo");
        return page.isMissingNode() || page.isNull() || page.isObject() && pagePosition(page, expected);
    }
    private static boolean present(JsonNode n) { return !n.isMissingNode() && !n.isNull() && (!n.isTextual() || !n.textValue().isBlank()); }

    private static boolean zeroFlag(JsonNode n) { return n.isIntegralNumber() && n.canConvertToInt() && n.intValue() == 0; }
    private JsonNode validateScope() throws IOException {
        ObjectNode warehouse = JSON.createObjectNode().put("code", WAREHOUSE).put("includeDeleteAndBlockup", "1").put("pageIndex", 0).put("pageSize", 2);
        JsonNode w = exactFirstAndEnd("erp.warehouse.get", warehouse, "warehouseInfo");
        if (!WAREHOUSE.equals(text(w.path("warehouseCode"))) || !WAREHOUSE_ID.equals(id(w.path("warehouseId")))
                || !"0002".equals(text(w.path("warehouseCompanyCode"))) || !"0001".equals(text(w.path("warehouseDepartCode")))
                || !zeroFlag(w.path("isBlockup")) || !zeroFlag(w.path("isDelete"))) throw new IOException("WAREHOUSE_SCOPE");
        return channelScope();
    }
    private void validateChannelMethod(JsonNode c, int expected) throws IOException {
        JsonNode value = c.path("chargeType");
        if (!(value.isIntegralNumber() && value.canConvertToInt() && value.intValue() == expected)
                && !(value.isTextual() && Integer.toString(expected).equals(value.textValue()))) throw new IOException("CHANNEL_METHOD_MISMATCH");
    }
    private JsonNode channelScope() throws IOException {
        ObjectNode channel = JSON.createObjectNode().put("code", "CF0002S261201").put("pageIndex", 0).put("pageSize", 2).put("isDelete", 0).put("isBlockup", 0);
        JsonNode c = exactFirstAndEnd("erp.sales.get", channel, "salesChannelInfo");
        if (!SHOP_ID.equals(id(c.path("channelId"))) || !"CF0002S261201".equals(text(c.path("channelCode")))
                || !SHOP_NAME.equals(text(c.path("channelName"))) || !WAREHOUSE.equals(text(c.path("warehouseCode")))
                || !"0002".equals(text(c.path("companyCode"))) || !"0001".equals(text(c.path("departCode")))
                || integer(c.path("channelType")) != 3
                || (c.hasNonNull("isBlockup") && !zeroFlag(c.path("isBlockup")))
                || (c.hasNonNull("isDelete") && !zeroFlag(c.path("isDelete")))) throw new IOException("CHANNEL_SCOPE");
        return c;
    }
    private JsonNode exactFirstAndEnd(String method, ObjectNode request, String key) throws IOException {
        boolean uncountedSales = "erp.sales.get".equals(method);
        boolean stockPointZero = "erp.stockquantity.get".equals(method);
        JsonNode firstEnvelope = transport.call(method, request);
        JsonNode first = result(firstEnvelope); JsonNode data = first.path("data"), rows = data.path(key);
        if (!successful(data) || !rows.isArray() || rows.size() != 1 || !complete(first, 1, 1, uncountedSales, stockPointZero) || !complete(data, 1, 1, uncountedSales, stockPointZero) || !pagePosition(first, 0) || !pagePosition(data, 0)) throw new IOException("SCOPE_PAGE");
        ObjectNode tailRequest = request.deepCopy();
        if (request.path("pageIndex").isTextual()) tailRequest.put("pageIndex", "1"); else tailRequest.put("pageIndex", 1);
        JsonNode tailEnvelope = transport.call(method, tailRequest);
        JsonNode tail = result(tailEnvelope, 1); JsonNode tailData = tail.path("data"), tailRows = tailData.path(key);
        if (!compatibleSizes(firstEnvelope, tailEnvelope) || !successful(tailData) || !tailRows.isArray() || !tailRows.isEmpty() || !complete(tail, 0, 1, uncountedSales, stockPointZero) || !complete(tailData, 0, 1, uncountedSales, stockPointZero) || !pagePosition(tail, 1) || !pagePosition(tailData, 1)) throw new IOException("SCOPE_TAIL");
        return rows.get(0);
    }
    private Receipt write(Action action, String method, ObjectNode body) throws WriteFailure {
        JsonNode reply;
        try { reply = transport.call(method, body); } catch (IOException | RuntimeException ex) { throw new WriteFailure(action, WriteOutcome.UNCERTAIN); }
        JsonNode r;
        try { r = result(reply); } catch (IOException ex) { throw new WriteFailure(action, WriteOutcome.UNCERTAIN); }
        JsonNode data = r.path("data");
        if (!data.isObject() || !complete(r, 0) || !complete(data, 0)) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        JsonNode success = data.path(action == Action.CANCEL ? "succees" : "success");
        JsonNode failed = data.path("failedResults");
        if (data.has("success") && data.has("succees") && !data.path("success").equals(data.path("succees"))) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        if (data.has("error") || data.has("errors")) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        for (String flag : List.of("success", "succees")) {
            JsonNode value = data.path(flag);
            if (!value.isMissingNode() && !value.isBoolean()) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
            if (value.isBoolean() && !value.booleanValue()) throw new WriteFailure(action, WriteOutcome.REJECTED);
        }
        if (!failed.isMissingNode() && !failed.isNull() && !failed.isArray()) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        if (failed.isArray() && !failed.isEmpty()) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        if (action == Action.CREATE && !identifier(id(data.path("tradeOrder").path("tradeNo")))) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        if (action == Action.CANCEL && (!success.isBoolean() || !success.booleanValue() || !failed.isArray())) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        if (action == Action.AUDIT && (!success.isBoolean() || !success.booleanValue())) throw new WriteFailure(action, WriteOutcome.UNCERTAIN);
        return Receipt.ACKNOWLEDGED_RECONCILE_ORIGINAL;
    }
    private void validateLogistic() throws IOException {
        JsonNode row = exactFirstAndEnd("erp.logistic.get", JSON.createObjectNode().put("code", LOGISTIC_CODE).put("pageIndex", "0").put("pageSize", "2"), "logisticInfo");
        if (!LOGISTIC_CODE.equals(text(row.path("logisticCode"))) || !LOGISTIC_NAME.equals(text(row.path("logisticName")))
                || !WAREHOUSE_ID.equals(id(row.path("warehouseId"))) || !"other".equals(text(row.path("expressCode")))
                || !row.has("interfaceId") || !row.path("interfaceId").isNull() || !row.has("interfaceName") || !row.path("interfaceName").isNull()
                || !row.has("printType") || !row.path("printType").isNull()
                || !zeroFlag(row.path("isBlockup")) || !row.has("isDelete") || !(row.path("isDelete").isNull() || zeroFlag(row.path("isDelete")))) throw new IOException("LOGISTIC_SCOPE");
    }
    private int count(String source) throws IOException {
        JsonNode response = result(transport.call("oms.trade.countget", JSON.createObjectNode().put("sourceTradeNos", source)));
        if (!complete(response, 0) || !pagePosition(response, 0)) throw new IOException("COUNT_PAGE");
        int value = integer(response.path("data"));
        if (value < 0) throw new IOException("COUNT_INVALID");
        return value;
    }
    private List<JsonNode> page(boolean source, String key) throws IOException {
        ObjectNode request = JSON.createObjectNode().put(source ? "sourceTradeNos" : "tradeNo", key)
                .put("scrollId", "").put("pageSize", 2).put("hasTotal", 1).put("fields", FIELDS);
        JsonNode response = result(transport.call("oms.trade.fullinfoget", request));
        JsonNode data = response.path("data");
        if (!pagePosition(response, 0) || !pagePosition(data, 0) || !successful(data) || !complete(response, data.path("trades").isArray() ? data.path("trades").size() : 0) || !complete(data, data.path("trades").isArray() ? data.path("trades").size() : 0) || !data.isObject()) throw new IOException("INVALID_SALE_PAGE");
        if (data.isEmpty()) return List.of();
        JsonNode rows = data.path("trades"), cursor = data.path("scrollId"), total = data.path("totalResults");
        if (!rows.isArray() || rows.size() > 1 || (!cursor.isMissingNode() && !cursor.isNull() && (!cursor.isTextual() || !cursor.textValue().isBlank()))
                || (!total.isMissingNode() && !total.isNull() && integer(total) != rows.size())) throw new IOException("INCOMPLETE_SALE_PAGE");
        return rows.isEmpty() ? List.of() : List.of(rows.get(0));
    }
    private Stock stock(Order order, Line line) throws IOException {
        ObjectNode request = JSON.createObjectNode().put("warehouseCode", WAREHOUSE).put("goodsNo", line.goodsNo())
                .put("skuBarcode", line.barcode()).put("pageIndex", 0).put("pageSize", 2).put("isChannelReserve", 1);
        JsonNode row = exactFirstAndEnd("erp.stockquantity.get", request, "goodsStockQuantity");
        if (!order.warehouseId().equals(id(row.path("warehouseId"))) || !WAREHOUSE.equals(text(row.path("warehouseCode")))
                || !line.goodsId().equals(id(row.path("goodsId"))) || !line.skuId().equals(id(row.path("skuId")))
                || !line.goodsNo().equals(text(row.path("goodsNo"))) || !line.barcode().equals(text(row.path("skuBarcode")))
                || !line.unit().equals(text(row.path("unitName")))) throw new IOException("STOCK_IDENTITY");
        if (!row.has("reserveQuantity") || (SKU.equals(line.skuId()) && !row.hasNonNull("reserveQuantity"))) throw new IOException("RESERVED_STOCK_UNKNOWN");
        long reserved;
        try { reserved = row.hasNonNull("reserveQuantity") ? whole(row.path("reserveQuantity")) : 0L; } catch (Exception e) { throw new IOException("RESERVED_STOCK_UNKNOWN", e); }
        if (!SKU.equals(line.skuId()) && reserved != 0) throw new IOException("RESERVED_STOCK_UNKNOWN");
        try { return new Stock(line.skuId(), id(row.path("quantityId")), whole(row.path("currentQuantity")), whole(row.path("useQuantity")), whole(row.path("lockedQuantity")), reserved); }
        catch (RuntimeException ex) { throw new IOException("STOCK_QUANTITY", ex); }
    }
    private boolean sameOrder(Order o, JsonNode n) throws IOException {
        JsonNode d = n.path("goodsDetail");
        if (!d.isArray() || d.size() != o.lines().size()) return false;
        if (!(o.source().equals(id(n.path("onlineTradeNo"))) && o.shopId().equals(id(n.path("shopId")))
                && o.warehouseId().equals(id(n.path("warehouseId"))) && channel.account(o).equals(text(n.path("customerAccount")))
                && integer(n.path("logisticType")) == o.logisticType()
                && (o.logisticType() != 6 || (LOGISTIC_NAME.equals(text(n.path("logisticName"))) && ("CFTEST-" + o.source()).equals(text(n.path("mainPostid")))))
                && integer(n.path("payStatus")) == 0 && integer(n.path("chargeType")) == channel.method(o)
                && decimalEquals(n.path("receivedTotal"), BigDecimal.ZERO) && decimalEquals(n.path("payment"), money(o.totalFen()))
                && decimalEquals(n.path("totalFee"), money(o.goodsFen())) && decimalEquals(n.path("receivedPostFee"), money(o.freightFen()))
                && "CNY".equals(text(n.path("chargeCurrencyCode"))))) return false;
        Map<String, Line> expected = new HashMap<>(); for (Line line : o.lines()) expected.put(line.skuId(), line);
        for (JsonNode item : d) {
            Line line = expected.remove(id(item.path("specId")));
            if (line == null || !o.source().equals(id(item.path("sourceTradeNo")))
                    || !line.sourceLine().equals(id(item.path("sourceSubtradeNo"))) || !line.goodsId().equals(id(item.path("goodsId")))
                    || !line.goodsNo().equals(text(item.path("goodsNo"))) || !o.warehouseId().equals(id(item.path("inventoryWarehouseId")))
                    || !line.unit().equals(text(item.path("unit"))) || !decimalEquals(item.path("sellCount"), BigDecimal.valueOf(line.quantity()))
                    || !decimalEquals(item.path("sellPrice"), money(line.unitFen()))
                    || !decimalEquals(item.path("sellTotal"), money(Math.multiplyExact(line.quantity(), line.unitFen())))) return false;
        }
        return expected.isEmpty();
    }
    private static boolean compatibleSizes(JsonNode... nodes) {
        Set<Integer> sizes = new HashSet<>();
        for (JsonNode node : nodes) collectSizes(node, sizes);
        return sizes.size() <= 1;
    }
    private static void collectSizes(JsonNode node, Set<Integer> sizes) {
        if (!node.isObject()) return;
        JsonNode size = node.path("pageSize");
        if (size.isIntegralNumber() && size.canConvertToInt()) sizes.add(size.intValue());
        for (String key : List.of("result", "data", "pageInfo")) collectSizes(node.path(key), sizes);
    }
    private static JsonNode result(JsonNode envelope) throws IOException { return result(envelope, 0); }
    private static JsonNode result(JsonNode envelope, int position) throws IOException {
        if (envelope == null || !envelope.isObject() || integer(envelope.path("code")) != 200 || !envelope.path("result").isObject()) throw new IOException("ERP_ENVELOPE");
        if (!pagePosition(envelope, position) || !compatibleSizes(envelope)) throw new IOException("ERP_PAGE_POSITION");
        if (!successful(envelope) || !successful(envelope.path("result"))) throw new IOException("ERP_UNSUCCESSFUL");
        if (!complete(envelope, envelope.path("result").path("data").isArray() ? envelope.path("result").path("data").size() : 0)) throw new IOException("ERP_ENVELOPE_PAGE");
        return envelope.path("result");
    }
    private static boolean successful(JsonNode node) {
        JsonNode value = node.path("success"), failed = node.path("failedResults");
        return (value.isMissingNode() || value.isBoolean() && value.booleanValue())
                && (failed.isMissingNode() || failed.isNull() || failed.isArray() && failed.isEmpty());
    }
    private static int integer(JsonNode n) throws IOException { if (!n.isIntegralNumber() || !n.canConvertToInt()) throw new IOException("INVALID_INTEGER"); return n.intValue(); }
    private static long whole(JsonNode n) { if (!n.isNumber()) throw new IllegalArgumentException(); return n.decimalValue().longValueExact(); }
    private static String text(JsonNode n) { return n.isTextual() ? n.textValue() : null; }
    private static String id(JsonNode n) { if (n.isTextual()) return n.textValue(); if (n.isIntegralNumber()) return n.bigIntegerValue().toString(); return null; }
    private static boolean identifier(String s) { return s != null && s.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"); }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static boolean decimalEquals(JsonNode n, BigDecimal v) { return n.isNumber() && n.decimalValue().compareTo(v) == 0; }
    private static BigDecimal money(long fen) { return BigDecimal.valueOf(fen, 2); }
    private static Result unknown(String why, String trade, String id) { return new Result(State.UNKNOWN, trade, id, why); }
}
