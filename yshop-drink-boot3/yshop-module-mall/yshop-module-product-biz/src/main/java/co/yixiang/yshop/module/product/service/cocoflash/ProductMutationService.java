package co.yixiang.yshop.module.product.service.cocoflash;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;

@Service
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class ProductMutationService {
    private final CatalogService catalog;
    private final ProductMaterialService materials;
    private final CatalogCategoryService categories;
    public ProductMutationService(CatalogService catalog, ProductMaterialService materials, CatalogCategoryService categories) {
        this.catalog=catalog; this.materials=materials; this.categories=categories;
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> presentation(long tenant, long actor, CatalogService.Presentation request) {
        var before = catalog.detail(tenant,request.id());
        String category = request.category();
        if (request.categoryId() != null) category = categories.name(tenant, request.categoryId());
        else if (!java.util.Objects.equals(category, before.get("category"))) category = categories.resolveChangedName(tenant, category);
        request = new CatalogService.Presentation(request.id(), request.version(), request.displayName(),
                request.description(), request.image(), category, request.sort(), request.registration(), request.prices());
        var after = catalog.presentation(tenant,request);
        materials.record(tenant,request.id(),actor,"PRESENTATION",before,after);
        return after;
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> publication(long tenant, long actor, CatalogService.Publication request) {
        var before = catalog.detail(tenant,request.id());
        var after = catalog.publication(tenant,request);
        materials.record(tenant,request.id(),actor,"PUBLICATION",before,after);
        return after;
    }
}
