package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "CATALOG_TEST_URL", matches = ".+")
class CatalogCategoryMySqlTest {
    @Configuration
    static class Config extends CatalogMySqlTest.Config {
        @Bean CatalogCategoryService categories(JdbcTemplate db, ObjectMapper json) {
            return new CatalogCategoryService(db, json, 2);
        }
    }

    @Test void categoriesUseOwnYshopRowsAndRetainProductStateAcrossRename() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var db = context.getBean(JdbcTemplate.class);
            var catalog = context.getBean(CatalogService.class);
            var categories = context.getBean(CatalogCategoryService.class);
            long tenant = 100000 + Math.abs(System.nanoTime() % 10000000);
            var original = new LocalCatalogSource("synthetic", "", context.getEnvironment());
            String instance = "category-test-" + tenant;
            CatalogSource source = new CatalogSource() {
                public String instance() { return instance; }
                public String scope() { return "category-test"; }
                public Page read(String cursor) {
                    Page page = original.read(cursor);
                    return new Page(instance, scope(), page.cursor(), page.nextCursor(), page.authoritative(), page.products());
                }
            };
            new CatalogSyncService(source, context.getBean(CatalogSyncStore.class)).sync(tenant);
            var barrier = new java.util.concurrent.CyclicBarrier(4);
            var threads = java.util.concurrent.Executors.newFixedThreadPool(4);
            try {
                var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
                for (int i=0; i<4; i++) futures.add(threads.submit(() -> {
                    barrier.await();
                    categories.bootstrap(tenant);
                    return null;
                }));
                for (var future : futures) future.get();
            } finally {
                threads.shutdownNow();
            }
            categories.bootstrap(tenant);
            var initial = categories.list(tenant);
            assertEquals(3, initial.size());
            assertTrue(initial.stream().noneMatch(item -> List.of("饮料", "主食", "甜点").contains(item.name())));
            var day = initial.stream().filter(item -> item.name().equals("日抛")).findFirst().orElseThrow();
            assertTrue(day.filters().containsAll(List.of("diameter", "color", "power", "period")));
            var existing = db.queryForList(
                    "SELECT p.product_id,p.version,s.sku_id,s.retail_fen,s.store_fen,s.wholesale_fen,s.published " +
                    "FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id " +
                    "WHERE p.tenant_id=? AND p.category=? ORDER BY s.sku_id", tenant, "日抛");
            assertFalse(existing.isEmpty());
            long id = ((Number) existing.get(0).get("sku_id")).longValue();
            db.update("UPDATE cocoflash_catalog_sku SET retail_fen=111,store_fen=99,wholesale_fen=88,published=1 WHERE sku_id=?", id);
            var changed = categories.update(tenant, new CatalogCategoryService.Edit(day.id(),day.version(),"新日抛",4,List.of("diameter","color")));
            assertEquals(day.id(), changed.id());
            assertEquals(List.of("diameter","color"), changed.filters());
            var stored = db.queryForMap("SELECT retail_fen,store_fen,wholesale_fen,published FROM cocoflash_catalog_sku WHERE sku_id=?",id);
            assertEquals(111, ((Number)stored.get("retail_fen")).intValue());
            assertEquals(99, ((Number)stored.get("store_fen")).intValue());
            assertEquals(88, ((Number)stored.get("wholesale_fen")).intValue());
            assertEquals(Boolean.TRUE, stored.get("published"));
            assertEquals("新日抛", categories.name(tenant,day.id()));
            assertTrue(db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product WHERE tenant_id=? AND category='新日抛'",Integer.class,tenant)>0);
            assertThrows(IllegalArgumentException.class, () -> categories.update(tenant,new CatalogCategoryService.Edit(day.id(),day.version(),"旧版本",0,List.of())));
            assertThrows(IllegalArgumentException.class, () -> categories.update(tenant,new CatalogCategoryService.Edit(day.id(),changed.version(),"新日抛",0,List.of("unavailable"))));
            assertThrows(IllegalArgumentException.class, () -> categories.name(tenant,1));
            var other = categories.create(tenant,"自定义分类");
            assertEquals("自定义分类",categories.name(tenant,other.id()));
            assertThrows(IllegalArgumentException.class, () -> categories.create(tenant,"自定义分类"));
            assertThrows(IllegalArgumentException.class, () -> categories.name(tenant+1,day.id()));
        }
    }
    @Test void newlySuppliedDiametersAndPackSizeKeepOriginalSkuPrices() {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var db = context.getBean(JdbcTemplate.class);
            var categories = context.getBean(CatalogCategoryService.class);
            long tenant = 20000000 + Math.abs(System.nanoTime() % 10000000);
            var original = new LocalCatalogSource("synthetic", "", context.getEnvironment());
            String instance = "expanded-test-" + tenant;
            class ExpandingSource implements CatalogSource {
                boolean expanded;
                public String instance() { return instance; }
                public String scope() { return "single-shop"; }
                public Page read(String cursor) {
                    Page page = original.read(cursor);
                    var products = new java.util.ArrayList<Product>();
                    for (var product : page.products()) {
                        if (!expanded || !product.id().equals("TEST-A")) { products.add(product); continue; }
                        var dimensions = new java.util.ArrayList<>(product.dimensions());
                        dimensions.add(new Dimension("colorDiameter", "着色直径", "mm"));
                        dimensions.add(new Dimension("packCount", "每盒片数", "片"));
                        var skus = new java.util.ArrayList<Sku>();
                        for (var sku : product.skus()) {
                            var values = new java.util.LinkedHashMap<>(sku.values());
                            values.put("colorDiameter", "13.0");
                            values.put("packCount", "10");
                            skus.add(new Sku(sku.id(), sku.code(), sku.barcode(), values, sku.availableBoxes(), sku.active(), sku.issues()));
                        }
                        var newValues = new java.util.LinkedHashMap<>(skus.get(0).values());
                        newValues.put("packCount", "30");
                        skus.add(new Sku("TEST-A99","TEST-A99","",newValues,5,true,List.of()));
                        products.add(new Product(product.id(),product.code(),product.name(),product.category(),
                                product.registrationRequired(),dimensions,skus));
                    }
                    return new Page(instance,scope(),page.cursor(),page.nextCursor(),page.authoritative(),products);
                }
            }
            var source = new ExpandingSource();
            var sync = new CatalogSyncService(source, context.getBean(CatalogSyncStore.class));
            sync.sync(tenant);
            categories.bootstrap(tenant);
            var old = db.queryForMap("SELECT p.product_id,s.sku_id FROM cocoflash_catalog_product p " +
                    "JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id WHERE p.tenant_id=? AND s.source_display_code='TEST-A01'",tenant);
            long sku = ((Number)old.get("sku_id")).longValue();
            db.update("UPDATE cocoflash_catalog_sku SET retail_fen=111,store_fen=99,wholesale_fen=88 WHERE sku_id=?",sku);
            source.expanded = true;
            sync.sync(tenant);
            sync.sync(tenant);
            var row = db.queryForMap("SELECT s.sku_id,s.retail_fen,s.store_fen,s.wholesale_fen FROM cocoflash_catalog_sku s WHERE sku_id=?",sku);
            assertEquals(sku,((Number)row.get("sku_id")).longValue());
            assertEquals(111,((Number)row.get("retail_fen")).intValue());
            assertEquals(99,((Number)row.get("store_fen")).intValue());
            assertEquals(88,((Number)row.get("wholesale_fen")).intValue());
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_sku WHERE product_id=? AND source_display_code='TEST-A99'",Integer.class,old.get("product_id")));
            var day = categories.list(tenant).stream().filter(item -> item.name().equals("日抛")).findFirst().orElseThrow();
            var keys = day.availableFilters().stream().map(CatalogCategoryService.Dimension::key).toList();
            assertTrue(keys.containsAll(List.of("diameter","colorDiameter","packCount")));
            var updated = categories.update(tenant,new CatalogCategoryService.Edit(day.id(),day.version(),day.name(),0,
                    List.of("diameter","colorDiameter","packCount")));
            assertEquals(List.of("diameter","colorDiameter","packCount"), updated.filters());
        }
    }

}
