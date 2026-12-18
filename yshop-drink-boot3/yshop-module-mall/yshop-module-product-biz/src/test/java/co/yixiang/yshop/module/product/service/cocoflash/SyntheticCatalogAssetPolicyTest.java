package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SyntheticCatalogAssetPolicyTest {
    private final SyntheticCatalogAssetPolicy policy = new SyntheticCatalogAssetPolicy();
    @Test void allowsOnlyClearlySyntheticLocalAssets() {
        assertDoesNotThrow(() -> policy.validate("/app-api/product/cocoflash/image/a.jpg", "/app-api/product/cocoflash/demo-document"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("https://example.invalid/image.jpg", ""));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("/app-api/product/cocoflash/image/a.jpg", "/app-api/product/cocoflash/image/a.jpg"));
        assertThrows(IllegalArgumentException.class, () -> policy.validate("/admin-api/infra/file/1/get/private.jpg", ""));
    }
    @Test void vendorSampleRequiresProductBoundMaterials() {
        org.springframework.test.util.ReflectionTestUtils.setField(policy, "source", "jackyun-test-sample");
        assertDoesNotThrow(() -> policy.validate(1, 2, "", ""));
        assertThrows(IllegalArgumentException.class, () -> policy.validate(1, 2,
                "/app-api/product/cocoflash/image/a.jpg", ""));
        assertThrows(IllegalArgumentException.class, () -> policy.validate(1, 2, "",
                "/app-api/product/cocoflash/demo-document"));
        assertFalse(policy.isPublicProductDocument(1, 2, "/app-api/product/cocoflash/demo-document"));
        var materials = org.mockito.Mockito.mock(ProductMaterialService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(policy, "materials", materials);
        String image = "/app-api/product/cocoflash/material/0123456789abcdef0123456789abcdef";
        String document = "/app-api/product/cocoflash/material/abcdef0123456789abcdef0123456789";
        org.mockito.Mockito.when(materials.belongs(1L, 2L, "IMAGE", image)).thenReturn(true);
        org.mockito.Mockito.when(materials.belongs(1L, 2L, "REGISTRATION", document)).thenReturn(true);
        assertDoesNotThrow(() -> policy.validate(1, 2, image, document));
        assertTrue(policy.isPublicProductDocument(1, 2, document));
        assertThrows(IllegalArgumentException.class, () -> policy.validate(1, 3, image, document));
    }

}
