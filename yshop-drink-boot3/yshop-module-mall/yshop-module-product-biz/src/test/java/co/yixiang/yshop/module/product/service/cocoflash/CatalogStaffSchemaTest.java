package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema;
import io.swagger.v3.core.converter.ModelConverters;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogStaffSchemaTest {
    @Test void documentsNullableStaffFields() {
        var models = ModelConverters.getInstance().readAll(CatalogApiSchema.StaffProduct.class);
        for (String field : new String[]{"retailFen", "storeFen", "wholesaleFen"}) {
            assertEquals(Boolean.TRUE, ((io.swagger.v3.oas.models.media.Schema<?>) models.get("Prices").getProperties().get(field)).getNullable(), "Prices." + field);
        }
        assertEquals(Boolean.TRUE, ((io.swagger.v3.oas.models.media.Schema<?>) models.get("StaffSku").getProperties().get("availableBoxes")).getNullable(), "StaffSku.availableBoxes");
        assertEquals(Boolean.TRUE, ((io.swagger.v3.oas.models.media.Schema<?>) models.get("Registration").getProperties().get("validUntil")).getNullable(), "Registration.validUntil");
        var customerModels = ModelConverters.getInstance().readAll(CatalogApiSchema.CustomerProduct.class);
        var openApi = new io.swagger.v3.oas.models.OpenAPI().components(new io.swagger.v3.oas.models.Components().schemas(customerModels));
        co.yixiang.yshop.module.product.controller.cocoflash.CatalogOpenApiConfiguration.markCustomerRegistrationNullable(openApi);
        var customerRegistration = (io.swagger.v3.oas.models.media.Schema<?>) customerModels.get("CustomerProduct").getProperties().get("registration");
        assertEquals(Boolean.TRUE, customerRegistration.getNullable());
        assertEquals("object", customerRegistration.getType());
        assertNull(customerRegistration.get$ref());
        assertNull(customerRegistration.getAllOf());
        assertEquals(customerModels.get("Registration").getProperties().keySet(), customerRegistration.getProperties().keySet());
        assertEquals("boolean", ((io.swagger.v3.oas.models.media.Schema<?>) customerRegistration.getProperties().get("required")).getType());
        assertEquals("string", ((io.swagger.v3.oas.models.media.Schema<?>) customerRegistration.getProperties().get("number")).getType());
        assertEquals("string", ((io.swagger.v3.oas.models.media.Schema<?>) customerRegistration.getProperties().get("documentUrl")).getType());
        assertEquals("string", ((io.swagger.v3.oas.models.media.Schema<?>) customerRegistration.getProperties().get("validUntil")).getType());
        assertEquals(Boolean.TRUE, ((io.swagger.v3.oas.models.media.Schema<?>) customerRegistration.getProperties().get("validUntil")).getNullable());
        var staffRegistration = (io.swagger.v3.oas.models.media.Schema<?>) models.get("StaffProduct").getProperties().get("registration");
        assertNotEquals(Boolean.TRUE, staffRegistration.getNullable());
    }
}
