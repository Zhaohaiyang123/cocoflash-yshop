package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SyntheticCatalogSourceTest {
    @Test void snapshotContainsRealCombinationsAndUnknownStock() {
        var products = SyntheticCatalogSource.readCompleteSnapshot();
        assertEquals(4, products.get(0).dimensions().size());
        assertEquals(3, products.get(1).dimensions().size());
        assertEquals(1, products.get(2).skus().size());
        assertNull(products.get(0).skus().get(2).availableBoxes());
        assertEquals(0, products.get(0).skus().get(1).availableBoxes());
        assertFalse(products.get(0).skus().stream().anyMatch(s ->
                "14.2".equals(s.values().get("diameter")) && "灰色".equals(s.values().get("color"))));
    }
}
