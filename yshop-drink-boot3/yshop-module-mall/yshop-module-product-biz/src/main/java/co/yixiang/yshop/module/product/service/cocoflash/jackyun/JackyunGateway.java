package co.yixiang.yshop.module.product.service.cocoflash.jackyun;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.StringJoiner;
import java.util.TreeMap;

/** Explicitly configured test-company gateway; never logs request or response data. */
public final class JackyunGateway {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
            .withZone(ZoneId.of("Asia/Shanghai"));
    private static final Set<String> READS = Set.of("erp.warehouse.get", "erp.storage.goodslist", "erp.stockquantity.get",
            "erp.sales.get", "erp.logistic.get", "oms.trade.fullinfoget", "oms.trade.countget",
            "oms.trade.package.querylist", "wms.order.query-info", "wms.order.packlist",
            "erp.stockout.get.v2", "erp-busiorder.goodsdocout.search", "erp.storage.goodsdocout.v2");
    private static final Set<String> WRITES = Set.of("oms.trade.ordercreate", "oms.trade.ordercancel",
            "oms.trade.audit.pass", "oms.trade.order.reAudit");
    private final String key;
    private final String secret;
    private final boolean writesEnabled;
    private final String channelReference, channelName;
    private final int saleMethod;

    private JackyunGateway(String key, String secret, boolean writesEnabled, int saleMethod, String channelReference, String channelName) {
        this.key = key;
        this.secret = secret;
        this.writesEnabled = writesEnabled;
        this.saleMethod = saleMethod; this.channelReference = channelReference; this.channelName = channelName;
    }

    public static JackyunGateway configured(Map<String, String> environment, boolean writesEnabled) {
        String key = environment.get("JACKYUN_TEST_APP_KEY");
        String secret = environment.get("JACKYUN_TEST_APP_SECRET");
        if (!"true".equals(environment.get("JACKYUN_TEST_CONFIRMED"))
                || !"0002".equals(environment.get("JACKYUN_TEST_COMPANY_CODE"))
                || !"0001".equals(environment.get("JACKYUN_TEST_DEPARTMENT_CODE"))
                || !JackyunTestReader.GATEWAY.equals(environment.get("JACKYUN_API_GATEWAY"))
                || key == null || key.isBlank() || secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("TEST_CONFIGURATION_REJECTED");
        }
        String method = environment.get("COCOFLASH_TEST_SALE_METHOD");
        String reference = environment.get("COCOFLASH_TEST_CRM_REFERENCE"), name = environment.get("COCOFLASH_TEST_CRM_NAME");
        if (method != null && (!"2".equals(method) || !validChannel(reference) || !validChannel(name)))
            throw new IllegalArgumentException("TEST_CONFIGURATION_REJECTED");
        return new JackyunGateway(key, secret, writesEnabled, method == null ? 5 : 2, reference, name);
    }

    private static boolean validChannel(String s) { return s != null && !s.isBlank() && s.equals(s.strip()) && s.length() <= 96 && s.codePoints().noneMatch(Character::isISOControl); }

    public JsonNode call(String method, ObjectNode body) throws IOException {
        if (method == null || body == null || !READS.contains(method)) throw new IOException("METHOD_REJECTED");
        JsonNode reply = send(method, body);
        validateReadStatus(reply);
        return reply;
    }

    /** Validate only known read success envelopes; never expose provider text. */
    public static void validateReadStatus(JsonNode reply) throws IOException {
        if (reply == null || !reply.isObject() || !reply.path("code").isIntegralNumber()
                || !reply.path("code").bigIntegerValue().equals(java.math.BigInteger.valueOf(200)))
            throw new IOException("SOURCE_STATUS_FAILED");
        JsonNode sub = reply.path("subCode"), msg = reply.path("msg");
        if ((!sub.isMissingNode() && !sub.isNull() && !sub.isTextual())
                || (!msg.isMissingNode() && !msg.isNull() && !msg.isTextual()))
            throw new IOException("SOURCE_STATUS_FAILED");
        String code = sub.isTextual() ? sub.textValue() : "";
        String message = msg.isTextual() ? msg.textValue() : "";
        if ((code.isBlank() && message.isBlank())
                || (code.equals("0030010042") && message.equals("查询成功"))
                || (code.equals("0030000004") && message.equals("操作成功"))
                || (code.isBlank() && message.equals("操作成功"))
                || (code.equals("1000000000") && message.equals("success"))) return;
        throw new IOException("SOURCE_STATUS_FAILED");
    }

    /** Caller must first establish the durable original identity and scope by independent readback. */
    public JsonNode authorizedCall(String method, ObjectNode body, String originalNumber, String verifiedTradeNo)
            throws IOException {
        if (!writesEnabled || method == null || body == null || !WRITES.contains(method)
                || originalNumber == null || !originalNumber.matches("[1-9][0-9]{0,18}")) throw new IOException("WRITE_REJECTED");
        if ("oms.trade.ordercreate".equals(method)) validateCreate(body, originalNumber, saleMethod, channelReference, channelName);
        else validateAction(method, body, verifiedTradeNo);
        return send(method, body);
    }

    private static void validateCreate(ObjectNode body, String original) throws IOException {
        validateCreate(body, original, 5, null, null);
    }
    private static void validateCreate(ObjectNode body, String original, int saleMethod, String channelReference, String channelName) throws IOException {
        if (!fields(body, Set.of("tradeOrder")) || !body.path("tradeOrder").isObject()) throw new IOException("WRITE_REJECTED");
        JsonNode order = body.path("tradeOrder");
        Set<String> orderFields = new java.util.HashSet<>(Set.of("onlineTradeNo", "shopName", "warehouseCode", "tradeType", "logisticType",
                "payStatus", "payment", "totalFee", "receivedPostFee", "receivedTotal", "chargeType",
                "chargeCurrency", "customerName", "customerAccount", "receiverName", "mobile", "address", "tradeOrderDetails"));
        boolean internalLogistics = numberEquals(order.path("logisticType"), 6);
        if (internalLogistics) orderFields.addAll(Set.of("logisticName", "mainPostid"));
        if (!fields(order, orderFields)
                || !original.equals(order.path("onlineTradeNo").asText())
                || !"可可闪电0002流程联调".equals(order.path("shopName").asText())
                || !"CF0002W261201".equals(order.path("warehouseCode").asText())
                || !numberEquals(order.path("payStatus"), 0) || !numberEquals(order.path("receivedTotal"), 0)
                || !(numberEquals(order.path("logisticType"), 5) || (internalLogistics
                    && "可可闪电0002合成联调勿承运".equals(order.path("logisticName").asText())
                    && ("CFTEST-" + original).equals(order.path("mainPostid").asText())))
                || !numberEquals(order.path("tradeType"), 1)
                || !numberEquals(order.path("chargeType"), saleMethod)
                || (saleMethod == 2 && (!internalLogistics || !channelReference.equals(order.path("customerAccount").asText())
                    || !channelName.equals(order.path("customerName").asText())
                    || !"内部样品勿承运".equals(order.path("receiverName").asText())
                    || !"00000000000".equals(order.path("mobile").asText())
                    || !"内部测试地址，禁止配送".equals(order.path("address").asText()))) || !"CNY".equals(order.path("chargeCurrency").asText())) throw new IOException("WRITE_REJECTED");
        for (String field : Set.of("customerName", "customerAccount", "receiverName", "mobile", "address")) {
            if (!nonblank(order.path(field))) throw new IOException("WRITE_REJECTED");
        }
        long payment = fen(order.path("payment")), total = fen(order.path("totalFee"));
        long freight = fen(order.path("receivedPostFee"));
        if (payment <= 0 || total <= 0 || freight < 0) throw new IOException("WRITE_REJECTED");
        JsonNode lines = order.path("tradeOrderDetails");
        if (!lines.isArray() || lines.isEmpty() || lines.size() > JackyunTestManifest.articles().size()) throw new IOException("WRITE_REJECTED");
        Set<String> seen = new java.util.HashSet<>();
        Set<String> suborders = new java.util.HashSet<>();
        long lineSum = 0;
        for (JsonNode line : lines) {
        if (!fields(line, Set.of("sourceTradeNo", "sourceSubtradeNo", "goodsNo", "specName", "barcode", "unit", "sellCount", "sellPrice", "sellTotal"))
                || !original.equals(line.path("sourceTradeNo").asText())
                || !line.path("sourceSubtradeNo").asText().matches("[0-9a-f]{32}")
                || !suborders.add(line.path("sourceSubtradeNo").asText())
                || !seen.add(line.path("barcode").asText()) || !approvedLine(line)
                || !"盒".equals(line.path("unit").asText()) || !positiveInteger(line.path("sellCount")))
            throw new IOException("WRITE_REJECTED");
            long price = fen(line.path("sellPrice")), lineTotal = fen(line.path("sellTotal"));
            int quantity = integer(line.path("sellCount"));
            if (price <= 0 || lineTotal <= 0) throw new IOException("WRITE_REJECTED");
            try {
                if (Math.multiplyExact(price, (long) quantity) != lineTotal) throw new IOException("WRITE_REJECTED");
                lineSum = Math.addExact(lineSum, lineTotal);
            } catch (ArithmeticException e) { throw new IOException("WRITE_REJECTED"); }
        }
        try {
            if (lineSum != total || Math.addExact(total, freight) != payment) throw new IOException("WRITE_REJECTED");
        } catch (ArithmeticException e) { throw new IOException("WRITE_REJECTED"); }
    }

    private static boolean nonblank(JsonNode value) {
        if (!value.isTextual() || value.textValue().isBlank() || value.textValue().length() > 512) return false;
        return value.textValue().chars().noneMatch(Character::isISOControl);
    }
    private static long fen(JsonNode value) throws IOException {
        if (!value.isNumber() && !value.isTextual()) throw new IOException("WRITE_REJECTED");
        String text = value.asText();
        if (!text.matches("[0-9]{1,16}(\\.[0-9]{1,2})?")) throw new IOException("WRITE_REJECTED");
        try { return new java.math.BigDecimal(text).movePointRight(2).longValueExact(); }
        catch (NumberFormatException | ArithmeticException e) { throw new IOException("WRITE_REJECTED"); }
    }
    private static int integer(JsonNode value) throws IOException {
        if (!positiveInteger(value)) throw new IOException("WRITE_REJECTED");
        try { return new java.math.BigDecimal(value.asText()).intValueExact(); }
        catch (NumberFormatException | ArithmeticException e) { throw new IOException("WRITE_REJECTED"); }
    }

    private static boolean approvedLine(JsonNode line) {
        String goods = line.path("goodsNo").asText(), spec = line.path("specName").asText(), barcode = line.path("barcode").asText();
        return JackyunTestManifest.permits(goods, spec, barcode);
    }

    private static void validateAction(String method, ObjectNode body, String trade) throws IOException {
        if (!safeId(trade)) throw new IOException("WRITE_REJECTED");
        JsonNode target = body.path("tradeNos");
        if ("oms.trade.audit.pass".equals(method)) {
            if (!fields(body, Set.of("tradeNos", "operator")) || !nonblank(body.path("operator")) || !target.isArray() || target.size() != 1
                    || !target.get(0).isTextual() || !trade.equals(target.get(0).asText())) throw new IOException("WRITE_REJECTED");
        } else {
            Set<String> permitted = "oms.trade.ordercancel".equals(method)
                    ? Set.of("tradeNos", "cancelReason") : Set.of("tradeNos", "operator");
            if (!fields(body, permitted) || !nonblank(body.path("oms.trade.ordercancel".equals(method) ? "cancelReason" : "operator")) || !target.isTextual() || !trade.equals(target.asText())) throw new IOException("WRITE_REJECTED");
        }
    }
    private static boolean fields(JsonNode value, Set<String> allowed) {
        if (!value.isObject() || value.size() != allowed.size()) return false;
        var names = value.fieldNames();
        while (names.hasNext()) if (!allowed.contains(names.next())) return false;
        return true;
    }
    private static boolean safeId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,80}"); }
    private static boolean numberEquals(JsonNode value, int expected) {
        if (!value.isNumber() && !value.isTextual()) return false;
        try { return new java.math.BigDecimal(value.asText()).compareTo(java.math.BigDecimal.valueOf(expected)) == 0; }
        catch (NumberFormatException e) { return false; }
    }
    private static boolean positiveInteger(JsonNode value) {
        if (!value.isNumber() && !value.isTextual()) return false;
        try { return new java.math.BigDecimal(value.asText()).intValueExact() > 0; }
        catch (ArithmeticException | NumberFormatException e) { return false; }
    }

    private JsonNode send(String method, ObjectNode body) throws IOException {
        SortedMap<String, String> parameters = new TreeMap<>(Map.of("appkey", key,
                "bizcontent", JSON.writeValueAsString(body), "contenttype", "json", "method", method,
                "timestamp", TIMESTAMP.format(Instant.now()), "version", "v1.0"));
        parameters.put("sign", JackyunTestReader.sign(parameters, secret));
        StringJoiner form = new StringJoiner("&");
        parameters.forEach((name, value) -> form.add(name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8)));
        byte[] bytes = form.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) URI.create(JackyunTestReader.GATEWAY).toURL().openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.length);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            try (var out = connection.getOutputStream()) { out.write(bytes); }
            if (connection.getResponseCode() != 200) throw new IOException("SOURCE_HTTP_FAILED");
            try (var in = connection.getInputStream()) {
                byte[] response = in.readNBytes(1024 * 1024 + 1);
                if (response.length > 1024 * 1024) throw new IOException("SOURCE_RESPONSE_TOO_LARGE");
                JsonNode result = JSON.readTree(response);
                if (result == null || !result.isObject()) throw new IOException("SOURCE_REPLY_INVALID");
                return result;
            }
        } catch (IOException e) {
            throw new IOException("SOURCE_TRANSPORT_FAILED");
        } finally {
            connection.disconnect();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Profile("jackyun-test-store")
    static class GatewayConfiguration {
        @Bean
        JackyunGateway jackyunGateway(org.springframework.core.env.Environment environment) {
            return configured(System.getenv(), environment.getProperty("cocoflash.jackyun.writes-enabled", Boolean.class, false));
        }
    }
}
