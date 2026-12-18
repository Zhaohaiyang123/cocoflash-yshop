package co.yixiang.yshop.module.product.service.cocoflash;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogSafetyConfiguration {
    public CatalogSafetyConfiguration(@Value("${yshop.security.mock-enable:false}") boolean mockEnabled) {
        if (mockEnabled) throw new IllegalStateException("CocoFlash catalog requires mock authentication to be disabled");
    }
}
