package co.yixiang.yshop.module.product.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import co.yixiang.yshop.module.product.service.cocoflash.StorePublicService;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/product/cocoflash/store-public")
@ConditionalOnProperty(name="cocoflash.catalog.enabled",havingValue="true")
public class StorePublicAdminController {
    private final StorePublicService service;
    private final CatalogMapper catalog;
    private final long tenant;
    public StorePublicAdminController(StorePublicService service,CatalogMapper catalog,@Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.service=service; this.catalog=catalog; this.tenant=tenant;
    }
    private long actor() {
        var user=SecurityFrameworkUtils.getLoginUser();
        if(user==null || user.getId()==null || (user.getTenantId()!=null && user.getTenantId()!=tenant) || catalog.eligibleStaff(user.getId(),tenant)!=1)
            throw new AccessDeniedException("门店资料无权访问");
        return user.getId();
    }
    private <T> CommonResult<T> result(java.util.function.Supplier<T> action) {
        try { return success(action.get()); } catch(IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }
    @GetMapping @PreAuthorize("@ss.hasPermission('store:shop:update')")
    public CommonResult<StorePublicService.View> get() { actor(); return success(service.staff(tenant)); }
    @GetMapping("/history") @PreAuthorize("@ss.hasPermission('store:shop:update')")
    public CommonResult<List<Map<String,Object>>> history() { actor(); return success(service.history(tenant)); }
    @PutMapping("/{action}") @PreAuthorize("@ss.hasPermission('store:shop:update')")
    public CommonResult<StorePublicService.View> change(@PathVariable String action,@RequestBody StorePublicService.Change request) {
        long id=actor(); return result(() -> service.change(tenant,id,action,request));
    }
    @GetMapping("/file/{id}") @PreAuthorize("@ss.hasPermission('store:shop:update')")
    public org.springframework.http.ResponseEntity<byte[]> document(@PathVariable String id) {
        actor();
        var content=service.document(tenant,id,true);
        if(content==null) return org.springframework.http.ResponseEntity.notFound().build();
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.parseMediaType(content.mimeType()))
                .header("Cache-Control","no-store").header("X-Content-Type-Options","nosniff").body(content.bytes());
    }
    @PostMapping("/file") @PreAuthorize("@ss.hasPermission('store:shop:update')")
    public CommonResult<Map<String,String>> upload(@RequestParam MultipartFile file) {
        long id=actor();
        return result(() -> {
            if(file==null || file.getSize()>5L*1024*1024) throw new IllegalArgumentException("文件为空或超过 5 MB");
            try { return Map.of("id",service.upload(tenant,id,file.getBytes())); }
            catch(java.io.IOException e) { throw new IllegalArgumentException("文件读取失败"); }
        });
    }
}
