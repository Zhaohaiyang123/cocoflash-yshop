package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CATALOG_TEST_URL", matches=".+")
class CatalogCustomerChoiceMySqlTest {
    private static final long TENANT = 701;
    private final CatalogSource.Dimension power = new CatalogSource.Dimension("power","度数","度");
    private CatalogSource.Sku sku(String id, Map<String,String> values, Integer stock, boolean active) {
        return new CatalogSource.Sku(id,id,"",values,stock,active,List.of());
    }
    private CatalogSource.Product product(String id, List<CatalogSource.Sku> skus) {
        return new CatalogSource.Product(id,id,"Choice "+id,"测试",false,List.of(power),skus);
    }
    private static class Source implements CatalogSource {
        List<Product> products = List.of();
        boolean authoritative = true;
        public String instance() { return "customer-choice-tests"; }
        public String scope() { return "warehouse"; }
        public Page read(String cursor) { return new Page(instance(),scope(),cursor,null,authoritative,products); }
    }

    @SuppressWarnings("unchecked")
    @Test void revokedOrMalformedChoicesDoNotHideValidSiblings() {
        try (var context = new AnnotationConfigApplicationContext(CatalogMySqlTest.Config.class)) {
            var db = context.getBean(JdbcTemplate.class);
            var source = new Source();
            var sync = new CatalogSyncService(source, context.getBean(CatalogSyncStore.class));
            var service = context.getBean(CatalogService.class);
            var original = product("P", List.of(
                    sku("A",Map.of("power","0"),8,true),
                    sku("B",Map.of("power","100"),8,true),
                    sku("C",Map.of("power","200"),0,true),
                    sku("D",Map.of("power","300"),null,true),
                    sku("F",Map.of("power","400"),8,true)));
            var other = product("Q",List.of(sku("Q1",Map.of("power","0"),5,true)));
            source.products = List.of(original,other);
            sync.sync(TENANT);

            var page = service.page(TENANT,1,100,null,null,null,null);
            var products = (List<Map<String,Object>>)page.get("list");
            var p = products.stream().filter(item -> "P".equals(item.get("sourceCode"))).findFirst().orElseThrow();
            var q = products.stream().filter(item -> "Q".equals(item.get("sourceCode"))).findFirst().orElseThrow();
            publish(service,p);
            publish(service,q);
            long productId = ((Number)p.get("id")).longValue();
            var staffBefore = service.detail(TENANT,productId);
            var before = (List<Map<String,Object>>)staffBefore.get("skus");
            var ids = new HashMap<String,Long>();
            for (var item : before) ids.put((String)item.get("erpSkuCode"), ((Number)item.get("id")).longValue());

            source.products = List.of(product("P", List.of(
                    sku("A",Map.of("power","0"),8,false),
                    sku("B",Map.of("power","0"),8,true),
                    sku("C",Map.of("power","200"),0,true),
                    sku("D",Map.of("power","300"),null,true),
                    sku("F",Map.of("power","0","hidden","extra"),8,true))),
                    product("Q", List.of(sku("Q1",Map.of("power","0"),5,false))));
            sync.sync(TENANT);

            var customer = service.customer(TENANT,null,null);
            assertEquals(1,customer.size(),"fully revoked product is absent");
            var customerSkus = (List<Map<String,Object>>)customer.get(0).get("skus");
            assertEquals(3,customerSkus.size(),"inactive and extra-field SKUs are absent");
            assertEquals(Set.of(ids.get("B"),ids.get("C"),ids.get("D")),
                    new HashSet<>(customerSkus.stream().map(item -> ((Number)item.get("id")).longValue()).toList()));
            var byId = new HashMap<Long,Map<String,Object>>();
            for (var item : customerSkus) byId.put(((Number)item.get("id")).longValue(),item);
            assertEquals(true,byId.get(ids.get("B")).get("buyable"));
            assertEquals(0L,((Number)byId.get(ids.get("C")).get("availableBoxes")).longValue());
            assertEquals("暂无库存",byId.get(ids.get("C")).get("reason"));
            assertNull(byId.get(ids.get("D")).get("availableBoxes"));
            assertEquals("库存未知",byId.get(ids.get("D")).get("reason"));

            var staffAfter = service.detail(TENANT,productId);
            var after = (List<Map<String,Object>>)staffAfter.get("skus");
            assertEquals(5,after.size(),"staff retains all original SKU rows");
            assertEquals("ON_SALE",staffAfter.get("status"),"manual publication status remains unchanged");
            for (var item : after) {
                assertEquals(ids.get(item.get("erpSkuCode")),((Number)item.get("id")).longValue());
                assertEquals(true,item.get("published"));
                assertEquals(100,((Map<?,?>)item.get("prices")).get("retailFen"));
            }
            assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM yshop_store_product_attr_value WHERE id IN (?,?,?,?,?)",
                    Integer.class, ids.get("A"),ids.get("B"),ids.get("C"),ids.get("D"),ids.get("F")));
            assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM cocoflash_erp_sku_identity WHERE sku_id IN (?,?,?,?,?)",
                    Integer.class, ids.get("A"),ids.get("B"),ids.get("C"),ids.get("D"),ids.get("F")));
            var originalMapper = context.getBean(co.yixiang.yshop.module.product.dal.mysql.storeproductattrvalue.StoreProductAttrValueMapper.class);
            assertEquals(productId,originalMapper.selectById(ids.get("A")).getProductId(),
                    "a retained historical SKU ID still resolves through the original mapper");
            long version = ((Number)staffAfter.get("version")).longValue();
            service.customer(TENANT,null,null);
            assertEquals(version,((Number)service.detail(TENANT,productId).get("version")).longValue(),"customer reads do not change version");
            sync.sync(TENANT);
            assertEquals(version,((Number)service.detail(TENANT,productId).get("version")).longValue(),"unchanged source replay does not change version");

            source.products = List.of(product("P", List.of(
                    sku("A",Map.of("power","0"),8,true),
                    sku("B",Map.of("power","0"),8,true),
                    sku("C",Map.of("power","200"),0,true),
                    sku("D",Map.of("power","300"),null,true),
                    sku("F",Map.of("power","0","hidden","extra"),8,true))),other);
            sync.sync(TENANT);
            var ambiguous = (List<Map<String,Object>>)service.customer(TENANT,"Choice P",null).get(0).get("skus");
            assertEquals(Set.of(ids.get("C"),ids.get("D")),
                    new HashSet<>(ambiguous.stream().map(item -> ((Number)item.get("id")).longValue()).toList()),
                    "two active real SKUs with identical choices cannot be selected");

            source.authoritative = false;
            source.products = List.of(product("P",List.of(sku("A",Map.of("power","0"),8,false))));
            sync.sync(TENANT);
            var recovered = (List<Map<String,Object>>)service.customer(TENANT,"Choice P",null).get(0).get("skus");
            assertTrue(recovered.stream().anyMatch(item -> ids.get("B").equals(((Number)item.get("id")).longValue())
                    && Boolean.TRUE.equals(item.get("buyable"))),
                    "remaining active sibling recovers even when a delta omitted its old duplicate warning");
        }
    }

    @SuppressWarnings("unchecked")
    private static void publish(CatalogService service, Map<String,Object> item) {
        long id = ((Number)item.get("id")).longValue();
        long version = ((Number)item.get("version")).longValue();
        var skus = (List<Map<String,Object>>)item.get("skus");
        var prices = skus.stream().map(s -> new CatalogService.Price(((Number)s.get("id")).longValue(),100,null,null)).toList();
        var updated = service.presentation(TENANT,new CatalogService.Presentation(id,version,
                (String)item.get("displayName"),"","","测试",0,new CatalogService.Registration(false,"","",null),prices));
        service.publication(TENANT,new CatalogService.Publication(id,((Number)updated.get("version")).longValue(),
                prices.stream().map(CatalogService.Price::skuId).toList(),true));
    }
}
