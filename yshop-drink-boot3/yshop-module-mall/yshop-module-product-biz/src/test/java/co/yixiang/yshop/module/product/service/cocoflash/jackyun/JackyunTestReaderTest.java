package co.yixiang.yshop.module.product.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class JackyunTestReaderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WAREHOUSE = """
            {"warehouseId":"31","warehouseCode":"CF0002W261201","warehouseCompanyCode":"0002",
             "warehouseCompanyName":"技术测试用","isDelete":"0","isBlockup":"0"}
            """;
    private static final String GOODS = """
            {"goodsId":"41","skuId":"51","goodsNo":"CFH5G261127AE47","skuNo":"TEST-51",
             "skuName":"test","unitName":"盒","goodsUnit":{"unitName":"盒","isBaseUnit":"1"},
             "isDelete":"0","skuIsBlockup":0}
            """;
    private static final String STOCK = """
            {"warehouseId":"31","warehouseCode":"CF0002W261201","goodsId":"41","skuId":"51",
             "quantityId":"61","goodsNo":"CFH5G261127AE47","skuName":"test","unitName":"盒","useQuantity":"0"}
            """;

    private static class Fixture implements JackyunTestReader.Transport {
        String warehouse = WAREHOUSE;
        String goods = GOODS;
        String stock = STOCK;
        final List<String> calls = new ArrayList<>();
        boolean extraPage;
        boolean failEnd;
        boolean failStockEnd;
        String code = "200";
        @Override public JsonNode read(String method, ObjectNode request) throws IOException {
            calls.add(method);
            assertEquals(2, request.path("pageSize").asInt());
            String key;
            String value;
            switch (method) {
                case "erp.warehouse.get" -> {
                    assertEquals("CF0002W261201", request.path("code").asText());
                    key = "warehouseInfo"; value = warehouse;
                }
                case "erp.storage.goodslist" -> {
                    assertEquals("CFH5G261127AE47", request.path("goodsNos").asText());
                    key = "goods"; value = goods;
                }
                case "erp.stockquantity.get" -> {
                    assertEquals("CF0002W261201", request.path("warehouseCode").asText());
                    assertEquals("CFH5G261127AE47", request.path("goodsNo").asText());
                    key = "goodsStockQuantity"; value = stock;
                }
                default -> throw new IOException("unexpected method");
            }
            if ("FAIL".equals(value)) throw new IOException("simulated read failure");
            boolean end = method.equals("erp.storage.goodslist")
                    ? !request.path("maxSkuId").asText().equals("0")
                    : request.path("pageIndex").asInt() == 1;
            if (end && (failEnd || (failStockEnd && method.equals("erp.stockquantity.get"))))
                throw new IOException("simulated second page failure");
            if (end && !extraPage) value = "";
            return JSON.readTree("{\"code\":" + code + ",\"result\":{\"data\":{\"" + key + "\":[" + value + "]}}}");
        }
    }

    @Test void exactReadAndZeroAreDistinguishedFromUnknown() throws Exception {
        Fixture f = new Fixture();
        var reader = new JackyunTestReader(f);
        var item = reader.readSample();
        assertEquals(6, reader.attempts());
        assertEquals(JackyunTestReader.Stage.COMPLETE, reader.stage());
        assertEquals(JackyunTestReader.Diagnostic.NONE, reader.stockDiagnostic());
        assertEquals(List.of("erp.warehouse.get", "erp.warehouse.get", "erp.storage.goodslist",
                "erp.storage.goodslist", "erp.stockquantity.get", "erp.stockquantity.get"), f.calls);
        assertEquals(31, item.warehouseId());
        assertEquals(41, item.goodsId());
        assertEquals(51, item.skuId());
        assertEquals(0L, item.availableBoxes());
        assertEquals(JackyunTestReader.Active.UNKNOWN, item.active());
        assertEquals(JackyunTestReader.Active.ACTIVE, item.skuStatus());
        assertEquals("test", item.structuredMetadata().path("skuName").asText());
    }

    @Test void wrongCompanyStopsBeforeGoods() {
        Fixture f = new Fixture();
        f.warehouse = WAREHOUSE.replace("\"0002\"", "\"9999\"");
        var reader = new JackyunTestReader(f);
        var ex = assertThrows(JackyunTestReader.ReadFailure.class, reader::readSample);
        assertEquals(JackyunTestReader.Diagnostic.WAREHOUSE_SCOPE_UNCONFIRMED, ex.diagnostic());
        assertEquals(JackyunTestReader.Stage.WAREHOUSE_FIRST, reader.stage());
        assertEquals(1, reader.attempts());
        assertEquals(List.of("erp.warehouse.get"), f.calls);
    }

    @Test void wrongWarehouseOrDepartmentStopsBeforeGoods() {
        Fixture f = new Fixture();
        f.warehouse = WAREHOUSE.replace("CF0002W261201", "WRONG");
        assertThrows(IOException.class, () -> new JackyunTestReader(f).readSample());
        assertEquals(1, f.calls.size());
        Fixture other = new Fixture();
        other.warehouse = WAREHOUSE.replace("\"isDelete\":", "\"warehouseDepartCode\":\"9999\",\"isDelete\":");
        assertThrows(IOException.class, () -> new JackyunTestReader(other).readSample());
        assertEquals(1, other.calls.size());
    }

    @Test void mismatchForAnyStockIdentityOrUnitIsUnknown() throws Exception {
        for (String[] replacement : new String[][]{{"\"31\"","\"32\""},{"\"41\"","\"42\""},
                {"\"51\"","\"52\""},{"CF0002W261201","WRONG"},{"CFH5G261127AE47","WRONG"},
                {"\"test\"","\"wrong\""},{"\"盒\"","\"piece\""}}) {
            Fixture f = new Fixture();
            f.stock = STOCK.replace(replacement[0], replacement[1]);
            assertNull(new JackyunTestReader(f).readSample().availableBoxes(), replacement[0]);
        }
    }

    @Test void failedAmbiguousOrInvalidStockIsUnknown() throws Exception {
        for (String stock : List.of("FAIL", "", STOCK + "," + STOCK,
                STOCK.replace("\"0\"", "\"-1\""), STOCK.replace("\"0\"", "\"1.5\""),
                STOCK.replace("\"0\"", "\"9223372036854775808\""))) {
            Fixture f = new Fixture();
            f.stock = stock;
            assertNull(new JackyunTestReader(f).readSample().availableBoxes());
        }
    }



    @Test void stockQuantityIdAcceptsExactPositiveNumberAndTextOnly() throws Exception {
        for (String id : List.of("61", "\"61\"")) {
            Fixture f = new Fixture();
            f.stock = STOCK.replace("\"quantityId\":\"61\"", "\"quantityId\":" + id)
                    .replace("\"useQuantity\":\"0\"", "\"useQuantity\":29");
            assertEquals(29L, new JackyunTestReader(f).readSample().availableBoxes());
        }
        for (String id : List.of("0", "-1", "1.5", "true", "9223372036854775808", "-9223372036854775809",
                "\"0\"", "\"-1\"", "\"1.5\"", "\"9223372036854775808\"")) {
            Fixture f = new Fixture();
            f.stock = STOCK.replace("\"quantityId\":\"61\"", "\"quantityId\":" + id);
            assertNull(new JackyunTestReader(f).readSample().availableBoxes(), id);
        }
    }

    @Test void stockQuantityAcceptsDocumentedIntegerAndCompatibleText() throws Exception {
        for (String[] sample : new String[][] {
                {"29", "29"}, {"0", "0"}, {"\"29\"", "29"}, {"\"0\"", "0"},
                {"\"29.0\"", "29"}, {"9223372036854775807", "9223372036854775807"}}) {
            Fixture fixture = new Fixture();
            fixture.stock = STOCK.replace("\"useQuantity\":\"0\"", "\"useQuantity\":" + sample[0]);
            var reader = new JackyunTestReader(fixture);
            assertEquals(Long.parseLong(sample[1]), reader.readSample().availableBoxes(), sample[0]);
            assertEquals(JackyunTestReader.Diagnostic.NONE, reader.stockDiagnostic());
        }
    }

    @Test void invalidStockQuantityIsUnknownWithoutTruncation() throws Exception {
        for (String amount : List.of("-1", "1.5", "1.0", "true", "null", "{}", "[]",
                "9223372036854775808", "-9223372036854775809",
                "\"-1\"", "\"1.5\"", "\"9223372036854775808\"", "\"\"")) {
            Fixture fixture = new Fixture();
            fixture.stock = STOCK.replace("\"useQuantity\":\"0\"", "\"useQuantity\":" + amount);
            var reader = new JackyunTestReader(fixture);
            assertNull(reader.readSample().availableBoxes(), amount);
            assertEquals(JackyunTestReader.Diagnostic.STOCK_QUANTITY_INVALID, reader.stockDiagnostic(), amount);
        }
        Fixture missing = new Fixture();
        missing.stock = STOCK.replace(",\"useQuantity\":\"0\"", "");
        var reader = new JackyunTestReader(missing);
        assertNull(reader.readSample().availableBoxes());
        assertEquals(JackyunTestReader.Diagnostic.STOCK_QUANTITY_INVALID, reader.stockDiagnostic());
    }

    @Test void incompleteOrDuplicateGoodsCannotBecomeCompleteSnapshot() {
        for (String value : List.of("", GOODS + "," + GOODS, "FAIL",
                GOODS.replace("\"51\"", "\"9223372036854775808\""),
                GOODS.replace("\"盒\"", "\"piece\""))) {
            Fixture f = new Fixture();
            f.goods = value;
            assertThrows(IOException.class, () -> new JackyunTestReader(f).readSample());
            assertEquals(3, f.calls.size());
        }
    }

    @Test void missingFlagsRemainUnknownAndExplicitBlockIsInactive() throws Exception {
        Fixture f = new Fixture();
        f.goods = GOODS.replace("\"skuIsBlockup\":0", "\"skuIsBlockup\":null");
        assertEquals(JackyunTestReader.Active.UNKNOWN, new JackyunTestReader(f).readSample().active());
        f.goods = GOODS.replace("\"skuIsBlockup\":0", "\"skuIsBlockup\":1");
        assertEquals(JackyunTestReader.Active.INACTIVE, new JackyunTestReader(f).readSample().active());
    }

    @Test void extraOrFailedNextPageCannotProduceCompleteSnapshot() {
        Fixture extra = new Fixture();
        extra.extraPage = true;
        assertThrows(IOException.class, () -> new JackyunTestReader(extra).readSample());
        assertEquals(2, extra.calls.size());
        Fixture failed = new Fixture();
        failed.failEnd = true;
        assertThrows(IOException.class, () -> new JackyunTestReader(failed).readSample());
        assertEquals(2, failed.calls.size());
    }

    @Test void stockSecondPageFailureRemainsUnknown() throws Exception {
        Fixture f = new Fixture();
        f.failStockEnd = true;
        var reader = new JackyunTestReader(f);
        assertNull(reader.readSample().availableBoxes());
        assertEquals(6, reader.attempts());
        assertEquals(JackyunTestReader.Diagnostic.SOURCE_TRANSPORT_FAILED, reader.stockDiagnostic());
        assertEquals(JackyunTestReader.Stage.STOCK_END, reader.stockStage());
        assertEquals(6, f.calls.size());
    }


    @Test void outOfRangeAndWrongTypedCodesFailWithoutNarrowing() {
        for (String code : List.of("4294967496", "200.0", "\"200\"", "true", "-4294967096")) {
            Fixture f = new Fixture();
            f.code = code;
            var reader = new JackyunTestReader(f);
            var ex = assertThrows(JackyunTestReader.ReadFailure.class, reader::readSample, code);
            assertEquals(JackyunTestReader.Diagnostic.SOURCE_READ_FAILED, ex.diagnostic());
            assertEquals(1, reader.attempts());
        }
    }

    @Test void booleanOrNumericTextIdentifiersDoNotAdvanceToStock() {
        for (String goods : List.of(
                GOODS.replace("\"skuNo\":\"TEST-51\"", "\"skuNo\":true"),
                GOODS.replace("\"skuNo\":\"TEST-51\"", "\"skuNo\":123"),
                GOODS.replace("\"skuNo\":\"TEST-51\"", "\"skuNo\":{}"),
                GOODS.replace("\"skuName\":\"test\"", "\"skuName\":true"),
                GOODS.replace("\"goodsNo\":\"CFH5G261127AE47\"", "\"goodsNo\":123"),
                GOODS.replace("\"goodsId\":\"41\"", "\"goodsId\":41"),
                GOODS.replace("\"skuId\":\"51\"", "\"skuId\":true"))) {
            Fixture f = new Fixture();
            f.goods = goods;
            var reader = new JackyunTestReader(f);
            var ex = assertThrows(JackyunTestReader.ReadFailure.class, reader::readSample);
            assertEquals(JackyunTestReader.Diagnostic.SOURCE_FIELD_INVALID, ex.diagnostic());
            assertEquals(3, reader.attempts());
        }
    }

    @Test void invalidOptionalTextDoesNotBecomeAbsent() {
        Fixture f = new Fixture();
        f.goods = GOODS.replace("\"skuNo\":\"TEST-51\"", "\"skuNo\":true,\"skuCode\":\"VALID\"");
        assertThrows(JackyunTestReader.ReadFailure.class, () -> new JackyunTestReader(f).readSample());
        assertEquals(3, f.calls.size());
        Fixture other = new Fixture();
        other.warehouse = WAREHOUSE.replace("\"isDelete\":", "\"warehouseDepartCode\":true,\"isDelete\":");
        assertThrows(JackyunTestReader.ReadFailure.class, () -> new JackyunTestReader(other).readSample());
        assertEquals(1, other.calls.size());
    }

    @Test void eachUnitMustHaveValidFlagAndExactlyOneBoxBase() throws Exception {
        String unit = "{\"unitName\":\"盒\",\"isBaseUnit\":\"1\"}";
        for (String replacement : List.of(
                "[" + unit + ",{\"unitName\":\"片\",\"isBaseUnit\":\"1\"}]",
                "[" + unit + "," + unit + "]",
                "[" + unit + ",{\"unitName\":\"片\",\"isBaseUnit\":true}]",
                "[" + unit + ",{\"unitName\":\"片\",\"isBaseUnit\":\"other\"}]",
                "[{\"unitName\":\"盒\",\"isBaseUnit\":\"0\"}]")) {
            Fixture f = new Fixture();
            f.goods = GOODS.replace(unit, replacement);
            assertThrows(JackyunTestReader.ReadFailure.class, () -> new JackyunTestReader(f).readSample());
            assertEquals(3, f.calls.size());
        }
        Fixture good = new Fixture();
        good.goods = GOODS.replace(unit, "[" + unit + ",{\"unitName\":\"片\",\"isBaseUnit\":\"0\"}]");
        assertNotNull(new JackyunTestReader(good).readSample());
    }

    @Test void stateDoesNotInferGoodsAvailabilityAndFlagsAreTyped() throws Exception {
        for (String bad : List.of("true", "false", "2", "\"true\"", "{}", "4294967296", "null")) {
            Fixture f = new Fixture();
            f.goods = GOODS.replace("\"skuIsBlockup\":0", "\"skuIsBlockup\":" + bad);
            var item = new JackyunTestReader(f).readSample();
            assertEquals(JackyunTestReader.Active.UNKNOWN, item.active(), bad);
            assertEquals(JackyunTestReader.Active.UNKNOWN, item.skuStatus(), bad);
        }
        Fixture good = new Fixture();
        good.goods = GOODS.replace("\"skuIsBlockup\":0", "\"skuIsBlockup\":\"0\"");
        var item = new JackyunTestReader(good).readSample();
        assertEquals(JackyunTestReader.Active.UNKNOWN, item.active());
        assertEquals(JackyunTestReader.Active.ACTIVE, item.skuStatus());
        Fixture deleted = new Fixture();
        deleted.goods = GOODS.replace("\"isDelete\":\"0\"", "\"isDelete\":\"1\"");
        assertEquals(JackyunTestReader.Active.INACTIVE, new JackyunTestReader(deleted).readSample().active());
    }

    @Test void numericOrBooleanWarehouseFieldsAndFlagsAreRejected() {
        for (String warehouse : List.of(
                WAREHOUSE.replace("\"warehouseCompanyCode\":\"0002\"", "\"warehouseCompanyCode\":2"),
                WAREHOUSE.replace("\"warehouseCode\":\"CF0002W261201\"", "\"warehouseCode\":true"),
                WAREHOUSE.replace("\"warehouseId\":\"31\"", "\"warehouseId\":31"),
                WAREHOUSE.replace("\"isDelete\":\"0\"", "\"isDelete\":false"),
                WAREHOUSE.replace("\"isBlockup\":\"0\"", "\"isBlockup\":true"))) {
            Fixture f = new Fixture();
            f.warehouse = warehouse;
            assertThrows(JackyunTestReader.ReadFailure.class, () -> new JackyunTestReader(f).readSample());
            assertEquals(1, f.calls.size());
        }
    }


    @Test void warehouseNumericAndStringBinaryFlagsMatchActualReplyShape() throws Exception {
        for (String deleted : List.of("0", "\"0\"")) {
            for (String blocked : List.of("0", "\"0\"")) {
                Fixture fixture = new Fixture();
                fixture.warehouse = WAREHOUSE.replace("\"isDelete\":\"0\"", "\"isDelete\":" + deleted)
                        .replace("\"isBlockup\":\"0\"", "\"isBlockup\":" + blocked)
                        .replace("\"isDelete\":", "\"warehouseDepartCode\":\"0001\",\"isDelete\":");
                var reader = new JackyunTestReader(fixture);
                assertEquals(0L, reader.readSample().availableBoxes());
                assertEquals(6, reader.attempts());
            }
        }
    }

    @Test void warehouseUnknownFlagsAndExplicitRevocationHaveSeparateDiagnostics() {
        for (String key : List.of("isDelete", "isBlockup")) {
            for (String value : List.of("true", "false", "2", "-1", "0.0", "null",
                    "4294967296", "\"true\"", "\"\"", "{}")) {
                Fixture fixture = new Fixture();
                fixture.warehouse = WAREHOUSE.replace("\"" + key + "\":\"0\"", "\"" + key + "\":" + value);
                var reader = new JackyunTestReader(fixture);
                var ex = assertThrows(JackyunTestReader.ReadFailure.class, reader::readSample, key + value);
                assertEquals(JackyunTestReader.Diagnostic.WAREHOUSE_STATUS_UNCONFIRMED, ex.diagnostic());
                assertEquals(1, reader.attempts());
            }
            for (String one : List.of("1", "\"1\"")) {
                Fixture fixture = new Fixture();
                fixture.warehouse = WAREHOUSE.replace("\"" + key + "\":\"0\"", "\"" + key + "\":" + one);
                var reader = new JackyunTestReader(fixture);
                var ex = assertThrows(JackyunTestReader.ReadFailure.class, reader::readSample);
                assertEquals(JackyunTestReader.Diagnostic.WAREHOUSE_INACTIVE, ex.diagnostic());
                assertEquals(1, reader.attempts());
            }
        }
        Fixture missing = new Fixture();
        missing.warehouse = WAREHOUSE.replace(",\"isBlockup\":\"0\"", "");
        var ex = assertThrows(JackyunTestReader.ReadFailure.class, () -> new JackyunTestReader(missing).readSample());
        assertEquals(JackyunTestReader.Diagnostic.WAREHOUSE_STATUS_UNCONFIRMED, ex.diagnostic());
    }

    @Test void numericBaseFlagsAndExplicitDeletionAreRecognized() throws Exception {
        Fixture fixture = new Fixture();
        fixture.goods = GOODS.replace("\"isBaseUnit\":\"1\"", "\"isBaseUnit\":1")
                .replace("\"isDelete\":\"0\"", "\"isDelete\":1");
        var item = new JackyunTestReader(fixture).readSample();
        assertEquals(JackyunTestReader.Active.INACTIVE, item.active());
        Fixture mixed = new Fixture();
        String unit = "{\"unitName\":\"盒\",\"isBaseUnit\":\"1\"}";
        mixed.goods = GOODS.replace(unit, "[{\"unitName\":\"盒\",\"isBaseUnit\":1},"
                + "{\"unitName\":\"片\",\"isBaseUnit\":0}]");
        assertNotNull(new JackyunTestReader(mixed).readSample());
    }

    @Test void stockMissingPageReportsItsOwnStageAndDiagnostic() throws Exception {
        Fixture fixture = new Fixture();
        fixture.stock = "";
        var reader = new JackyunTestReader(fixture);
        assertNull(reader.readSample().availableBoxes());
        assertEquals(JackyunTestReader.Stage.STOCK_FIRST, reader.stockStage());
        assertEquals(JackyunTestReader.Diagnostic.SOURCE_PAGE_INCOMPLETE_OR_AMBIGUOUS, reader.stockDiagnostic());
        assertEquals(5, reader.attempts());
    }

    @Test void configRefusesMissingWrongScopeOrGateway() {
        Map<String, String> env = new HashMap<>(Map.of("JACKYUN_TEST_CONFIRMED", "true",
                "JACKYUN_TEST_COMPANY_CODE", "0002", "JACKYUN_TEST_DEPARTMENT_CODE", "0001",
                "JACKYUN_API_GATEWAY", JackyunTestReader.GATEWAY,
                "JACKYUN_TEST_APP_KEY", "dummy", "JACKYUN_TEST_APP_SECRET", "dummy"));
        assertNotNull(JackyunTestReader.fromEnvironment(env));
        for (String key : List.copyOf(env.keySet())) {
            Map<String, String> bad = new HashMap<>(env);
            bad.remove(key);
            assertThrows(IllegalArgumentException.class, () -> JackyunTestReader.fromEnvironment(bad), key);
        }
        env.put("JACKYUN_TEST_COMPANY_CODE", "9999");
        assertThrows(IllegalArgumentException.class, () -> JackyunTestReader.fromEnvironment(env));
    }

    @Test void signMatchesIndependentDummyVector() {
        var params = new TreeMap<>(Map.of("appkey", "DummyKey", "bizcontent", "{\"x\":\"盒\"}",
                "contenttype", "json", "method", "erp.warehouse.get",
                "timestamp", "2026-12-10 12:00:00", "version", "v1.0"));
        assertEquals("d0a6dcb6d13717525e06c479c83cee4a", JackyunTestReader.sign(params, "DummySecret"));
    }
}
