package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "CATALOG_TEST_URL", matches = ".+")
class JackyunSampleCatalogMySqlTest {
    private static JackyunTestReader.Sample sample(Long stock, JackyunTestReader.Active sku) {
        return new JackyunTestReader.Sample(110, 220, 330, "FIXTURE-SKU", "sample", "盒",
                JackyunTestReader.Active.UNKNOWN, sku, stock, null);
    }

    @Test
    void normalServicePersistsOneQuarantinedSkuAndPreservesEditsAcrossRetry() {
        try (var context = new AnnotationConfigApplicationContext(CatalogMySqlTest.Config.class)) {
            var db = context.getBean(JdbcTemplate.class);
            var store = context.getBean(CatalogSyncStore.class);
            var sample = new AtomicReference<>(sample(12L, JackyunTestReader.Active.ACTIVE));
            var source = new JackyunSampleCatalogSource(sample::get);
            var sync = new CatalogSyncService(source, store);
            long tenant = 1942;

            assertEquals(1, sync.sync(tenant).get("products"));
            var rows = db.queryForList("SELECT p.product_id, p.version, p.display_name, p.category, "
                    + "s.sku_id, s.available_boxes, s.published, s.issues, i.erp_instance, i.erp_sku_id "
                    + "FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id "
                    + "JOIN cocoflash_erp_sku_identity i ON i.sku_id=s.sku_id WHERE p.tenant_id=?", tenant);
            assertEquals(1, rows.size());
            Map<String, Object> row = rows.get(0);
            long product = ((Number) row.get("product_id")).longValue();
            long sku = ((Number) row.get("sku_id")).longValue();
            assertEquals("jackyun-test-company-0002", new String((byte[]) row.get("erp_instance")));
            assertEquals("330", new String((byte[]) row.get("erp_sku_id")));
            assertEquals(12, ((Number) row.get("available_boxes")).intValue());
            assertFalse(Boolean.TRUE.equals(row.get("published")));
            assertTrue(row.get("issues").toString().contains("UNVERIFIED_SELLING_DIMENSIONS"));

            db.update("UPDATE cocoflash_catalog_product SET display_name='local name', category='local category', version=version+1 WHERE product_id=?", product);
            db.update("UPDATE cocoflash_catalog_sku SET retail_fen=9900 WHERE sku_id=?", sku);
            long version = db.queryForObject("SELECT version FROM cocoflash_catalog_product WHERE product_id=?", Long.class, product);
            sync.sync(tenant);
            assertEquals(version, db.queryForObject("SELECT version FROM cocoflash_catalog_product WHERE product_id=?", Long.class, product));
            assertEquals(9900, db.queryForObject("SELECT retail_fen FROM cocoflash_catalog_sku WHERE sku_id=?", Integer.class, sku));
            assertEquals("local name", db.queryForObject("SELECT display_name FROM cocoflash_catalog_product WHERE product_id=?", String.class, product));

            sample.set(sample(0L, JackyunTestReader.Active.ACTIVE));
            sync.sync(tenant);
            assertEquals(0, db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?", Integer.class, sku));
            sample.set(sample(null, JackyunTestReader.Active.ACTIVE));
            sync.sync(tenant);
            assertNull(db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?", Integer.class, sku));
            var lastSuccess = (Map<?, ?>) sync.status(tenant).get("lastSuccess");
            long successId = ((Number) lastSuccess.get("id")).longValue();
            sample.set(sample(9L, JackyunTestReader.Active.UNKNOWN));
            assertThrows(CatalogSnapshotReader.ReadFailure.class, () -> sync.sync(tenant));
            var status = sync.status(tenant);
            assertEquals("FAILED", ((Map<?, ?>) status.get("lastAttempt")).get("state"));
            assertEquals(successId, ((Number) ((Map<?, ?>) status.get("lastSuccess")).get("id")).longValue());
            assertNull(db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?", Integer.class, sku));
            sample.set(sample(8L, JackyunTestReader.Active.ACTIVE));
            sync.sync(tenant);
            assertEquals(8, db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=?", Integer.class, sku));
            assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product WHERE tenant_id=?", Integer.class, tenant));
            assertEquals("local category", db.queryForObject("SELECT category FROM cocoflash_catalog_product WHERE product_id=?", String.class, product));
        }
    }

    @Test
    void staffControllerRouteReadsFromTheConfiguredAdapter() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(CatalogMySqlTest.Config.class)) {
            var mapper = context.getBean(co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper.class);
            var json = context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);
            var store = context.getBean(CatalogSyncStore.class);
            var sample = new JackyunTestReader.Sample(110, 221, 331, "SECOND-FIXTURE-SKU", "sample", "盒",
                    JackyunTestReader.Active.UNKNOWN, JackyunTestReader.Active.ACTIVE, 2L, null);
            var sync = new CatalogSyncService(new JackyunSampleCatalogSource(() -> sample), store);
            var service = new CatalogService(mapper, json, new SyntheticCatalogAssetPolicy(), sync);
            var categories = new CatalogCategoryService(context.getBean(org.springframework.jdbc.core.JdbcTemplate.class), json, 0);
            var controller = new co.yixiang.yshop.module.product.controller.admin.cocoflash.CatalogAdminController(
                    service, mapper, null, null, categories, json, 1);
            var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
            var principal = new co.yixiang.yshop.framework.security.core.LoginUser();
            principal.setId(1L);
            principal.setTenantId(1L);
            var authentication = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal, null);
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(authentication);
            try {
                var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/product/cocoflash/sync"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                        .andReturn();
                var response = json.readTree(result.getResponse().getContentAsByteArray());
                assertEquals(0, response.get("code").asInt());
                assertEquals(1, response.path("data").path("products").asInt());
                var list = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .get("/product/cocoflash/page").param("q", "SECOND-FIXTURE-SKU"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                        .andReturn();
                var data = json.readTree(list.getResponse().getContentAsByteArray()).path("data");
                assertEquals(1, data.path("total").asInt());
                assertEquals("DRAFT", data.path("list").get(0).path("status").asText());
                assertEquals(2, data.path("list").get(0).path("skus").get(0).path("availableBoxes").asInt());
            } finally {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
        }
    }

}
