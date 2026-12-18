package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FenDeserializerTest {
    @Test void acceptsIntegerAndNullButRejectsFractionAndString() throws Exception {
        var mapper = new ObjectMapper();
        var valid = mapper.readValue("{\"skuId\":1,\"retailFen\":123,\"storeFen\":null}", CatalogService.Price.class);
        assertEquals(123, valid.retailFen());
        assertNull(valid.storeFen());
        assertThrows(Exception.class, () -> mapper.readValue("{\"skuId\":1,\"retailFen\":1.5}", CatalogService.Price.class));
        assertThrows(Exception.class, () -> mapper.readValue("{\"skuId\":1,\"retailFen\":\"123\"}", CatalogService.Price.class));
    }
}
