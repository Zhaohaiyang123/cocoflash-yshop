package co.yixiang.yshop.module.product.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.product.service.cocoflash.CatalogService;
import co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/product/cocoflash")
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogAdminController {
    private final CatalogService service;
    private final co.yixiang.yshop.module.product.service.cocoflash.ProductMaterialService materials;
    private final co.yixiang.yshop.module.product.service.cocoflash.ProductMutationService mutations;
    private final long tenant;
    private final co.yixiang.yshop.module.product.service.cocoflash.CatalogCategoryService categories;
    private final ObjectMapper json;
    private final co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper mapper;
    public CatalogAdminController(CatalogService service, co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper mapper, co.yixiang.yshop.module.product.service.cocoflash.ProductMaterialService materials, co.yixiang.yshop.module.product.service.cocoflash.ProductMutationService mutations, co.yixiang.yshop.module.product.service.cocoflash.CatalogCategoryService categories, ObjectMapper json, @Value("${cocoflash.catalog.tenant-id}") long tenant) { this.service=service; this.mapper=mapper; this.materials=materials; this.mutations=mutations; this.categories=categories; this.json=json; this.tenant=tenant; }
    private long tenant() {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || user.getId() == null || (user.getTenantId() != null && user.getTenantId() != tenant))
            throw new org.springframework.security.access.AccessDeniedException("Catalog tenant mismatch");
        int count = mapper.eligibleStaff(user.getId(),tenant);
        if (count != 1) throw new org.springframework.security.access.AccessDeniedException("Catalog tenant mismatch");
        return tenant;
    }
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200", content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema.StaffPageResult.class)))
    @GetMapping("/buyer-preview") @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<java.util.List<CatalogApiSchema.CustomerProduct>> buyerPreview(@RequestParam String role) {
        return result(() -> json.convertValue(service.customer(tenant(), null, null, role),
                new com.fasterxml.jackson.core.type.TypeReference<java.util.List<CatalogApiSchema.CustomerProduct>>() {}));
    }

    @GetMapping("/page") @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<CatalogApiSchema.Page> page(@RequestParam(defaultValue="1") int pageNo, @RequestParam(defaultValue="20") int pageSize,
            @RequestParam(required=false) String q, @RequestParam(required=false) String category, @RequestParam(required=false) String status, @RequestParam(required=false) String issue) {
        return result(() -> json.convertValue(service.page(tenant(),pageNo,pageSize,q,category,status,issue), CatalogApiSchema.Page.class));
    }
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200", content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema.StaffProductResult.class)))
    @GetMapping("/detail") @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<CatalogApiSchema.StaffProduct> detail(@RequestParam long id) { return result(() -> json.convertValue(service.detail(tenant(),id), CatalogApiSchema.StaffProduct.class)); }
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200", content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema.SyncResult.class)))
    @PostMapping("/sync") @PreAuthorize("@ss.hasPermission('shop:store-product:create')")
    public CommonResult<CatalogApiSchema.Sync> sync() {
        return result(() -> {
            long currentTenant = tenant();
            var result = service.sync(currentTenant);
            categories.bootstrap(currentTenant);
            return json.convertValue(result, CatalogApiSchema.Sync.class);
        });
    }
    @GetMapping("/categories") @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<java.util.List<co.yixiang.yshop.module.product.service.cocoflash.CatalogCategoryService.Category>> categories() {
        return result(() -> categories.list(tenant()));
    }
    public record NewCategory(String name) {}
    @PostMapping("/categories") @PreAuthorize("@ss.hasPermission('shop:store-product:update')")
    public CommonResult<co.yixiang.yshop.module.product.service.cocoflash.CatalogCategoryService.Category> createCategory(@RequestBody NewCategory request) {
        return result(() -> categories.create(tenant(), request.name()));
    }
    @PutMapping("/categories") @PreAuthorize("@ss.hasPermission('shop:store-product:update')")
    public CommonResult<co.yixiang.yshop.module.product.service.cocoflash.CatalogCategoryService.Category> category(
            @RequestBody co.yixiang.yshop.module.product.service.cocoflash.CatalogCategoryService.Edit edit) {
        return result(() -> categories.update(tenant(), edit));
    }
    @GetMapping("/sync-status") @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<Map<String,Object>> syncStatus() { return success(service.syncStatus(tenant())); }
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200", content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema.StaffProductResult.class)))
    @PutMapping("/presentation") @PreAuthorize("@ss.hasPermission('shop:store-product:update')")
    public CommonResult<CatalogApiSchema.StaffProduct> presentation(@RequestBody CatalogService.Presentation request) { return result(() -> json.convertValue(mutations.presentation(tenant(),SecurityFrameworkUtils.getLoginUserId(),request), CatalogApiSchema.StaffProduct.class)); }
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200", content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema.StaffProductResult.class)))
    @PutMapping("/publication") @PreAuthorize("@ss.hasPermission('shop:store-product:update')")
    public CommonResult<CatalogApiSchema.StaffProduct> publication(@RequestBody CatalogService.Publication request) { return result(() -> json.convertValue(mutations.publication(tenant(),SecurityFrameworkUtils.getLoginUserId(),request), CatalogApiSchema.StaffProduct.class)); }

    @PostMapping("/material")
    @PreAuthorize("@ss.hasPermission('shop:store-product:update')")
    public CommonResult<Map<String,String>> uploadMaterial(@RequestParam long productId, @RequestParam long version,
            @RequestParam String kind, @RequestParam org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.getSize() > 5L*1024*1024) return CommonResult.error(400,"文件为空或超过 5 MB");
        return result(() -> {
            try { return materials.upload(tenant(),productId,version,SecurityFrameworkUtils.getLoginUserId(),kind,file.getBytes()); }
            catch (java.io.IOException e) { throw new IllegalArgumentException("文件读取失败"); }
        });
    }

    @GetMapping("/history")
    @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<java.util.List<co.yixiang.yshop.module.product.service.cocoflash.ProductMaterialService.HistoryEntry>> history(@RequestParam long id) {
        return result(() -> materials.history(tenant(),id));
    }

    @GetMapping("/history-page")
    @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<co.yixiang.yshop.module.product.service.cocoflash.ProductMaterialService.HistoryPage> historyPage(
            @RequestParam long id, @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "10") int pageSize, @RequestParam(required = false) String anchor) {
        return result(() -> materials.historyPage(tenant(),id,pageNo,pageSize,anchor));
    }

    @GetMapping("/material/{id}")
    @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public org.springframework.http.ResponseEntity<byte[]> staffMaterial(@PathVariable String id, @RequestParam long productId, @RequestParam String kind) {
        return materialResponse(materials.staff(tenant(),productId,kind,id));
    }

    private static org.springframework.http.ResponseEntity<byte[]> materialResponse(co.yixiang.yshop.module.product.service.cocoflash.ProductMaterialService.Content content) {
        if (content == null) return org.springframework.http.ResponseEntity.notFound().build();
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType(content.mimeType()))
                .header("X-Content-Type-Options","nosniff").header("Content-Disposition",content.mimeType().startsWith("image/") ? "inline" : "attachment").body(content.bytes());
    }
    private <T> CommonResult<T> result(java.util.function.Supplier<T> action) {
        try { return success(action.get()); }
        catch (IllegalArgumentException e) {
            if ("Stale product version".equals(e.getMessage()) || "Stale category version".equals(e.getMessage())) return CommonResult.error(409, "商品已被修改，请刷新后重试");
            return CommonResult.error(400, "商品数据不符合要求：" + e.getMessage());
        }
    }
}
