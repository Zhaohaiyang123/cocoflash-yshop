package co.yixiang.yshop.module.product.service.cocoflash.jackyun;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * Bounded reader for the explicitly authorized synthetic test item.
 * This class is not registered as a Spring component.
 */
public final class JackyunTestReader {
    public static final String GATEWAY = "https://open.jackyun.com/open/openapi/do";
    public static final String WAREHOUSE = "CF0002W261201";
    public static final String GOODS = "CFH5G261127AE47";
    private static final int PAGE_SIZE = 2;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
            .withZone(ZoneId.of("Asia/Shanghai"));

    public enum Active { ACTIVE, INACTIVE, UNKNOWN }
    public enum Stage { PREFLIGHT, WAREHOUSE_FIRST, WAREHOUSE_END, GOODS_FIRST, GOODS_END, STOCK_FIRST, STOCK_END, COMPLETE }
    public enum Diagnostic {
        NONE, SOURCE_TRANSPORT_FAILED, SOURCE_READ_FAILED, SOURCE_PAGE_INCOMPLETE_OR_AMBIGUOUS,
        SOURCE_EXTRA_PAGE_OR_DUPLICATE, WAREHOUSE_SCOPE_UNCONFIRMED, WAREHOUSE_DEPARTMENT_MISMATCH,
        WAREHOUSE_STATUS_UNCONFIRMED, WAREHOUSE_INACTIVE,
        GOODS_IDENTITY_UNCONFIRMED, SOURCE_FIELD_MISSING, SOURCE_FIELD_INVALID, SOURCE_ID_INVALID,
        STOCK_IDENTITY_MISMATCH, STOCK_QUANTITY_INVALID, UNEXPECTED_FAILURE
    }
    public static final class ReadFailure extends IOException {
        private final Diagnostic diagnostic;
        ReadFailure(Diagnostic diagnostic) {
            super(diagnostic.name());
            this.diagnostic = diagnostic;
        }
        public Diagnostic diagnostic() { return diagnostic; }
    }
    private static ReadFailure failure(Diagnostic diagnostic) { return new ReadFailure(diagnostic); }
    public record Sample(long warehouseId, long goodsId, long skuId, String skuCode,
                         String skuName, String unitName, Active active, Active skuStatus,
                         Long availableBoxes, JsonNode structuredMetadata) {}
    @FunctionalInterface
    public interface Transport {
        JsonNode read(String method, ObjectNode request) throws IOException;
    }

    private final Transport transport;
    private int attempts;
    private Stage stage = Stage.PREFLIGHT;
    private Diagnostic stockDiagnostic = Diagnostic.NONE;
    private Stage stockStage = Stage.PREFLIGHT;

    public int attempts() { return attempts; }
    public Stage stage() { return stage; }
    public Diagnostic stockDiagnostic() { return stockDiagnostic; }
    public Stage stockStage() { return stockStage; }

    /** A transport is supplied explicitly. Constructing a reader performs no network request. */
    public JackyunTestReader(Transport transport) {
        this.transport = java.util.Objects.requireNonNull(transport);
    }

    public Sample readSample() throws IOException {
        attempts = 0;
        stage = Stage.WAREHOUSE_FIRST;
        stockDiagnostic = Diagnostic.NONE;
        stockStage = Stage.PREFLIGHT;
        ObjectNode warehouseRequest = JSON.createObjectNode().put("code", WAREHOUSE)
                .put("includeDeleteAndBlockup", "1").put("pageIndex", 0).put("pageSize", PAGE_SIZE);
        JsonNode warehouse = single("erp.warehouse.get", warehouseRequest, "warehouseInfo");
        long warehouseId = positive(warehouse, "warehouseId");
        if (!WAREHOUSE.equals(optionalText(warehouse, "warehouseCode"))
                || !"0002".equals(optionalText(warehouse, "warehouseCompanyCode"))
                || !"技术测试用".equals(optionalText(warehouse, "warehouseCompanyName"))) {
            throw failure(Diagnostic.WAREHOUSE_SCOPE_UNCONFIRMED);
        }
        Integer deleted = flag(warehouse, "isDelete");
        Integer blocked = flag(warehouse, "isBlockup");
        if (Integer.valueOf(1).equals(deleted) || Integer.valueOf(1).equals(blocked)) {
            throw failure(Diagnostic.WAREHOUSE_INACTIVE);
        }
        if (deleted == null || blocked == null) {
            throw failure(Diagnostic.WAREHOUSE_STATUS_UNCONFIRMED);
        }
        String department = optionalText(warehouse, "warehouseDepartCode");
        if (!department.isEmpty() && !"0001".equals(department)) {
            throw failure(Diagnostic.WAREHOUSE_DEPARTMENT_MISMATCH);
        }
        stage = Stage.WAREHOUSE_END;
        verifyEnd("erp.warehouse.get", warehouseRequest.deepCopy().put("pageIndex", 1), "warehouseInfo");
        stage = Stage.GOODS_FIRST;
        ObjectNode goodsRequest = JSON.createObjectNode().put("goodsNos", GOODS)
                .put("maxSkuId", "0").put("isQueryDelete", "1").put("pageSize", PAGE_SIZE);
        JsonNode goods = single("erp.storage.goodslist", goodsRequest, "goods");
        long goodsId = positive(goods, "goodsId");
        long skuId = positive(goods, "skuId");
        String skuName = required(goods, "skuName");
        String unitName = required(goods, "unitName");
        String skuCode = optionalText(goods, "skuNo");
        String externalCode = optionalText(goods, "skuCode");
        if (skuCode.isBlank()) skuCode = externalCode;
        if (!GOODS.equals(optionalText(goods, "goodsNo")) || skuCode.isBlank()
                || !"盒".equals(unitName) || !hasOneBaseUnit(goods.path("goodsUnit"), unitName)) {
            throw failure(Diagnostic.GOODS_IDENTITY_UNCONFIRMED);
        }
        stage = Stage.GOODS_END;
        verifyEnd("erp.storage.goodslist", goodsRequest.deepCopy().put("maxSkuId", Long.toString(skuId)), "goods");
        Active active = active(goods);
        Long stock = stock(warehouseId, goodsId, skuId, skuName, unitName);
        stockStage = stage;
        stage = Stage.COMPLETE;
        return new Sample(warehouseId, goodsId, skuId, skuCode, skuName, unitName, active,
                skuStatus(goods), stock, goods.deepCopy());
    }

    private Long stock(long warehouseId, long goodsId, long skuId, String skuName, String unitName) {
        ObjectNode request = JSON.createObjectNode().put("warehouseCode", WAREHOUSE).put("goodsNo", GOODS)
                .put("skuName", skuName).put("unitName", unitName).put("pageIndex", 0)
                .put("pageSize", PAGE_SIZE).put("isChannelReserve", 0);
        try {
            stage = Stage.STOCK_FIRST;
            JsonNode row = single("erp.stockquantity.get", request, "goodsStockQuantity");
            if (!WAREHOUSE.equals(optionalText(row, "warehouseCode")) || !GOODS.equals(optionalText(row, "goodsNo"))
                    || !skuName.equals(optionalText(row, "skuName")) || !unitName.equals(optionalText(row, "unitName"))
                    || warehouseId != positive(row, "warehouseId") || goodsId != positive(row, "goodsId")
                    || skuId != positive(row, "skuId") || positiveQuantityId(row) <= 0) {
                stockDiagnostic = Diagnostic.STOCK_IDENTITY_MISMATCH;
                return null;
            }
            stage = Stage.STOCK_END;
            verifyEnd("erp.stockquantity.get", request.deepCopy().put("pageIndex", 1), "goodsStockQuantity");
            return stockQuantity(row);
        } catch (ReadFailure e) {
            stockDiagnostic = e.diagnostic();
            return null;
        } catch (IOException e) {
            stockDiagnostic = Diagnostic.SOURCE_TRANSPORT_FAILED;
            return null;
        } catch (ArithmeticException | NumberFormatException e) {
            stockDiagnostic = Diagnostic.STOCK_QUANTITY_INVALID;
            return null;
        }
    }

    private static long positiveQuantityId(JsonNode row) throws IOException {
        JsonNode value = row.path("quantityId");
        if (!value.isIntegralNumber()) return positive(row, "quantityId");
        try {
            long id = value.bigIntegerValue().longValueExact();
            if (id <= 0) throw failure(Diagnostic.SOURCE_ID_INVALID);
            return id;
        } catch (ArithmeticException e) {
            throw failure(Diagnostic.SOURCE_ID_INVALID);
        }
    }

    private static long stockQuantity(JsonNode row) throws IOException {
        JsonNode amount = row.path("useQuantity");
        try {
            long quantity;
            if (amount.isIntegralNumber()) {
                quantity = amount.bigIntegerValue().longValueExact();
            } else if (amount.isTextual()) {
                quantity = new java.math.BigDecimal(amount.textValue()).longValueExact();
            } else {
                throw failure(Diagnostic.STOCK_QUANTITY_INVALID);
            }
            if (quantity < 0) throw failure(Diagnostic.STOCK_QUANTITY_INVALID);
            return quantity;
        } catch (ArithmeticException | NumberFormatException e) {
            throw failure(Diagnostic.STOCK_QUANTITY_INVALID);
        }
    }

    private JsonNode single(String method, ObjectNode request, String key) throws IOException {
        JsonNode rows = rows(method, request, key);
        if (rows.size() != 1 || !rows.get(0).isObject()) {
            throw failure(Diagnostic.SOURCE_PAGE_INCOMPLETE_OR_AMBIGUOUS);
        }
        return rows.get(0);
    }

    private void verifyEnd(String method, ObjectNode request, String key) throws IOException {
        if (!rows(method, request, key).isEmpty()) {
            throw failure(Diagnostic.SOURCE_EXTRA_PAGE_OR_DUPLICATE);
        }
    }

    private JsonNode rows(String method, ObjectNode request, String key) throws IOException {
        JsonNode reply;
        attempts++;
        try {
            reply = transport.read(method, request);
        } catch (IOException e) {
            throw failure(Diagnostic.SOURCE_TRANSPORT_FAILED);
        }
        if (reply == null || !reply.path("code").isIntegralNumber()
                || !java.math.BigInteger.valueOf(200).equals(reply.path("code").bigIntegerValue())) {
            throw failure(Diagnostic.SOURCE_READ_FAILED);
        }
        JsonNode rows = reply.path("result").path("data").path(key);
        if (!rows.isArray() || rows.size() >= PAGE_SIZE) {
            throw failure(Diagnostic.SOURCE_PAGE_INCOMPLETE_OR_AMBIGUOUS);
        }
        return rows;
    }

    private static boolean hasOneBaseUnit(JsonNode units, String expected) throws IOException {
        if (units.isObject()) return baseUnit(units, expected);
        if (!units.isArray() || units.isEmpty()) return false;
        int bases = 0;
        boolean expectedBase = false;
        for (JsonNode unit : units) {
            if (!unit.isObject()) return false;
            Integer base = flag(unit, "isBaseUnit");
            if (base == null) return false;
            String name = required(unit, "unitName");
            if (base == 1) {
                bases++;
                expectedBase = expected.equals(name);
            }
        }
        return bases == 1 && expectedBase;
    }

    private static boolean baseUnit(JsonNode unit, String expected) throws IOException {
        return Integer.valueOf(1).equals(flag(unit, "isBaseUnit"))
                && expected.equals(required(unit, "unitName"));
    }

    private static Active skuStatus(JsonNode row) {
        Integer blocked = flag(row, "skuIsBlockup");
        if (Integer.valueOf(1).equals(blocked)) return Active.INACTIVE;
        if (Integer.valueOf(0).equals(blocked)) return Active.ACTIVE;
        return Active.UNKNOWN;
    }

    private static Active active(JsonNode row) {
        Integer deleted = flag(row, "isDelete");
        if (Integer.valueOf(1).equals(deleted) || skuStatus(row) == Active.INACTIVE) return Active.INACTIVE;
        // The method does not establish whether the parent goods are blocked.
        return Active.UNKNOWN;
    }

    private static Integer flag(JsonNode row, String key) {
        JsonNode value = row.path(key);
        if (value.isTextual()) {
            if ("0".equals(value.textValue())) return 0;
            if ("1".equals(value.textValue())) return 1;
        } else if (value.isIntegralNumber()) {
            if (java.math.BigInteger.ZERO.equals(value.bigIntegerValue())) return 0;
            if (java.math.BigInteger.ONE.equals(value.bigIntegerValue())) return 1;
        }
        return null;
    }

    private static String optionalText(JsonNode row, String key) throws IOException {
        JsonNode value = row.path(key);
        if (value.isMissingNode() || value.isNull()) return "";
        if (!value.isTextual()) throw failure(Diagnostic.SOURCE_FIELD_INVALID);
        return value.textValue();
    }

    private static String required(JsonNode row, String key) throws IOException {
        String value = optionalText(row, key);
        if (value.isBlank()) throw failure(Diagnostic.SOURCE_FIELD_MISSING);
        return value;
    }

    private static long positive(JsonNode row, String key) throws IOException {
        try {
            String value = required(row, key);
            if (!value.matches("[0-9]{1,19}")) throw new NumberFormatException();
            long result = Long.parseLong(value);
            if (result <= 0) throw new NumberFormatException();
            return result;
        } catch (NumberFormatException e) {
            throw failure(Diagnostic.SOURCE_ID_INVALID);
        }
    }

    /** Fails closed unless the complete explicitly authorized test configuration is supplied. */
    public static JackyunTestReader fromEnvironment(Map<String, String> env) {
        String key = env.get("JACKYUN_TEST_APP_KEY");
        String secret = env.get("JACKYUN_TEST_APP_SECRET");
        if (!"true".equals(env.get("JACKYUN_TEST_CONFIRMED"))
                || !"0002".equals(env.get("JACKYUN_TEST_COMPANY_CODE"))
                || !"0001".equals(env.get("JACKYUN_TEST_DEPARTMENT_CODE"))
                || !GATEWAY.equals(env.get("JACKYUN_API_GATEWAY"))
                || key == null || key.isBlank() || secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("TEST_CONFIGURATION_REJECTED");
        }
        return new JackyunTestReader(new GatewayTransport(key, secret));
    }

    static String sign(SortedMap<String, String> parameters, String secret) {
        StringBuilder input = new StringBuilder(secret);
        parameters.forEach((key, value) -> input.append(key).append(value));
        input.append(secret);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5")
                    .digest(input.toString().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SIGNING_UNAVAILABLE");
        }
    }

    private static final class GatewayTransport implements Transport {
        private final String key;
        private final String secret;
        private GatewayTransport(String key, String secret) { this.key = key; this.secret = secret; }
        @Override public JsonNode read(String method, ObjectNode request) throws IOException {
            if (!java.util.Set.of("erp.warehouse.get", "erp.storage.goodslist", "erp.stockquantity.get").contains(method)) {
                throw new IOException("METHOD_REJECTED");
            }
            SortedMap<String, String> parameters = new TreeMap<>(Map.of("appkey", key,
                    "bizcontent", JSON.writeValueAsString(request), "contenttype", "json", "method", method,
                    "timestamp", TIMESTAMP.format(Instant.now()), "version", "v1.0"));
            parameters.put("sign", sign(parameters, secret));
            StringJoiner form = new StringJoiner("&");
            parameters.forEach((name, value) -> form.add(name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8)));
            byte[] body = form.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection connection = (HttpURLConnection) URI.create(GATEWAY).toURL().openConnection();
            try {
                connection.setRequestMethod("POST");
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                try (var out = connection.getOutputStream()) { out.write(body); }
                if (connection.getResponseCode() != 200) throw new IOException("SOURCE_HTTP_FAILED");
                try (InputStream in = connection.getInputStream()) {
                    byte[] response = in.readNBytes(1024 * 1024 + 1);
                    if (response.length > 1024 * 1024) throw new IOException("SOURCE_RESPONSE_TOO_LARGE");
                    return JSON.readTree(response);
                }
            } catch (IOException e) {
                // Preserve no server payload, URL parameters, keys or secrets in exception messages.
                throw new IOException("SOURCE_TRANSPORT_FAILED");
            } finally {
                connection.disconnect();
            }
        }
    }
}
