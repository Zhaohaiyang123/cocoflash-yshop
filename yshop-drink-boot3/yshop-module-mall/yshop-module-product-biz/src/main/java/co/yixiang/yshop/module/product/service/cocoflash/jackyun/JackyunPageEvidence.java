package co.yixiang.yshop.module.product.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.List;

/** Validates page evidence without interpreting endpoint-specific rows. */
public final class JackyunPageEvidence {
    public enum Paging { INDEX, CURSOR }
    public enum TotalException { NONE, STOCK_ZERO, CHANNEL_NEGATIVE_ONE }
    public record Policy(Paging paging, int pageSize, TotalException totalException) {
        public Policy {
            if (paging == null || totalException == null || pageSize < 1) throw new IllegalArgumentException("PAGE_POLICY_INVALID");
        }
    }
    public record Page(JsonNode rows, Boolean more, Long total) {}
    private JackyunPageEvidence() {}

    public static Page accept(String method, JsonNode reply, ObjectNode request, String field, Policy policy, int consumed) throws IOException {
        if (reply == null || !reply.path("code").isIntegralNumber() || !reply.path("code").bigIntegerValue().equals(java.math.BigInteger.valueOf(200))) throw new IOException("SOURCE_FAILED");
        JsonNode result = reply.path("result"), data = result.path("data"), rows = data.path(field);
        if (!result.isObject() || !data.isObject() || !rows.isArray() || rows.size() > policy.pageSize()) throw new IOException("SOURCE_PAGE_INVALID");
        for (JsonNode context : List.of(reply.path("contextId"), result.path("contextId"))) {
            if (!context.isMissingNode() && !context.isNull() && number(context, false) <= 0) throw new IOException("SOURCE_CONTEXT_INVALID");
        }
        Boolean more = null; Long total = null;
        for (JsonNode node : List.of(reply, result, data, reply.path("pageInfo"), result.path("pageInfo"), data.path("pageInfo"))) {
            if (node.isMissingNode() || node.isNull()) continue;
            if (!node.isObject()) throw new IOException("SOURCE_PAGE_INVALID");
            rejectUnprovenContinuation(node);
            for (String key : List.of("noPrivilegeItem", "noPrivilegeItems", "desensitizationItem", "handlerInfo")) {
                JsonNode value = node.path(key);
                if (!value.isMissingNode() && !value.isNull() && (!(value.isArray() || value.isObject()) || !value.isEmpty())) throw new IOException("SOURCE_PERMISSION_INCOMPLETE");
            }
            for (String key : List.of("partial", "isPartial", "restricted", "isRestricted", "incomplete")) {
                JsonNode value = node.path(key);
                if (!value.isMissingNode() && !value.isNull() && bool(value)) throw new IOException("SOURCE_INCOMPLETE");
            }
            for (String key : List.of("hasMore", "hasNext", "hasNextPage", "isLastPage", "lastPage")) {
                JsonNode value = node.path(key);
                if (value.isMissingNode() || value.isNull()) continue;
                boolean candidate = bool(value);
                if (key.equals("isLastPage") || key.equals("lastPage")) candidate = !candidate;
                if (more != null && more != candidate) throw new IOException("SOURCE_PAGE_CONTRADICTORY");
                more = candidate;
            }
            JsonNode index = node.path("pageIndex"), size = node.path("pageSize"), offset = node.path("offset"), count = node.path("total");
            long expectedIndex = policy.paging() == Paging.INDEX ? number(request.path("pageIndex"), false) : 0;
            if (!index.isMissingNode() && !index.isNull() && number(index, false) != expectedIndex) throw new IOException("SOURCE_PAGE_INDEX_INVALID");
            if (!size.isMissingNode() && !size.isNull() && (number(size, false) != policy.pageSize() || rows.size() > policy.pageSize())) throw new IOException("SOURCE_PAGE_SIZE_INVALID");
            if (!offset.isMissingNode() && !offset.isNull()) {
                long expectedOffset;
                try { expectedOffset = Math.multiplyExact(expectedIndex, (long) policy.pageSize()); }
                catch (ArithmeticException e) { throw new IOException("SOURCE_OFFSET_INVALID"); }
                if (number(offset, false) != expectedOffset) throw new IOException("SOURCE_OFFSET_INVALID");
            }
            if (!count.isMissingNode() && !count.isNull()) {
                long n = number(count, policy.totalException() == TotalException.CHANNEL_NEGATIVE_ONE
                        && "erp.sales.get".equals(method) && node == result.path("pageInfo"));
                if (total != null && total != n) throw new IOException("SOURCE_TOTAL_CONTRADICTORY");
                total = n;
            }
        }
        if (Boolean.TRUE.equals(more) && rows.isEmpty()) throw new IOException("SOURCE_PAGE_INCOMPLETE");
        if (total != null && total >= 0 && !(policy.totalException() == TotalException.STOCK_ZERO && "erp.stockquantity.get".equals(method) && total == 0)) {
            long expected = policy.paging() == Paging.INDEX ? (long) consumed + rows.size() : rows.size();
            if (total < expected) throw new IOException("SOURCE_TOTAL_INCOMPLETE");
        }
        return new Page(rows, more, total);
    }
    /** Checks unpaged signed metadata and outer row count, returning the untrusted result.
     * Data arrays and explicit trades arrays are counted; empty objects count zero and other
     * objects count one. Callers must validate every typed field and any scalar count. */
    public static JsonNode checkedResult(JsonNode reply, int expectedRows) throws IOException {
        if (expectedRows < 0 || reply == null || !reply.path("code").isIntegralNumber()
                || !reply.path("code").bigIntegerValue().equals(java.math.BigInteger.valueOf(200))) throw new IOException("SOURCE_FAILED");
        JsonNode result = reply.path("result"), data = result.path("data");
        if (!result.isObject() || !(data.isArray() || data.isObject())) throw new IOException("SOURCE_PAGE_INVALID");
        JsonNode context = result.path("contextId");
        if (context.isMissingNode()) context = reply.path("contextId");
        if (number(context, false) <= 0) throw new IOException("SOURCE_CONTEXT_INVALID");
        int actual = data.isArray() ? data.size() : data.isEmpty() ? 0 : data.path("trades").isArray() ? data.path("trades").size() : 1;
        if (actual != expectedRows) throw new IOException("SOURCE_ROW_COUNT_INVALID");
        for (JsonNode node : List.of(reply, result, data, reply.path("pageInfo"), result.path("pageInfo"), data.path("pageInfo"))) {
            if (node.isMissingNode() || node.isNull() || node.isArray()) continue;
            if (!node.isObject()) throw new IOException("SOURCE_PAGE_INVALID");
            rejectUnprovenContinuation(node);
            for (String key : List.of("noPrivilegeItem", "noPrivilegeItems", "desensitizationItem", "handlerInfo")) {
                JsonNode v = node.path(key);
                if (!v.isMissingNode() && !v.isNull() && (!(v.isArray() || v.isObject()) || !v.isEmpty())) throw new IOException("SOURCE_PERMISSION_INCOMPLETE");
            }
            for (String key : List.of("partial", "isPartial", "restricted", "isRestricted", "incomplete", "hasMore", "hasNext", "hasNextPage")) {
                JsonNode v = node.path(key);
                if (!v.isMissingNode() && !v.isNull() && bool(v)) throw new IOException("SOURCE_INCOMPLETE");
            }
            for (String key : List.of("isLastPage", "lastPage")) {
                JsonNode v = node.path(key);
                if (!v.isMissingNode() && !v.isNull() && !bool(v)) throw new IOException("SOURCE_INCOMPLETE");
            }
            for (String key : List.of("pageIndex", "offset")) {
                JsonNode v = node.path(key);
                if (!v.isMissingNode() && !v.isNull() && number(v, false) != 0) throw new IOException("SOURCE_PAGE_INVALID");
            }
            JsonNode pageSize = node.path("pageSize");
            if (!pageSize.isMissingNode() && !pageSize.isNull() && number(pageSize, false) < 1) throw new IOException("SOURCE_PAGE_INVALID");
            JsonNode total = node.path("total");
            if (!total.isMissingNode() && !total.isNull() && number(total, false) != expectedRows) throw new IOException("SOURCE_TOTAL_INCOMPLETE");
            for (String key : List.of("nextCursor", "nextPageToken", "cursor")) {
                JsonNode v = node.path(key);
                if (!v.isMissingNode() && !v.isNull() && !(v.isTextual() && v.asText().isEmpty())) throw new IOException("SOURCE_CURSOR_UNPROVEN");
            }
        }
        return result;
    }
    private static void rejectUnprovenContinuation(JsonNode node) throws IOException {
        for (String key : List.of("nextCursor", "nextPage", "nextPageToken", "scrollId", "cursor")) {
            JsonNode value = node.path(key);
            if (!value.isMissingNode() && !value.isNull() && !(value.isTextual() && value.asText().isEmpty()))
                throw new IOException("SOURCE_CURSOR_UNPROVEN");
        }
        for (String key : List.of("error", "errorMessage", "errorMsg", "errorCode")) {
            JsonNode value = node.path(key);
            if (value.isMissingNode() || value.isNull() || (value.isTextual() && value.asText().isEmpty())
                    || (value.isBoolean() && !value.asBoolean()) || ((value.isArray() || value.isObject()) && value.isEmpty())
                    || (key.equals("errorCode") && (value.isIntegralNumber() || value.isTextual()) && value.asText().equals("0"))) continue;
            throw new IOException("SOURCE_ERROR_REPORTED");
        }
        for (String key : List.of("isError", "hasError", "failed", "isFailed")) {
            JsonNode value = node.path(key);
            if (!value.isMissingNode() && !value.isNull() && bool(value)) throw new IOException("SOURCE_ERROR_REPORTED");
        }
        for (String key : List.of("success", "isSuccess", "complete", "isComplete")) {
            JsonNode value = node.path(key);
            if (!value.isMissingNode() && !value.isNull() && !bool(value)) throw new IOException("SOURCE_ERROR_REPORTED");
        }
    }
    private static boolean bool(JsonNode value) throws IOException {
        if (value.isBoolean()) return value.booleanValue();
        if ((value.isTextual() || value.isIntegralNumber()) && "0".equals(value.asText())) return false;
        if ((value.isTextual() || value.isIntegralNumber()) && "1".equals(value.asText())) return true;
        throw new IOException("SOURCE_FLAG_INVALID");
    }
    private static long number(JsonNode value, boolean sentinel) throws IOException {
        if (!value.isTextual() && !value.isIntegralNumber()) throw new IOException("SOURCE_NUMBER_INVALID");
        String s = value.asText();
        if (sentinel && s.equals("-1")) return -1;
        if (!s.matches("0|[1-9][0-9]{0,18}")) throw new IOException("SOURCE_NUMBER_INVALID");
        try { return Long.parseLong(s); } catch (NumberFormatException e) { throw new IOException("SOURCE_NUMBER_INVALID"); }
    }
}
