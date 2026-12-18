package co.yixiang.yshop.module.product.controller.app.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.module.product.service.cocoflash.StorePublicService;
import jakarta.annotation.security.PermitAll;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/product/cocoflash/store-public")
@ConditionalOnProperty(name="cocoflash.catalog.enabled",havingValue="true")
public class StorePublicAppController {
    private final StorePublicService service;
    private final long tenant;
    public StorePublicAppController(StorePublicService service,@Value("${cocoflash.catalog.tenant-id}") long tenant) { this.service=service; this.tenant=tenant; }
    @PermitAll @GetMapping
    public CommonResult<StorePublicService.Details> get() { return success(service.published(tenant)); }
    @PermitAll @GetMapping("/file/{id}")
    public ResponseEntity<byte[]> document(@PathVariable String id) {
        var content=service.document(tenant,id,false);
        if(content==null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.mimeType())).header("Cache-Control","no-store")
                .header("X-Content-Type-Options","nosniff")
                .header("Content-Disposition",content.mimeType().startsWith("image/")?"inline":"attachment").body(content.bytes());
    }
}
