package co.yixiang.yshop.module.product.service.cocoflash;

import java.util.List;
import java.util.Map;

/** A configured source delivers pages from one fixed instance and scope. */
public interface CatalogSource {
    record Dimension(String key, String name, String unit) {}
    record Sku(String id, String code, String barcode, Map<String, String> values,
               Integer availableBoxes, boolean active, List<CatalogPublicationRules.Issue> issues) {}
    record Product(String id, String code, String name, String category, boolean registrationRequired,
                   List<Dimension> dimensions, List<Sku> skus, String retailProductKind) {
        public Product(String id, String code, String name, String category, boolean registrationRequired, List<Dimension> dimensions, List<Sku> skus) {
            this(id,code,name,category,registrationRequired,dimensions,skus,"UNKNOWN");
        }
    }
    record Page(String instance, String scope, String cursor, String nextCursor,
                boolean authoritative, List<Product> products) {}
    String instance();
    String scope();
    Page read(String cursor);
}
