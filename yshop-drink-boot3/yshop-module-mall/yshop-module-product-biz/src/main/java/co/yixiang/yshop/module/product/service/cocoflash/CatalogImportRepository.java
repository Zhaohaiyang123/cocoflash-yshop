package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Imports a complete source snapshot. Mall-owned fields are never updated by sync. */
@Repository
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogImportRepository {
    private final CatalogMapper mapper;
    private final ObjectMapper json;
    public CatalogImportRepository(CatalogMapper mapper, ObjectMapper json) { this.mapper=mapper; this.json=json; }

    @Transactional(rollbackFor=Exception.class)
    public void importComplete(long tenant, List<SyntheticCatalogSource.Product> products) {
        var converted = products.stream().map(p -> new CatalogSource.Product(p.code(), p.code(), p.name(), p.category(),
                p.registrationRequired(), p.dimensions().stream().map(d -> new CatalogSource.Dimension(d.key(), d.name(), d.unit())).toList(),
                p.skus().stream().map(s -> new CatalogSource.Sku(s.code(), s.code(), s.barcode(), s.values(), s.availableBoxes(), s.active(), s.issues())).toList(),p.retailProductKind())).toList();
        importComplete(tenant, "local-synthetic", "local-all", converted);
    }

    @Transactional(rollbackFor=Exception.class)
    public void importComplete(long tenant, String instance, String scope, List<CatalogSource.Product> products) {
        if (products == null || products.isEmpty()) throw new IllegalArgumentException("Empty or incomplete catalog snapshot");
        String source = hex(instance,128);
        if (mapper.registeredScope(tenant,source,hex(scope,128)) != 1)
            throw new IllegalArgumentException("该货源的同步范围未登记");
        for (var product : products) {
            if (!Set.of("UNKNOWN","SEALED_LENS","ACCESSORY").contains(product.retailProductKind())) throw new IllegalArgumentException("商品类型不明确");
            if (product.id() == null || product.id().isBlank() || product.code() == null || product.code().isBlank() || product.skus() == null || product.skus().isEmpty())
                throw new IllegalArgumentException("Incomplete product in catalog snapshot");
            var existingProduct = mapper.lockSourceProduct(tenant, hex(instance,128), hex(scope,128), hex(product.id(),255));
            boolean changed = false;
            long productId;
            if (existingProduct == null) {
                var nativeProduct = args("tenant",tenant,"name",product.name());
                mapper.insertNativeProduct(nativeProduct);
                productId = ((Number)nativeProduct.get("id")).longValue();
                mapper.insertCatalogProduct(args("productId",productId,"tenant",tenant,"instance",hex(instance,128),"scope",hex(scope,128),"code",hex(product.id(),255),"displayCode",product.code(),"name",product.name(),
                        "image",image(product.code()),"category",product.category(),"required",product.registrationRequired(),"dimensions",serialize(product.dimensions()),"kind",product.retailProductKind()));
            } else {
                productId = ((Number)existingProduct.get("product_id")).longValue();
                changed = !Objects.equals(existingProduct.get("source_display_code"),product.code()) || !jsonEqual(existingProduct.get("dimensions"),product.dimensions()) ||
                        flag(existingProduct.get("registration_required")) != product.registrationRequired() || !Objects.equals(existingProduct.get("retail_product_kind"),product.retailProductKind());
                mapper.syncProduct(args("displayCode",product.code(),"dimensions",serialize(product.dimensions()),"required",product.registrationRequired(),"kind",product.retailProductKind(),"id",productId,"tenant",tenant));
            }
            for (var sku : product.skus()) {
                if (sku.id() == null || sku.id().isBlank() || sku.code() == null || sku.code().isBlank() || sku.values() == null || sku.issues() == null)
                    throw new IllegalArgumentException("Incomplete SKU in catalog snapshot");
                var existing = mapper.lockIdentity(source, hex(sku.id(),255));
                long skuId;
                if (existing == null) {
                    var nativeSku = args("productId",productId,"code",sku.code(),"unique",UUID.randomUUID().toString());
                    mapper.insertNativeSku(nativeSku);
                    skuId = ((Number)nativeSku.get("id")).longValue();
                    mapper.insertIdentity(skuId,source,hex(sku.id(),255));
                    changed = true;
                } else {
                    skuId = ((Number)existing.get("sku_id")).longValue();
                    if (((Number)existing.get("product_id")).longValue() != productId)
                        throw new IllegalStateException("Source SKU identity belongs to another product or tenant: " + sku.code());
                    if (existing.get("values_json") == null || existing.get("issues") == null)
                        throw new IllegalStateException("Source SKU identity has no catalog record: " + sku.code());
                    changed |= !Objects.equals(existing.get("source_display_code"),sku.code()) || !Objects.equals(existing.get("barcode"),sku.barcode()) ||
                            !Objects.equals(integer(existing.get("available_boxes")),sku.availableBoxes()) ||
                            flag(existing.get("active")) != sku.active() ||
                            !jsonEqual(existing.get("values_json"),sku.values()) || !jsonEqual(existing.get("issues"),sku.issues());
                }
                var data = args("skuId",skuId,"productId",productId,"displayCode",sku.code(),"barcode",sku.barcode(),"values",serialize(sku.values()),
                        "stock",sku.availableBoxes(),"active",sku.active(),"issues",serialize(sku.issues()));
                if (existing == null) mapper.insertCatalogSku(data);
                else if (mapper.syncSku(data) != 1) throw new IllegalStateException("Source SKU identity has no catalog record: " + sku.code());
            }
            if (existingProduct != null && changed) mapper.incrementSourceVersion(tenant,productId);
        }
    }
    private boolean jsonEqual(Object stored, Object value) {
        try { return stored != null && json.readTree(stored.toString()).equals(json.valueToTree(value)); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid persisted source snapshot",e); }
    }
    private static Integer integer(Object value) { return value == null ? null : ((Number)value).intValue(); }
    private static boolean flag(Object value) { return value instanceof Boolean b ? b : ((Number)value).intValue() != 0; }
    private String serialize(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalArgumentException("Invalid catalog snapshot",e); }
    }
    private static String image(String code) {
        return switch (code) {
            case "TEST-A" -> "/app-api/product/cocoflash/image/a.jpg";
            case "TEST-B" -> "/app-api/product/cocoflash/image/b.jpg";
            case "TEST-C" -> "/app-api/product/cocoflash/image/c.jpg";
            case "TEST-D" -> "/app-api/product/cocoflash/image/d.jpg";
            default -> "";
        };
    }
    static Map<String,Object> args(Object... values) {
        var result = new HashMap<String,Object>();
        for (int i=0; i<values.length; i+=2) result.put((String)values[i],values[i+1]);
        return result;
    }
    private static String hex(String value, int maxBytes) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > maxBytes) throw new IllegalArgumentException("Source identifier length is invalid");
        return HexFormat.of().formatHex(bytes);
    }
}
