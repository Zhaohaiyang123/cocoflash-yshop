package co.yixiang.yshop.module.product.controller.cocoflash;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.ObjectSchema;
import java.util.LinkedHashMap;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Preserve nullability on a referenced object in generated OpenAPI 3.0. */
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogOpenApiConfiguration {
    @Bean
    public GlobalOpenApiCustomizer catalogRegistrationNullability() {
        return CatalogOpenApiConfiguration::markCustomerRegistrationNullable;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void markCustomerRegistrationNullable(OpenAPI api) {
        if (api.getComponents() == null || api.getComponents().getSchemas() == null) return;
        Schema product = api.getComponents().getSchemas().get("CustomerProduct");
        if (product == null || product.getProperties() == null) return;
        Schema registration = (Schema)product.getProperties().get("registration");
        if (registration == null) return;
        if (registration.get$ref() != null) {
            String prefix = "#/components/schemas/";
            String reference = registration.get$ref();
            if (!reference.startsWith(prefix)) return;
            Schema definition = api.getComponents().getSchemas().get(reference.substring(prefix.length()));
            if (definition == null || definition.getProperties() == null) return;
            var nullable = new ObjectSchema();
            nullable.setProperties(new LinkedHashMap<>(definition.getProperties()));
            nullable.setRequired(definition.getRequired());
            nullable.setNullable(true);
            product.getProperties().put("registration", nullable);
        } else {
            registration.setNullable(true);
        }
    }
}
