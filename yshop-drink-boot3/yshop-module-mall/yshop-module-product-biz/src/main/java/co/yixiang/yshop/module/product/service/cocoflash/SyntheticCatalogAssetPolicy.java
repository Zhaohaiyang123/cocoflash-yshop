package co.yixiang.yshop.module.product.service.cocoflash;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Asset policy for this local synthetic adapter, not a real document approval. */
@Component
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class SyntheticCatalogAssetPolicy {
    @org.springframework.beans.factory.annotation.Value("${cocoflash.catalog.source:synthetic}")
    private String source = "synthetic";

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ProductMaterialService materials;

    public void validate(long tenant, long product, String image, String document) {
        if (!safeImage(image) && (materials == null || !materials.belongs(tenant,product,"IMAGE",image)))
            throw new IllegalArgumentException("图片须属于当前商品");
        if (document != null && !document.isBlank() && !isPublicProductDocument(tenant,product,document))
            throw new IllegalArgumentException("证照须属于当前商品");
    }

    public boolean isPublicProductDocument(long tenant, long product, String document) {
        return isPublicProductDocument(document) || materials != null && materials.belongs(tenant,product,"REGISTRATION",document);
    }

    public void validate(String image, String document) {
        if (!safeImage(image)) throw new IllegalArgumentException("图片地址必须是本地演示图片");
        if (document != null && !document.isBlank() && !isPublicProductDocument(document))
            throw new IllegalArgumentException("本地演示证照只能使用指定的演示资料地址");
    }
    public boolean isPublicProductDocument(String document) {
        return "synthetic".equals(source) && "/app-api/product/cocoflash/demo-document".equals(document);
    }
    private boolean safeImage(String image) {
        if (image == null) return false;
        if (image.isEmpty()) return true;
        return "synthetic".equals(source) && image.matches("/app-api/product/cocoflash/image/[abcd]\\.jpg");
    }
}
