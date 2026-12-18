package co.yixiang.yshop.module.product.controller.cocoflash;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Response schemas for the generated OpenAPI document. */
public final class CatalogApiSchema {
    private CatalogApiSchema() {}
    public record Dimension(String key, String name, String unit) {}
    public record Issue(long skuId, String code, String message) {}
    public record Prices(@io.swagger.v3.oas.annotations.media.Schema(nullable=true) Integer retailFen,
                         @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Integer storeFen,
                         @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Integer wholesaleFen) {}
    public record Registration(boolean required, String number, String documentUrl, @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING, pattern="yyyy-MM-dd") @io.swagger.v3.oas.annotations.media.Schema(nullable=true) LocalDate validUntil) {}
    public record StaffSku(long id, Map<String,String> values, @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Long availableBoxes, String erpSkuCode,
                           String barcode, boolean active, boolean published, Prices prices, List<Issue> issues) {}
    public record CustomerSku(long id, Map<String,String> values, @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Long availableBoxes, @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Integer priceFen,
                              boolean buyable, String reason,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                              @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Long originalProductId) {
        public CustomerSku(long id, Map<String,String> values, Long availableBoxes, Integer priceFen, boolean buyable, String reason) {
            this(id, values, availableBoxes, priceFen, buyable, reason, null);
        }
    }
    public record StaffProduct(long id, String displayName, String description, String image, String category,
                               @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Long categoryId, int sort, List<Dimension> dimensions, List<StaffSku> skus, String sourceCode,
                               long version, Registration registration, String status, List<Issue> issues, String syncedAt) {}
    public record CustomerProduct(long id, String displayName, String description, String image, String category,
                                  @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Long categoryId, int sort, List<Dimension> dimensions, List<CustomerSku> skus,
                                  @io.swagger.v3.oas.annotations.media.Schema(nullable=true) Registration registration) {}
    public record Page(List<StaffProduct> list, long total) {}
    public record Sync(int products, int skus, int issues) {}
    public record StaffPageResult(int code, Page data, String msg) {}
    public record StaffProductResult(int code, StaffProduct data, String msg) {}
    public record CustomerListResult(int code, List<CustomerProduct> data, String msg) {}
    public record SyncResult(int code, Sync data, String msg) {}
}
