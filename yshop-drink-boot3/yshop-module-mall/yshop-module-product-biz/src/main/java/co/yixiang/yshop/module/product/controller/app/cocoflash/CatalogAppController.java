package co.yixiang.yshop.module.product.controller.app.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi;
import co.yixiang.yshop.module.product.service.cocoflash.CatalogCategoryService;
import co.yixiang.yshop.module.product.service.cocoflash.ProductMaterialService;
import org.springframework.jdbc.core.JdbcTemplate;
import co.yixiang.yshop.module.product.service.cocoflash.CatalogService;
import co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.annotation.security.PermitAll;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/product/cocoflash")
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogAppController {
    private final CatalogService service;
    private final ProductMaterialService materials;
    private final long tenant;
    private final CatalogCategoryService categories;
    private final ObjectMapper json;
    private final BuyerQualificationApi buyers;
    private final JdbcTemplate db;
    public CatalogAppController(CatalogService service, ProductMaterialService materials,
                                CatalogCategoryService categories, ObjectMapper json,
                                BuyerQualificationApi buyers, JdbcTemplate db,
                                @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.service = service;
        this.materials = materials;
        this.categories = categories;
        this.json = json;
        this.buyers = buyers;
        this.db = db;
        this.tenant = tenant;
    }

    public record PublicCategory(long id, String name, int sort, List<String> filters) {}
    @PermitAll @GetMapping("/categories")
    public CommonResult<List<PublicCategory>> categories() {
        return success(categories.list(tenant).stream()
                .map(category -> new PublicCategory(category.id(),category.name(),category.sort(),category.filters())).toList());
    }

    @PermitAll @GetMapping("/material/{id}")
    public org.springframework.http.ResponseEntity<byte[]> material(@PathVariable String id) {
        var content = materials.published(tenant,id);
        if (content == null) return org.springframework.http.ResponseEntity.notFound().build();
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType(content.mimeType()))
                .header("X-Content-Type-Options","nosniff").header("Content-Disposition",content.mimeType().startsWith("image/") ? "inline" : "attachment").body(content.bytes());
    }
    @PermitAll @GetMapping(value="/demo-document", produces="text/html;charset=UTF-8")
    public String demoDocument() {
        return "<!doctype html><html lang=\"zh-CN\"><meta charset=\"utf-8\"><title>本地演示资料</title>" +
                "<body><h1>合成本地演示资料</h1><p>这是测试用文字，不是产品注册证，也不是医疗证明。</p></body></html>";
    }
    @PermitAll @GetMapping(value="/demo-document.txt", produces="text/plain;charset=UTF-8")
    public String demoDocumentText() {
        return "合成本地演示资料\n这是测试用文字，不是产品注册证，也不是医疗证明。";
    }
    @PermitAll @GetMapping("/image/{name}")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> image(@PathVariable String name) {
        if (!java.util.Set.of("a.jpg", "b.jpg", "c.jpg", "d.jpg").contains(name)) return org.springframework.http.ResponseEntity.notFound().build();
        var image = new org.springframework.core.io.ClassPathResource("static/cocoflash/" + name);
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.IMAGE_JPEG).body(image);
    }
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode="200", content=@io.swagger.v3.oas.annotations.media.Content(schema=@io.swagger.v3.oas.annotations.media.Schema(implementation=co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema.CustomerListResult.class)))
    @PermitAll @GetMapping("/catalog")
    public CommonResult<List<CatalogApiSchema.CustomerProduct>> catalog(@RequestParam(required=false) String q, @RequestParam(required=false) String category) {
        var user = co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils.getLoginUser();
        String role = "RETAIL";
        if (user != null && co.yixiang.yshop.framework.common.enums.UserTypeEnum.MEMBER.getValue().equals(user.getUserType())) {
            if (user.getTenantId() != null && user.getTenantId() != tenant) throw new org.springframework.security.access.AccessDeniedException("Buyer tenant mismatch");
            Integer count = db.queryForObject("SELECT COUNT(*) FROM yshop_user WHERE id=? AND tenant_id=? AND deleted=0 AND status=0", Integer.class, user.getId(), tenant);
            if (!Integer.valueOf(1).equals(count)) throw new org.springframework.security.access.AccessDeniedException("Buyer unavailable");
            role = buyers.effectiveBuyer(tenant,user.getId()).role();
        }
        return success(json.convertValue(service.customer(tenant,q,category,role), new TypeReference<List<CatalogApiSchema.CustomerProduct>>(){}));
    }
}
