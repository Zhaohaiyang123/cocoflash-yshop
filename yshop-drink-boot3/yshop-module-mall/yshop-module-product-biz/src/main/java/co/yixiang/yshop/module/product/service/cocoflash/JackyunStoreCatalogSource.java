package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunGateway;
import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunPageEvidence;
import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest;
import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest.Article;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

/** Restricted, evidence-complete snapshot of the approved synthetic test company. */
public final class JackyunStoreCatalogSource implements CatalogSource {
    @FunctionalInterface public interface Transport { JsonNode call(String method, ObjectNode body) throws IOException; }
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WAREHOUSE = "CF0002W261201", WAREHOUSE_ID = "2625123451488633856";
    private static final int SIZE = 100;
    private final Transport transport;
    private final List<Article> articles;
    private final List<Dimension> dimensions;
    public JackyunStoreCatalogSource(Transport transport) { this(transport, JackyunTestManifest.articles(), List.of(new Dimension("specification", "规格", ""))); }
    // Fixture-only injection; application configuration always uses the fixed manifest above.
    JackyunStoreCatalogSource(Transport transport, List<Article> articles, List<Dimension> dimensions) {
        this.transport = Objects.requireNonNull(transport); this.articles = List.copyOf(articles); this.dimensions = List.copyOf(dimensions);
        if (articles.isEmpty() || dimensions.isEmpty() || articles.stream().map(Article::skuId).distinct().count() != articles.size()
                || dimensions.stream().map(Dimension::key).distinct().count() != dimensions.size()) throw new IllegalArgumentException("MANIFEST_INVALID");
    }
    @Override public String instance() { return JackyunSampleCatalogSource.INSTANCE; }
    @Override public String scope() { return "warehouse-CF0002W261201-approved-test-goods-v1"; }
    @Override public Page read(String cursor) {
        if (cursor != null) throw new IllegalArgumentException("测试货源游标不正确");
        try {
            try { warehouse(); }
            catch (IOException | ArithmeticException e) { throw new SourceReadFailure("仓库读取失败，请检查仓库配置后重试", List.of()); }
            Map<String,List<Article>> groups = new LinkedHashMap<>();
            for (Article a : articles) groups.computeIfAbsent(a.goodsCode(), k -> new ArrayList<>()).add(a);
            List<Product> products = new ArrayList<>();
            for (var group : groups.entrySet()) products.add(product(group.getKey(), group.getValue()));
            return new Page(instance(), scope(), null, null, false, List.copyOf(products));
        } catch (IOException | ArithmeticException e) {
            String code = e.getMessage();
            if (code == null || !code.matches("[A-Z_]{3,64}")) code = "SOURCE_FAILED";
            throw new IllegalStateException("测试货源读取不完整或范围未核实: " + code);
        }
    }
    private JackyunPageEvidence.Page page(String method, ObjectNode request, String field, JackyunPageEvidence.Paging paging,
                                          JackyunPageEvidence.TotalException exception, int consumed) throws IOException {
        JsonNode reply = transport.call(method, request);
        JackyunGateway.validateReadStatus(reply);
        return JackyunPageEvidence.accept(method, reply, request, field,
                new JackyunPageEvidence.Policy(paging, SIZE, exception), consumed);
    }
    private void warehouse() throws IOException {
        ObjectNode q = JSON.createObjectNode().put("code", WAREHOUSE).put("includeDeleteAndBlockup", "1").put("pageIndex", 0).put("pageSize", SIZE);
        var first = page("erp.warehouse.get", q, "warehouseInfo", JackyunPageEvidence.Paging.INDEX, JackyunPageEvidence.TotalException.NONE, 0);
        if (first.rows().size() != 1 || Boolean.TRUE.equals(first.more()) || (first.total() != null && first.total() != 1)) throw new IOException("WAREHOUSE_INCOMPLETE");
        JsonNode w = first.rows().get(0);
        if (!WAREHOUSE_ID.equals(id(w,"warehouseId")) || !WAREHOUSE.equals(text(w,"warehouseCode")) || !"0002".equals(text(w,"warehouseCompanyCode"))
                || !"技术测试用".equals(text(w,"warehouseCompanyName")) || !"0001".equals(text(w,"warehouseDepartCode"))
                || flag(w,"isDelete") || flag(w,"isBlockup")) throw new IOException("WAREHOUSE_SCOPE_INVALID");
        var tail = page("erp.warehouse.get", q.put("pageIndex",1), "warehouseInfo", JackyunPageEvidence.Paging.INDEX, JackyunPageEvidence.TotalException.NONE, 1);
        if (!tail.rows().isEmpty() || Boolean.TRUE.equals(tail.more()) || (tail.total()!=null && tail.total()!=1)) throw new IOException("WAREHOUSE_TAIL_INVALID");
    }
    private Product product(String code, List<Article> expected) throws IOException {
        boolean lens = code.equals("CFLENS261216A") && articles.equals(JackyunTestManifest.articles());
        List<Dimension> productDimensions = lens ? List.of(new Dimension("color", "颜色", ""), new Dimension("power", "光度", "度")) : dimensions;
        Map<String,Article> wanted = new LinkedHashMap<>(); for (Article a : expected) wanted.put(a.skuId(), a);
        Set<String> seen = new HashSet<>(); List<Sku> skus = new ArrayList<>(); String cursor = "0", name = null, parent = null;
        Boolean priorMore = null;
        List<String> known = new ArrayList<>();
        try {
        for (int p=0; p<1000; p++) {
            ObjectNode q = JSON.createObjectNode().put("goodsNos",code).put("maxSkuId",cursor).put("isQueryDelete","1").put("pageSize",SIZE);
            var page = page("erp.storage.goodslist",q,"goods",JackyunPageEvidence.Paging.CURSOR,JackyunPageEvidence.TotalException.NONE,seen.size());
            if (priorMore != null && priorMore == page.rows().isEmpty()) throw new IOException("GOODS_PAGE_INCOMPLETE");
            if (page.total()!=null && page.total() > expected.size()-seen.size()) throw new IOException("GOODS_TOTAL_INCOMPLETE");
            if (page.rows().isEmpty()) {
                if (seen.size()!=wanted.size()) throw new IOException("GOODS_MISSING");
                return new Product(parent,code,name,"",lens,productDimensions,List.copyOf(skus), lens ? "SEALED_LENS" : articles.equals(JackyunTestManifest.articles()) ? "ACCESSORY" : "UNKNOWN");
            }
            String next = cursor;
            for (JsonNode row : page.rows()) {
                String sku = id(row,"skuId"), goodsId = id(row,"goodsId"), goodsName = text(row,"goodsName"), spec = text(row,"skuName");
                Article a = wanted.get(sku);
                if (a == null || !seen.add(sku) || new BigInteger(sku).compareTo(new BigInteger(cursor)) <= 0 || !a.goodsId().equals(goodsId)
                        || !code.equals(text(row,"goodsNo")) || !a.skuCode().equals(text(row,"skuNo"))
                        || !a.barcode().equals(text(row,"skuBarcode")) || !a.specification().equals(spec)
                        || !"盒".equals(text(row,"unitName")) || !baseUnit(row.path("goodsUnit"))) throw new IOException("GOODS_SCOPE_INVALID");
                if (parent != null && (!parent.equals(goodsId) || !name.equals(goodsName))) throw new IOException("GOODS_CONTRADICTORY");
                parent=goodsId; name=goodsName;
                boolean active = !flag(row,"isBlockup") & !flag(row,"isDelete") & !flag(row,"isStopSelling") & !flag(row,"skuIsBlockup");
                Map<String,String> values = new LinkedHashMap<>();
                if (lens) { String[] parts = spec.split(" "); if (parts.length != 2 || !parts[1].matches("[0-9]+度")) throw new IOException("GOODS_SCOPE_INVALID"); values.put("color",parts[0]); values.put("power",parts[1].substring(0,parts[1].length()-1)); }
                else for (Dimension d : dimensions) values.put(d.key(), d.key().equals("specification") ? spec : text(row,d.key()));
                Integer quantity;
                try { quantity = stock(a); }
                catch (IOException e) { throw new StockReadFailure(a.skuCode()); }
                skus.add(new Sku(sku,a.skuCode(),a.barcode(),Map.copyOf(values),quantity,active,List.of()));
                known.add(a.skuCode());
                if (new BigInteger(sku).compareTo(new BigInteger(next)) > 0) next=sku;
            }
            if (Boolean.FALSE.equals(page.more()) && seen.size() < wanted.size()) throw new IOException("GOODS_PAGE_INCOMPLETE");
            priorMore=page.more(); cursor=next;
        }
        throw new IOException("GOODS_PAGE_LIMIT");
        } catch (IOException | ArithmeticException e) {
            throw new SourceReadFailure("商品读取失败，请检查商品资料后重试", known.isEmpty() ? List.of(code) : known);
        }
    }
    static class SourceReadFailure extends IllegalStateException {
        final List<String> affected;
        SourceReadFailure(String message, Collection<String> codes) {
            super(message);
            affected = codes.stream().filter(Objects::nonNull).filter(code -> code.matches("[A-Za-z0-9_-]{1,80}")).distinct().limit(100).toList();
        }
    }
    static final class StockReadFailure extends SourceReadFailure {
        StockReadFailure(String sku) { super("库存读取失败，请重试", sku == null ? List.of() : List.of(sku)); }
    }
    private Integer stock(Article a) throws IOException {
        ObjectNode q = JSON.createObjectNode().put("warehouseCode",WAREHOUSE).put("goodsNo",a.goodsCode()).put("skuName",a.specification())
                .put("unitName","盒").put("pageIndex",0).put("pageSize",SIZE).put("isChannelReserve",0);
        var first = page("erp.stockquantity.get",q,"goodsStockQuantity",JackyunPageEvidence.Paging.INDEX,JackyunPageEvidence.TotalException.STOCK_ZERO,0);
        if (first.rows().size()!=1 || Boolean.TRUE.equals(first.more()) || (first.total()!=null && first.total()!=0 && first.total()!=1)) throw new IOException("STOCK_INCOMPLETE");
        JsonNode r=first.rows().get(0);
        if (!WAREHOUSE_ID.equals(id(r,"warehouseId")) || !WAREHOUSE.equals(text(r,"warehouseCode")) || !a.goodsId().equals(id(r,"goodsId"))
                || !a.skuId().equals(id(r,"skuId")) || !a.goodsCode().equals(text(r,"goodsNo")) || !a.specification().equals(text(r,"skuName"))
                || !"盒".equals(text(r,"unitName")) || id(r,"quantityId").equals("0") || (r.hasNonNull("skuBarcode") && !a.barcode().equals(text(r,"skuBarcode")))) throw new IOException("STOCK_SCOPE_INVALID");
        var tail=page("erp.stockquantity.get",q.put("pageIndex",1),"goodsStockQuantity",JackyunPageEvidence.Paging.INDEX,JackyunPageEvidence.TotalException.STOCK_ZERO,1);
        if (!tail.rows().isEmpty() || Boolean.TRUE.equals(tail.more()) || (first.total()!=null && tail.total()!=null && !first.total().equals(tail.total()))) throw new IOException("STOCK_TAIL_INVALID");
        JsonNode n=r.path("useQuantity"); if (n.isMissingNode()) throw new IOException("STOCK_MISSING"); if (n.isNull()) return null;
        if (!n.isTextual() && !n.isNumber()) throw new IOException("STOCK_INVALID");
        try { int value=new BigDecimal(n.asText()).intValueExact(); if (value<0) throw new IOException("STOCK_INVALID"); return value; }
        catch (NumberFormatException | ArithmeticException e) { throw new IOException("STOCK_INVALID"); }
    }
    private static String text(JsonNode node,String key) throws IOException { JsonNode v=node.path(key); if (!v.isTextual() || v.asText().isBlank()) throw new IOException("FIELD_INVALID"); return v.asText(); }
    private static String id(JsonNode node,String key) throws IOException { JsonNode v=node.path(key); if ((!v.isTextual() && !v.isIntegralNumber()) || !v.asText().matches("[1-9][0-9]{0,18}")) throw new IOException("ID_INVALID"); return v.asText(); }
    private static boolean flag(JsonNode node,String key) throws IOException { JsonNode v=node.path(key); if (v.isBoolean()) return v.asBoolean(); if ((v.isTextual() || v.isIntegralNumber()) && "0".equals(v.asText())) return false; if ((v.isTextual() || v.isIntegralNumber()) && "1".equals(v.asText())) return true; throw new IOException("FLAG_INVALID"); }
    private static boolean baseUnit(JsonNode u) throws IOException { if (u.isObject()) return flag(u,"isBaseUnit") && "盒".equals(text(u,"unitName")); if (!u.isArray()) return false; int count=0; boolean match=false; for (JsonNode x:u) if (flag(x,"isBaseUnit")) {count++; match="盒".equals(text(x,"unitName"));} return count==1 && match; }
    @Configuration(proxyBeanMethods=false) @Profile("jackyun-test-store")
    @ConditionalOnExpression("'${cocoflash.catalog.enabled:false}' == 'true' && '${cocoflash.catalog.source:synthetic}' == 'jackyun-test-store'")
    static class SourceConfiguration { @Bean CatalogSource jackyunStoreCatalogSource(JackyunGateway gateway) { return new JackyunStoreCatalogSource(gateway::call); } }
}
