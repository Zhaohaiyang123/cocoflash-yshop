package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CATALOG_TEST_URL", matches=".+")
class CatalogUnverifiedDimensionsMySqlTest {
    private static final long TENANT = 702;
    private static final class QuarantinedSource implements CatalogSource {
        public String instance() { return "unverified-source"; }
        public String scope() { return "exact"; }
        public Page read(String cursor) {
            var issue = new CatalogPublicationRules.Issue("UNVERIFIED_SELLING_DIMENSIONS","销售规格待核实");
            var sku = new Sku("source-sku-id","sample-sku","",Map.of(),4,true,List.of(issue));
            var product = new Product("source-product-id","sample-product","待核查商品","",true,List.of(),List.of(sku));
            return new Page(instance(),scope(),cursor,null,false,List.of(product));
        }
    }

    @SuppressWarnings("unchecked")
    @Test void explicitlyUnverifiedDimensionsRemainUnlistedAndCannotBePublished() {
        try (var context = new AnnotationConfigApplicationContext(CatalogMySqlTest.Config.class)) {
            var sync = new CatalogSyncService(new QuarantinedSource(),context.getBean(CatalogSyncStore.class));
            var service = context.getBean(CatalogService.class);
            assertEquals(1,sync.sync(TENANT).get("products"));
            var page = service.page(TENANT,1,10,null,null,null,null);
            var item = ((List<Map<String,Object>>)page.get("list")).get(0);
            assertEquals("DRAFT",item.get("status"));
            assertEquals(List.of(),item.get("dimensions"));
            var sku = ((List<Map<String,Object>>)item.get("skus")).get(0);
            assertEquals(Map.of(),sku.get("values"));
            assertTrue(((List<Map<String,Object>>)sku.get("issues")).stream()
                    .anyMatch(issue -> "UNVERIFIED_SELLING_DIMENSIONS".equals(issue.get("code"))));
            assertEquals(false,sku.get("published"));
            assertTrue(service.customer(TENANT,null,null).isEmpty());

            long productId = ((Number)item.get("id")).longValue();
            long skuId = ((Number)sku.get("id")).longValue();
            var saved = service.presentation(TENANT,new CatalogService.Presentation(productId,
                    ((Number)item.get("version")).longValue(),"待核查商品","","","",0,
                    new CatalogService.Registration(true,"TEST","/app-api/product/cocoflash/demo-document",
                            java.time.LocalDate.of(2090,1,1)),List.of(new CatalogService.Price(skuId,100,null,null))));
            var blocked = assertThrows(IllegalArgumentException.class,() -> service.publication(TENANT,
                    new CatalogService.Publication(productId,((Number)saved.get("version")).longValue(),List.of(skuId),true)));
            assertTrue(blocked.getMessage().contains("UNVERIFIED_SELLING_DIMENSIONS"));
            assertEquals("DRAFT",service.detail(TENANT,productId).get("status"));
            assertTrue(service.customer(TENANT,null,null).isEmpty());
            long version = ((Number)service.detail(TENANT,productId).get("version")).longValue();
            sync.sync(TENANT);
            assertEquals(version,((Number)service.detail(TENANT,productId).get("version")).longValue());
        }
    }
}
