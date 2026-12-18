package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogSafetyConfigurationTest {
    @Test void mockAuthenticationCannotBeEnabled() {
        assertThrows(IllegalStateException.class, () -> new CatalogSafetyConfiguration(true));
        assertDoesNotThrow(() -> new CatalogSafetyConfiguration(false));
    }
}
