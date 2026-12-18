package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CATALOG_TEST_URL", matches=".+")
class CatalogSyncMySqlTest {
    private final CatalogSource.Dimension power = new CatalogSource.Dimension("power","度数","度");
    private CatalogSource.Sku sku(String id, String power, Integer stock, boolean active) {
        return new CatalogSource.Sku(id,"code-"+id,"",Map.of("power",power),stock,active,List.of());
    }
    private CatalogSource.Product product(String id, List<CatalogSource.Sku> skus) {
        return new CatalogSource.Product(id,"code-"+id,"商品"+id,"日抛",true,List.of(power),skus);
    }
    private static class ControlledSource implements CatalogSource {
        List<Product> first, second;
        boolean failSecond;
        boolean full = true;
        String instance = "source-A";
        String scope = "warehouse-A/exact";
        ControlledSource(List<Product> first, List<Product> second) { this.first=first; this.second=second; }
        public String instance() { return instance; }
        public String scope() { return scope; }
        public Page read(String cursor) {
            if (cursor == null) return new Page(instance,scope,null,"2",full,first);
            if (failSecond) throw new IllegalStateException("untrusted server details");
            return new Page(instance,scope,"2",null,full,second);
        }
    }
    @Test void snapshotsSurviveFailureReplayAndNewerWrites() {
        try (var ctx = new AnnotationConfigApplicationContext(CatalogMySqlTest.Config.class)) {
            var db=ctx.getBean(JdbcTemplate.class);
            var store=ctx.getBean(CatalogSyncStore.class);
            long tenant=91;
            var first=product("P",List.of(sku("A","0",12,true),sku("B","100",0,true)));
            var second=product("Q",List.of(sku("C","200",null,true)));
            var source=new ControlledSource(List.of(first),List.of(second));
            var service=new CatalogSyncService(source,store);
            assertEquals(2,service.sync(tenant).get("products"));
            var all=db.queryForList("SELECT p.product_id,p.version,p.source_code,s.sku_id,s.published FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id WHERE p.tenant_id=? ORDER BY s.sku_id",tenant);
            assertEquals(3,all.size());
            assertTrue(all.stream().noneMatch(r -> Boolean.TRUE.equals(r.get("published"))));
            long id=((Number)all.get(0).get("product_id")).longValue();
            long sku=((Number)all.get(0).get("sku_id")).longValue();
            db.update("UPDATE cocoflash_catalog_product SET display_name='saved',category='owned',version=version+1 WHERE product_id=?",id);
            db.update("UPDATE cocoflash_catalog_sku SET retail_fen=999,published=1 WHERE sku_id=?",sku);
            long version=db.queryForObject("SELECT version FROM cocoflash_catalog_product WHERE product_id=?",Long.class,id);
            service.sync(tenant);
            assertEquals(version,db.queryForObject("SELECT version FROM cocoflash_catalog_product WHERE product_id=?",Long.class,id));
            assertEquals("saved",db.queryForObject("SELECT display_name FROM cocoflash_catalog_product WHERE product_id=?",String.class,id));
            assertEquals(999,db.queryForObject("SELECT retail_fen FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            assertEquals(1,db.queryForObject("SELECT published FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            source.first=List.of(product("P",List.of(sku("A","0",3,true))));
            source.failSecond=true;
            assertEquals("第 2 页读取失败",assertThrows(IllegalArgumentException.class,() -> service.sync(tenant)).getMessage());
            assertEquals(12,db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            var status=service.status(tenant);
            assertEquals("FAILED",((Map<?,?>)status.get("lastAttempt")).get("state"));
            assertEquals("SUCCESS",((Map<?,?>)status.get("lastSuccess")).get("state"));
            assertEquals(List.of("code-P"),((Map<?,?>)status.get("lastAttempt")).get("affected"));
            assertFalse(status.toString().contains("untrusted server"));
            source.failSecond=false;
            source.full=false;
            service.sync(tenant);
            assertEquals(3,db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_sku WHERE product_id IN (SELECT product_id FROM cocoflash_catalog_product WHERE tenant_id=?) AND active=1",Integer.class,tenant));
            source.full=true; source.second=List.of();
            service.sync(tenant);
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_sku WHERE product_id IN (SELECT product_id FROM cocoflash_catalog_product WHERE tenant_id=?) AND active=1",Integer.class,tenant));
            source.first=List.of(product("P",List.of(sku("A","0",4,false))));
            service.sync(tenant);
            assertEquals(0,db.queryForObject("SELECT active FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            long older=store.start(tenant,source.instance(),source.scope());
            long newer=store.start(tenant,source.instance(),source.scope());
            var newSnapshot=CatalogSnapshotReader.read(source);
            assertTrue(store.apply(tenant,source.instance(),source.scope(),newer,newSnapshot,0));
            source.first=List.of(product("P",List.of(sku("A","0",99,true))));
            assertFalse(store.apply(tenant,source.instance(),source.scope(),older,CatalogSnapshotReader.read(source),0));
            assertEquals(4,db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            assertEquals("SUCCESS",((Map<?,?>)service.status(tenant).get("lastSuccess")).get("state"));
            var overlap=new ControlledSource(List.of(first),List.of(second));
            overlap.scope="warehouse-A/all";
            var overlapError=assertThrows(IllegalArgumentException.class,() -> new CatalogSyncService(overlap,store).sync(tenant));
            assertTrue(overlapError.getMessage().contains("暂不支持切换或重叠"));
            var imports=ctx.getBean(CatalogImportRepository.class);
            var directError=assertThrows(IllegalArgumentException.class,() ->
                    imports.importComplete(tenant,source.instance(),overlap.scope,List.of(first)));
            assertTrue(directError.getMessage().contains("同步范围未登记"));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            assertEquals(999,db.queryForObject("SELECT retail_fen FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            assertEquals(4,db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?",Integer.class,sku));
            assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product WHERE tenant_id=? AND source_scope=?",Integer.class,tenant,"warehouse-A/all".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            var other=new ControlledSource(List.of(first),List.of(second));
            other.instance="source-B";
            new CatalogSyncService(other,store).sync(tenant);
            assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product WHERE tenant_id=? AND source_code=?",Integer.class,tenant,"P".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
    }
    @Test void simultaneousConflictingScopesRegisterOnlyOne() throws Exception {
        try (var ctx = new AnnotationConfigApplicationContext(CatalogMySqlTest.Config.class)) {
            var db = ctx.getBean(JdbcTemplate.class);
            var store = ctx.getBean(CatalogSyncStore.class);
            var start = new java.util.concurrent.CountDownLatch(1);
            var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                var item=product("ONE",List.of(sku("A","0",3,true)));
                var exact=new ControlledSource(List.of(item),List.of());
                exact.instance="source-C"; exact.scope="warehouse-A/exact";
                var wider=new ControlledSource(List.of(item),List.of());
                wider.instance="source-C"; wider.scope="warehouse-A/all";
                var first = executor.submit(() -> { start.await(); return new CatalogSyncService(exact,store).sync(92); });
                var second = executor.submit(() -> { start.await(); return new CatalogSyncService(wider,store).sync(92); });
                start.countDown();
                int successes=0, rejected=0;
                for (var future : List.of(first,second)) {
                    try { assertEquals(1,future.get().get("products")); successes++; }
                    catch (java.util.concurrent.ExecutionException e) {
                        assertTrue(e.getCause() instanceof IllegalArgumentException);
                        assertTrue(e.getCause().getMessage().contains("暂不支持切换或重叠"));
                        rejected++;
                    }
                }
                assertEquals(1,successes);
                assertEquals(1,rejected);
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_sync_scope WHERE tenant_id=92",Integer.class));
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_sync_run WHERE tenant_id=92",Integer.class));
                assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product WHERE tenant_id=92",Integer.class));
            } finally { executor.shutdownNow(); }
        }
    }

}
