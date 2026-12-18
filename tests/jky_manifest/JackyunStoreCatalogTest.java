package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JackyunStoreCatalogTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WAREHOUSE = """
        {"warehouseId":"2625123451488633856","warehouseCode":"CF0002W261201","warehouseCompanyCode":"0002",
        "warehouseCompanyName":"技术测试用","warehouseDepartCode":"0001","isDelete":0,"isBlockup":0}
        """;
    private static final String GOODS = """
        {"goodsId":"2622093239546479488","goodsNo":"CFH5G261127AE47","goodsName":"sample",
        "skuId":"2622093239546479489","skuNo":"CFH5G261127AE47S","skuName":"接口测试规格",
        "skuBarcode":"CFH5B261127AE47SKU","unitName":"盒","goodsUnit":{"unitName":"盒","isBaseUnit":1},
        "isDelete":0,"isBlockup":0,"isStopSelling":0,"skuIsBlockup":0}
        """;
    private static final String STOCK = """
        {"warehouseId":"2625123451488633856","warehouseCode":"CF0002W261201","goodsId":"2622093239546479488",
        "goodsNo":"CFH5G261127AE47","skuId":"2622093239546479489","skuName":"接口测试规格",
        "unitName":"盒","quantityId":259411,"useQuantity":0}
        """;
    private static final String EXTRA_GOODS = GOODS.replace("2622093239546479488", "2625770019719971840")
            .replace("2622093239546479489", "2625770019728360448")
            .replace("CFH5G261127AE47S", "CFH5NG261202A01").replace("CFH5G261127AE47", "CFH5NG261202A")
            .replace("接口测试规格", "米白色 2只/盒").replace("CFH5B261127AE47SKU", "CFH5NG261202AB1");
    private static final String EXTRA_STOCK = STOCK.replace("2622093239546479488", "2625770019719971840")
            .replace("2622093239546479489", "2625770019728360448")
            .replace("CFH5G261127AE47", "CFH5NG261202A").replace("接口测试规格", "米白色 2只/盒")
            .replace("\"useQuantity\":0", "\"useQuantity\":4");
    private static String extraRow(String code, boolean stock) throws IOException {
        String[] data = switch (code) {
            case "CFMT261207A" -> new String[]{"2629054047417533952", "2629054047417533953", "12 月 7 日分包 A 盒", "CFMT261207AB"};
            case "CFMT261207B" -> new String[]{"2629054047417533954", "2629054047417533955", "12 月 7 日分包 B 盒", "CFMT261207BB"};
            case "CFMT261207D" -> new String[]{"2629076637729162752", "2629076637729162753", "12 月 7 日分包接续 D 盒", "CFMT261207DB"};
            case "CFMT261207E" -> new String[]{"2629076637729162754", "2629076637729162755", "12 月 7 日分包接续 E 盒", "CFMT261207EB"};
            default -> throw new IOException("unexpected fixture");
        };
        ObjectNode row = (ObjectNode) JSON.readTree(stock ? STOCK : GOODS);
        row.put("goodsId", data[0]).put("skuId", data[1]).put("goodsNo", code).put("skuName", data[2]);
        if (!stock) row.put("skuNo", code + "01").put("skuBarcode", data[3]);
        return JSON.writeValueAsString(row);
    }
    static class Fixture implements JackyunStoreCatalogSource.Transport {
        String warehouse = WAREHOUSE, goods = GOODS, stock = STOCK;
        boolean tailFails, secondTailFails, duplicate;
        String mutation = "";
        @Override public JsonNode call(String method, ObjectNode body) throws IOException {
            String key, row;
            boolean tail;
            switch (method) {
                case "erp.warehouse.get" -> { key = "warehouseInfo"; row = warehouse; tail = body.path("pageIndex").asInt() > 0; }
                case "erp.storage.goodslist" -> { key = "goods"; row = "CFH5NG261202A".equals(body.path("goodsNos").asText()) ? EXTRA_GOODS : goods; tail = !"0".equals(body.path("maxSkuId").asText()); }
                case "erp.stockquantity.get" -> { key = "goodsStockQuantity"; row = "CFH5NG261202A".equals(body.path("goodsNo").asText()) ? EXTRA_STOCK : stock; tail = body.path("pageIndex").asInt() > 0; }
                default -> throw new IOException();
            }
            if (method.equals("erp.storage.goodslist") && body.path("goodsNos").asText().startsWith("CFMT"))
                row = extraRow(body.path("goodsNos").asText(), false);
            if (method.equals("erp.stockquantity.get") && body.path("goodsNo").asText().startsWith("CFMT"))
                row = extraRow(body.path("goodsNo").asText(), true);
            if (body.path("goodsNos").asText().equals("CFLENS261216A") && method.equals("erp.storage.goodslist") && !tail) {
                var list = co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest.articles().stream().filter(a -> a.goodsCode().equals("CFLENS261216A")).sorted(java.util.Comparator.comparing(a -> new java.math.BigInteger(a.skuId()))).toList();
                java.util.List<String> lines = new java.util.ArrayList<>();
                for (var a : list) { ObjectNode x = (ObjectNode) JSON.readTree(GOODS); x.put("goodsId",a.goodsId()).put("goodsNo",a.goodsCode()).put("skuId",a.skuId()).put("skuNo",a.skuCode()).put("skuName",a.specification()).put("skuBarcode",a.barcode()); lines.add(JSON.writeValueAsString(x)); }
                if (mutation.equals("lens-missing")) lines.remove(0);
                if (mutation.equals("lens-wrong")) lines.set(0,lines.get(0).replace("雾茶棕", "错误"));
                if (mutation.equals("lens-id")) lines.set(0,lines.get(0).replace(list.get(0).skuId(),"123"));
                row = String.join(",",lines);
            }
            if (body.path("goodsNo").asText().equals("CFLENS261216A") && method.equals("erp.stockquantity.get") && !tail) {
                var a = co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest.articles().stream().filter(x -> x.goodsCode().equals("CFLENS261216A") && x.specification().equals(body.path("skuName").asText())).findFirst().orElseThrow();
                ObjectNode x=(ObjectNode) JSON.readTree(STOCK); x.put("goodsId",a.goodsId()).put("goodsNo",a.goodsCode()).put("skuId",a.skuId()).put("skuName",a.specification()).put("useQuantity",5); row=JSON.writeValueAsString(x);
            }
            if (tail && ((tailFails && method.equals("erp.warehouse.get")) || (secondTailFails
                    && method.equals("erp.storage.goodslist") && "CFH5NG261202A".equals(body.path("goodsNos").asText()))))
                throw new IOException("tail failed");
            if (mutation.equals("spoof-warehouse") && (method.equals("erp.warehouse.get") || method.equals("erp.stockquantity.get")) && !tail)
                row = row.replace("2625123451488633856", "991");
            if (mutation.equals("bad-barcode") && method.equals("erp.storage.goodslist") && !tail)
                row = row.replace("CFH5B261127AE47SKU", "WRONG");
            if (mutation.equals("late-stock") && method.equals("erp.stockquantity.get")
                    && "CFH5NG261202A".equals(body.path("goodsNo").asText()))
                throw new IOException("private vendor details");
            if (mutation.equals("goods-early") && method.equals("erp.storage.goodslist") && !tail)
                throw new IOException("private vendor details");
            if (tail) row = "";
            else if (duplicate && method.equals("erp.storage.goodslist")) row = row + "," + row;
            ObjectNode reply = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"data\":{\"" + key + "\":[" + row + "]}}}");
            if (mutation.equals("denied-tail") && tail && method.equals("erp.warehouse.get"))
                reply.put("subCode", "NO_PERMISSION").put("msg", "success private details");
            if (method.equals("erp.storage.goodslist") && "CFH5NG261202A".equals(body.path("goodsNos").asText()) && tail) {
                if (mutation.equals("goods-denied")) reply.put("subCode", "NO_PERMISSION").put("msg", "private vendor details");
                if (mutation.equals("goods-malformed")) reply.putArray("subCode").add("private vendor details");
            }
            ObjectNode result = (ObjectNode) reply.path("result");
            if (mutation.equals("has-more-tail") && tail && method.equals("erp.stockquantity.get"))
                result.putObject("pageInfo").put("hasMore", true).put("total", 1);
            if ((mutation.equals("limited-tail") && method.equals("erp.storage.goodslist")
                    || mutation.equals("limited-warehouse") && method.equals("erp.warehouse.get")
                    || mutation.equals("limited-stock") && method.equals("erp.stockquantity.get")) && tail)
                result.putArray("noPrivilegeItem").add("redacted");
            if (mutation.equals("contradictory-more") && !tail && method.equals("erp.storage.goodslist"))
                result.putObject("pageInfo").put("hasMore", true);
            if (mutation.equals("bad-page") && tail && method.equals("erp.warehouse.get"))
                result.putObject("pageInfo").put("pageIndex", 0).put("pageSize", 100).put("offset", 0).put("total", 1);
            if (mutation.equals("real-meta")) {
                int page = body.path("pageIndex").asInt(0);
                int total = method.equals("erp.stockquantity.get") ? 0 : method.equals("erp.storage.goodslist") && tail ? 0 : method.equals("erp.storage.goodslist") && body.path("goodsNos").asText().equals("CFLENS261216A") ? 10 : 1;
                result.putObject("pageInfo").put("pageIndex", page).put("pageSize", 100).put("offset", page * 100).put("total", total);
                result.putNull("noPrivilegeItem").putNull("desensitizationItem").putNull("handlerInfo");
            }
            if (mutation.startsWith("count-") && method.equals(switch (mutation) {
                case "count-warehouse" -> "erp.warehouse.get";
                case "count-goods" -> "erp.storage.goodslist";
                default -> "erp.stockquantity.get";
            })) result.putObject("pageInfo").put("total", tail ? (method.equals("erp.warehouse.get") ? 1 : 0) : 2);
            return reply;
        }
    }
    @Test void readStatusPairsAndMalformedMetadataFailClosed() throws Exception {
        String[] successes = {"{}", "{\"subCode\":null,\"msg\":null}",
                "{\"subCode\":\"\",\"msg\":\"\"}",
                "{\"subCode\":\"0030010042\",\"msg\":\"查询成功\"}",
                "{\"subCode\":\"0030000004\",\"msg\":\"操作成功\"}",
                "{\"subCode\":\"\",\"msg\":\"操作成功\"}",
                "{\"subCode\":\"1000000000\",\"msg\":\"success\"}"};
        for (String fields : successes) {
            ObjectNode reply = (ObjectNode) JSON.readTree(fields); reply.put("code", 200);
            assertDoesNotThrow(() -> JackyunGateway.validateReadStatus(reply));
        }
        for (String fields : new String[]{"{\"subCode\":\"NO_PERMISSION\",\"msg\":\"success\"}",
                "{\"subCode\":true}", "{\"msg\":\"private details\"}", "{\"subCode\":\"unknown\"}"}) {
            ObjectNode reply = (ObjectNode) JSON.readTree(fields); reply.put("code", 200);
            IOException error = assertThrows(IOException.class, () -> JackyunGateway.validateReadStatus(reply));
            assertEquals("SOURCE_STATUS_FAILED", error.getMessage());
        }
        Fixture f = new Fixture(); f.mutation = "denied-tail";
        assertThrows(RuntimeException.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)));
    }

    @Test void lateStockFailureReportsOnlySafeSkuAndRetrySucceeds() {
        Fixture f = new Fixture(); f.mutation = "late-stock";
        var source = new JackyunStoreCatalogSource(f);
        var failure = assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(source));
        assertEquals("库存读取失败，请重试", failure.getMessage());
        assertEquals(java.util.List.of("CFH5NG261202A01"), failure.affected());
        f.mutation = "";
        assertFalse(CatalogSnapshotReader.read(source).products().isEmpty());
    }

    static final class StatusStore extends CatalogSyncStore {
        long id, lastSuccess;
        CatalogSnapshotReader.Snapshot saved;
        String reason = "";
        java.util.List<String> affected = java.util.List.of();
        StatusStore() { super(null, null, JSON); }
        @Override public long start(long tenant, String source, String scope) { return ++id; }
        @Override public boolean apply(long tenant, String source, String scope, long run, CatalogSnapshotReader.Snapshot snapshot, int issues) {
            saved = snapshot; lastSuccess = run; reason = ""; affected = java.util.List.of(); return true;
        }
        @Override public void fail(long run, String why, java.util.List<String> items) { reason = why; affected = java.util.List.copyOf(items); }
        @Override public Map<String,Object> status(long tenant, String source, String scope) {
            return Map.of("lastSuccess", lastSuccess, "reason", reason, "affected", affected);
        }
    }
    @Test void staffStatusKeepsSnapshotAndReportsWarehouseAndGoodsFailures() {
        Fixture f = new Fixture(); var store = new StatusStore();
        var sync = new CatalogSyncService(new JackyunStoreCatalogSource(f), store);
        sync.sync(1); var original = store.saved; long success = store.lastSuccess;
        for (String mutation : java.util.List.of("goods-early", "goods-denied", "goods-malformed", "goods-denied", "denied-tail")) {
            f.mutation = mutation;
            assertThrows(RuntimeException.class, () -> sync.sync(1));
            assertSame(original, store.saved); assertEquals(success, store.lastSuccess);
            Map<String,Object> status = sync.status(1);
            if (mutation.equals("denied-tail")) {
                assertEquals("仓库读取失败，请检查仓库配置后重试", status.get("reason"));
                assertEquals(java.util.List.of(), status.get("affected"));
            } else {
                assertEquals("商品读取失败，请检查商品资料后重试", status.get("reason"));
                assertEquals(java.util.List.of(mutation.equals("goods-early") ? "CFH5G261127AE47" : "CFH5NG261202A01"), status.get("affected"));
            }
            assertFalse(status.toString().contains("private vendor details"));
        }
        f.mutation = ""; sync.sync(1);
        assertTrue(store.lastSuccess > success); assertEquals("", sync.status(1).get("reason"));
        assertEquals(java.util.List.of(), sync.status(1).get("affected"));
        assertEquals(7, store.saved.products().size());
    }

    @Test void exactScopedSampleAndZeroStock() {
        var snapshot = CatalogSnapshotReader.read(new JackyunStoreCatalogSource(new Fixture()));
        assertEquals(7, snapshot.products().size());
        assertEquals(4, snapshot.products().get(1).skus().get(0).availableBoxes());
        var product = snapshot.products().get(0);
        assertEquals("ACCESSORY", product.retailProductKind());
        assertEquals(Map.of("specification", "接口测试规格"), product.skus().get(0).values());
        assertEquals(0, product.skus().get(0).availableBoxes());
        assertTrue(product.skus().get(0).active());
        assertTrue(product.skus().get(0).issues().isEmpty());
    }
    @Test void scopeSwapDuplicateAndTailFailClosed() {
        Fixture f = new Fixture(); f.warehouse = WAREHOUSE.replace("\"0002\"", "\"9999\"");
        assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)));
        f.warehouse = WAREHOUSE.replace("2625123451488633856", "991");
        assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)));
        f.warehouse = WAREHOUSE; f.duplicate = true;
        assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)));
        f.duplicate = false; f.tailFails = true;
        assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)));
        f.tailFails = false; f.secondTailFails = true;
        assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)));
    }
    @Test void lensVariantsAndWrongEvidence() {
        Fixture f = new Fixture(); var product = CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)).products().stream().filter(x -> x.code().equals("CFLENS261216A")).findFirst().orElseThrow();
        assertEquals("SEALED_LENS",product.retailProductKind()); assertTrue(product.registrationRequired()); assertEquals(10,product.skus().size());
        assertEquals(Map.of("color","雾茶棕","power","0"),product.skus().get(0).values());
        for (String bad : java.util.List.of("lens-missing", "lens-wrong", "lens-id")) { f.mutation=bad; assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)),bad); }
    }
    @Test void unknownStatusOrStockDoesNotBecomeActiveOrZero() {
        Fixture f = new Fixture(); f.goods = GOODS.replace("\"isStopSelling\":0,", "");
        assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)));
        f.goods = GOODS; f.stock = STOCK.replace("\"useQuantity\":0", "\"useQuantity\":null");
        assertNull(CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)).products().get(0).skus().get(0).availableBoxes());
        f.stock = STOCK; f.goods = GOODS.replace("\"skuIsBlockup\":0", "\"skuIsBlockup\":1");
        assertFalse(CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)).products().get(0).skus().get(0).active());
    }
    @Test void independentlyReportedSubstitutionsAndMetadataFailClosed() {
        for (String mutation : java.util.List.of("spoof-warehouse", "bad-barcode", "has-more-tail", "limited-tail", "limited-warehouse", "limited-stock", "contradictory-more", "bad-page", "count-warehouse", "count-goods", "count-stock")) {
            Fixture f = new Fixture(); f.mutation = mutation;
            assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(f)), mutation);
        }
        Fixture valid = new Fixture(); valid.mutation = "real-meta";
        assertEquals(7, CatalogSnapshotReader.read(new JackyunStoreCatalogSource(valid)).products().size());
    }


    @Test void actualDimensionValuesDoNotGenerateCombinations() throws Exception {
        var article = new co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest.Article(
                "CFH5G261127AE47", "2622093239546479488", "2622093239546479489", "CFH5G261127AE47S", "CFH5B261127AE47SKU", "接口测试规格");
        var dimensions = java.util.List.of(new CatalogSource.Dimension("colorName", "color", ""),
                new CatalogSource.Dimension("sizeName", "size", ""), new CatalogSource.Dimension("skuField1", "power", ""),
                new CatalogSource.Dimension("skuField2", "curve", ""));
        Fixture f = new Fixture(); f.goods = GOODS.replace("\"goodsName\":\"sample\",", "\"goodsName\":\"sample\",\"colorName\":\"blue\",\"sizeName\":\"M\",\"skuField1\":\"-2\",\"skuField2\":\"8.6\",");
        var page = new JackyunStoreCatalogSource(f, java.util.List.of(article), dimensions).read(null);
        assertEquals(1, page.products().get(0).skus().size());
        assertEquals(Map.of("colorName", "blue", "sizeName", "M", "skuField1", "-2", "skuField2", "8.6"), page.products().get(0).skus().get(0).values());
        f.goods = f.goods.replace("\"skuField2\":\"8.6\",", "");
        assertThrows(IllegalStateException.class, () -> new JackyunStoreCatalogSource(f, java.util.List.of(article), dimensions).read(null));
    }

    @Test void twoKnownVariantsAcrossPagesKeepOnlyObservedValues() throws Exception {
        var first = new co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest.Article("CFH5G261127AE47", "2622093239546479488", "2622093239546479489", "CFH5G261127AE47S", "CFH5B261127AE47SKU", "接口测试规格");
        var second = new co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest.Article("CFH5G261127AE47", "2622093239546479488", "2622093239546479490", "VARIANT2", "BARCODE2", "spec2");
        var dims = java.util.List.of(new CatalogSource.Dimension("colorName", "color", ""), new CatalogSource.Dimension("sizeName", "size", ""), new CatalogSource.Dimension("skuField1", "power", ""));
        Fixture base = new Fixture();
        JackyunStoreCatalogSource.Transport wire = (method, request) -> {
            if (method.equals("erp.storage.goodslist")) {
                String cursor = request.path("maxSkuId").asText();
                ObjectNode reply = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"data\":{\"goods\":[]}}}");
                if (!cursor.equals(second.skuId())) {
                    ObjectNode row = (ObjectNode) JSON.readTree(GOODS);
                    if (!cursor.equals("0")) row.put("skuId",second.skuId()).put("skuNo",second.skuCode()).put("skuBarcode",second.barcode()).put("skuName",second.specification());
                    row.put("colorName", cursor.equals("0") ? "blue" : "brown").put("sizeName", "M").put("skuField1",cursor.equals("0") ? "-2" : "-3");
                    ((com.fasterxml.jackson.databind.node.ArrayNode) reply.at("/result/data/goods")).add(row);
                }
                return reply;
            }
            if (method.equals("erp.stockquantity.get") && request.path("skuName").asText().equals("spec2")) {
                ObjectNode reply = (ObjectNode) base.call(method, request);
                JsonNode row = reply.at("/result/data/goodsStockQuantity/0");
                if (row.isObject()) ((ObjectNode) row).put("skuId",second.skuId()).put("skuName",second.specification());
                return reply;
            }
            return base.call(method,request);
        };
        var product = new JackyunStoreCatalogSource(wire, java.util.List.of(first,second),dims).read(null).products().get(0);
        assertEquals("UNKNOWN", product.retailProductKind());
        assertEquals(2,product.skus().size());
        assertEquals("blue",product.skus().get(0).values().get("colorName"));
        assertEquals("brown",product.skus().get(1).values().get("colorName"));
    }

    @Test void pageEvidenceRejectsBadFirstPageAndRestrictsSentinels() throws Exception {
        var policy = new co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.Policy(
                co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.Paging.INDEX, 100,
                co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.TotalException.CHANNEL_NEGATIVE_ONE);
        ObjectNode request = JSON.createObjectNode().put("pageIndex", 0).put("pageSize",100);
        ObjectNode reply = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"pageInfo\":{\"offset\":0,\"total\":-1},\"data\":{\"salesChannelInfo\":[]}}}");
        var page = co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.sales.get", reply, request, "salesChannelInfo", policy, 0);
        assertEquals(-1L, page.total());
        assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.logistic.get", reply, request, "salesChannelInfo", policy, 0));
        reply.withObject("/result/pageInfo").put("total",0).put("offset",1);
        assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.sales.get", reply, request, "salesChannelInfo", policy, 0));
        reply.withObject("/result/pageInfo").put("offset",0).put("pageIndex",1);
        assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.sales.get", reply, request, "salesChannelInfo", policy, 0));
    }

    @Test void unpagedEvidenceCountsAndRequiresSignedContext() throws Exception {
        ObjectNode reply = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"contextId\":12,\"data\":{\"trades\":[{},{}]},\"pageInfo\":{\"offset\":0,\"pageIndex\":0,\"total\":2}}}");
        assertNotNull(co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.checkedResult(reply,2));
        assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.checkedResult(reply,1));
        reply.withObject("/result/pageInfo").put("offset",1);
        assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.checkedResult(reply,2));
        reply.withObject("/result/pageInfo").put("offset",0);
        reply.withObject("/result").putNull("contextId");
        assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.checkedResult(reply,2));
        ObjectNode empty = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"contextId\":1,\"data\":{}}}");
        assertNotNull(co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.checkedResult(empty,0));
    }

    @Test void primarySpecificationNumberIsRequiredAndExternalCodeIndependent() {
        for (String replacement : java.util.List.of("", "\"skuNo\":null,", "\"skuNo\":[],", "\"skuNo\":123,", "\"skuNo\":\" \",", "\"skuNo\":\"WRONG\",")) {
            Fixture fixture = new Fixture();
            fixture.goods = GOODS.replace("\"skuNo\":\"CFH5G261127AE47S\",", replacement + "\"skuCode\":\"CFH5G261127AE47S\",");
            assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> CatalogSnapshotReader.read(new JackyunStoreCatalogSource(fixture)), replacement);
        }
        Fixture fixture = new Fixture();
        fixture.goods = GOODS.replace("\"skuNo\":\"CFH5G261127AE47S\",", "\"skuNo\":\"CFH5G261127AE47S\",\"skuCode\":\"DIFFERENT\",");
        assertEquals(7, CatalogSnapshotReader.read(new JackyunStoreCatalogSource(fixture)).products().size());
    }

    @Test void continuationAndErrorSignalsFailAtEveryMetadataLevel() throws Exception {
        var policy = new co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.Policy(
                co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.Paging.INDEX, 100,
                co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.TotalException.NONE);
        ObjectNode request = JSON.createObjectNode().put("pageIndex",1).put("pageSize",100);
        for (String path : java.util.List.of("", "/result", "/result/data", "/pageInfo", "/result/pageInfo", "/result/data/pageInfo")) {
            for (String key : java.util.List.of("nextCursor", "nextPage", "nextPageToken", "scrollId", "cursor", "error", "errorMessage", "errorMsg", "errorCode")) {
                ObjectNode reply = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"data\":{\"rows\":[]}}}");
                ObjectNode target = path.isEmpty() ? reply : reply.withObject(path);
                target.put(key,"continuation");
                IOException error = assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.warehouse.get",reply,request,"rows",policy,1), path + " " + key);
                assertTrue(error.getMessage().startsWith("SOURCE_"));
            }
            for (String key : java.util.List.of("isError", "hasError", "failed", "isFailed", "success", "isSuccess", "complete", "isComplete")) {
                ObjectNode reply = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"data\":{\"rows\":[]}}}");
                ObjectNode target = path.isEmpty() ? reply : reply.withObject(path);
                target.put(key, key.equals("isError") || key.equals("hasError") || key.equals("failed") || key.equals("isFailed"));
                assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.warehouse.get",reply,request,"rows",policy,1), path + " " + key);
            }
        }
        ObjectNode clean = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"errorCode\":0,\"error\":false,\"nextCursor\":\"\",\"data\":{\"rows\":[]}}}");
        assertNotNull(co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.warehouse.get",clean,request,"rows",policy,1));
        for (String value : java.util.List.of("0", "[]", "{}", "false")) {
            ObjectNode reply = (ObjectNode) JSON.readTree("{\"code\":200,\"result\":{\"data\":{\"rows\":[]},\"nextPage\":" + value + "}}");
            assertThrows(IOException.class, () -> co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence.accept("erp.warehouse.get",reply,request,"rows",policy,1));
        }
    }

    private static ObjectNode createBody() {
        ObjectNode body = JSON.createObjectNode();
        ObjectNode order = body.putObject("tradeOrder");
        order.put("onlineTradeNo", "142").put("shopName", "可可闪电0002流程联调").put("warehouseCode", "CF0002W261201")
                .put("tradeType", 1).put("logisticType", 5).put("payStatus", 0).put("payment", "2.30")
                .put("totalFee", "2.00").put("receivedPostFee", "0.30").put("receivedTotal", 0)
                .put("chargeType", 5).put("chargeCurrency", "CNY").put("customerName", "Buyer")
                .put("customerAccount", "buyer").put("receiverName", "Recipient").put("mobile", "test").put("address", "test");
        order.putArray("tradeOrderDetails").addObject().put("sourceTradeNo", "142")
                .put("sourceSubtradeNo", "00000000000000000000000000000001").put("goodsNo", "CFMT261207D")
                .put("specName", "12 月 7 日分包接续 D 盒").put("barcode", "CFMT261207DB")
                .put("unit", "盒").put("sellCount", 2).put("sellPrice", "1.00").put("sellTotal", "2.00");
        return body;
    }
    private static void validateCreate(ObjectNode body) throws Exception {
        var method = JackyunGateway.class.getDeclaredMethod("validateCreate", ObjectNode.class, String.class);
        method.setAccessible(true);
        try { method.invoke(null, body, "142"); }
        catch (java.lang.reflect.InvocationTargetException e) { throw (Exception) e.getCause(); }
    }
    @Test void moneyIdentityAndQuantitiesAreConserved() throws Exception {
        validateCreate(createBody());
        for (String field : java.util.List.of("customerName", "customerAccount", "receiverName", "mobile", "address", "payment", "totalFee", "receivedPostFee")) {
            ObjectNode body = createBody(); ((ObjectNode) body.path("tradeOrder")).putNull(field);
            assertThrows(IOException.class, () -> validateCreate(body), field);
        }
        for (String field : java.util.List.of("sellPrice", "sellTotal", "sellCount")) {
            ObjectNode body = createBody(); ((ObjectNode) body.path("tradeOrder").path("tradeOrderDetails").get(0)).putNull(field);
            assertThrows(IOException.class, () -> validateCreate(body), field);
        }
        ObjectNode blank = createBody(); ((ObjectNode) blank.path("tradeOrder")).put("customerName", "  ");
        assertThrows(IOException.class, () -> validateCreate(blank));
        ObjectNode fraction = createBody(); ((ObjectNode) fraction.path("tradeOrder").path("tradeOrderDetails").get(0)).put("sellPrice", "1.001");
        assertThrows(IOException.class, () -> validateCreate(fraction));
        ObjectNode mismatch = createBody(); ((ObjectNode) mismatch.path("tradeOrder")).put("payment", "2.31");
        assertThrows(IOException.class, () -> validateCreate(mismatch));
        ObjectNode wrongLine = createBody(); ((ObjectNode) wrongLine.path("tradeOrder").path("tradeOrderDetails").get(0)).put("sellTotal", "1.99");
        assertThrows(IOException.class, () -> validateCreate(wrongLine));
        ObjectNode negative = createBody(); ((ObjectNode) negative.path("tradeOrder")).put("receivedPostFee", "-0.01");
        assertThrows(IOException.class, () -> validateCreate(negative));
        ObjectNode overflow = createBody(); ((ObjectNode) overflow.path("tradeOrder").path("tradeOrderDetails").get(0)).put("sellPrice", "9999999999999999.99");
        assertThrows(IOException.class, () -> validateCreate(overflow));
        ObjectNode halfBox = createBody(); ((ObjectNode) halfBox.path("tradeOrder").path("tradeOrderDetails").get(0)).put("sellCount", "1.5");
        assertThrows(IOException.class, () -> validateCreate(halfBox));
    }
    @Test void optedInMethodRequiresExactSyntheticPayload() throws Exception {
        var method = JackyunGateway.class.getDeclaredMethod("validateCreate", ObjectNode.class, String.class, int.class, String.class, String.class);
        method.setAccessible(true);
        ObjectNode body = createBody(), order = (ObjectNode) body.path("tradeOrder");
        order.put("chargeType", 2).put("logisticType", 6).put("logisticName", "可可闪电0002合成联调勿承运")
                .put("mainPostid", "CFTEST-142").put("customerAccount", "fixture-ref").put("customerName", "fixture-name")
                .put("receiverName", "内部样品勿承运").put("mobile", "00000000000").put("address", "内部测试地址，禁止配送");
        method.invoke(null, body, "142", 2, "fixture-ref", "fixture-name");
        for (String field : java.util.List.of("customerAccount", "customerName", "receiverName", "mobile", "address", "chargeType", "payStatus", "receivedTotal")) {
            ObjectNode changed = body.deepCopy(); ((ObjectNode) changed.path("tradeOrder")).put(field, "wrong");
            assertThrows(java.lang.reflect.InvocationTargetException.class, () -> method.invoke(null, changed, "142", 2, "fixture-ref", "fixture-name"), field);
        }
        ObjectNode extra = body.deepCopy(); ((ObjectNode) extra.path("tradeOrder")).put("payType", 1);
        assertThrows(java.lang.reflect.InvocationTargetException.class, () -> method.invoke(null, extra, "142", 2, "fixture-ref", "fixture-name"));
        assertThrows(IOException.class, () -> validateCreate(body));
    }
    @Test void auditUsesOneRawArrayElement() throws Exception {
        var method = JackyunGateway.class.getDeclaredMethod("validateAction", String.class, ObjectNode.class, String.class);
        method.setAccessible(true);
        ObjectNode body = JSON.createObjectNode().put("operator", "test"); body.putArray("tradeNos").add("T1");
        method.invoke(null, "oms.trade.audit.pass", body, "T1");
        body.putNull("operator");
        assertThrows(java.lang.reflect.InvocationTargetException.class, () -> method.invoke(null, "oms.trade.audit.pass", body, "T1"));
        body.put("operator", "test"); body.withArray("tradeNos").add("T2");
        assertThrows(java.lang.reflect.InvocationTargetException.class, () -> method.invoke(null, "oms.trade.audit.pass", body, "T1"));
    }
    @Test void genericGatewayNeverWritesAndConfigurationIsExplicit() throws Exception {
        var env = Map.of("JACKYUN_TEST_APP_KEY", "key", "JACKYUN_TEST_APP_SECRET", "secret", "JACKYUN_TEST_CONFIRMED", "true",
                "JACKYUN_TEST_COMPANY_CODE", "0002", "JACKYUN_TEST_DEPARTMENT_CODE", "0001",
                "JACKYUN_API_GATEWAY", "https://open.jackyun.com/open/openapi/do");
        var gateway = JackyunGateway.configured(env, false);
        assertEquals("METHOD_REJECTED", assertThrows(IOException.class,
                () -> gateway.call("oms.trade.ordercreate", JSON.createObjectNode())).getMessage());
        assertEquals("WRITE_REJECTED", assertThrows(IOException.class,
                () -> gateway.authorizedCall("oms.trade.ordercreate", JSON.createObjectNode(), "1", null)).getMessage());
        assertThrows(IllegalArgumentException.class, () -> JackyunGateway.configured(Map.of(), true));
        var enabled = JackyunGateway.configured(env, true);
        assertThrows(IOException.class, () -> enabled.authorizedCall("oms.trade.ordercancel",
                JSON.createObjectNode().put("tradeNos", "other").put("cancelReason", "x"), "1", "verified"));
    }
}
