package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import co.yixiang.yshop.module.product.dal.mysql.storeproductattrvalue.StoreProductAttrValueMapper;
import org.mybatis.spring.annotation.MapperScan;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import javax.sql.DataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CATALOG_TEST_URL", matches=".+")
class CatalogMySqlTest {
    @Configuration @EnableTransactionManagement @MapperScan(basePackageClasses={CatalogMapper.class, StoreProductAttrValueMapper.class})
    static class Config {
        @Bean DataSource dataSource() { return new DriverManagerDataSource(System.getenv("CATALOG_TEST_URL"), System.getenv("CATALOG_TEST_USER"), System.getenv("CATALOG_TEST_PASSWORD")); }
        @Bean JdbcTemplate jdbc(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean(); factory.setDataSource(ds); factory.setPlugins(new LegacyCatalogWriteInterceptor()); return factory.getObject();
        }
        @Bean ObjectMapper mapper() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean PlatformTransactionManager transactionManager(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean CatalogImportRepository imports(CatalogMapper db, ObjectMapper mapper) { return new CatalogImportRepository(db, mapper); }
        @Bean CatalogSource source() { return new LocalCatalogSource("synthetic", "", new org.springframework.mock.env.MockEnvironment()); }
        @Bean CatalogSyncStore syncStore(JdbcTemplate db, CatalogImportRepository imports, ObjectMapper mapper) { return new CatalogSyncStore(db, imports, mapper); }
        @Bean CatalogSyncService syncService(CatalogSource source, CatalogSyncStore store) { return new CatalogSyncService(source, store); }
        @Bean CatalogService catalog(CatalogMapper db, ObjectMapper mapper, CatalogImportRepository imports, CatalogSyncService sync) { return new CatalogService(db, mapper, new SyntheticCatalogAssetPolicy(), sync); }
    }

    @Test void repeatPreservesEditsAndIncompleteBatchRollsBack() {
        try (var ctx = new AnnotationConfigApplicationContext(Config.class)) {
            var db = ctx.getBean(JdbcTemplate.class);
            var service = ctx.getBean(CatalogService.class);
            var repo = ctx.getBean(CatalogImportRepository.class);
            var before = db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product", Integer.class);
            service.sync(0);
            var firstPage = service.page(0,1,2,null,null,"DRAFT",null);
            var secondPage = service.page(0,2,2,null,null,"DRAFT",null);
            assertEquals(6L, ((Number)firstPage.get("total")).longValue());
            assertEquals(2, ((List<?>)firstPage.get("list")).size());
            assertNotEquals(firstPage.get("list"), secondPage.get("list"));
            assertEquals(6L, ((Number)service.page(0,1,100,null,null,null,"RETAIL_PRICE_MISSING").get("total")).longValue());
            var page = service.page(0,1,100,"TEST-C",null,null,null);
            @SuppressWarnings("unchecked") var product = ((List<Map<String,Object>>)page.get("list")).get(0);
            var typed = ctx.getBean(ObjectMapper.class).convertValue(product, co.yixiang.yshop.module.product.controller.cocoflash.CatalogApiSchema.StaffProduct.class);
            assertEquals("TEST-C", typed.sourceCode());
            long id = ((Number)product.get("id")).longValue();
            long version = ((Number)product.get("version")).longValue();
            service.sync(0);
            assertEquals(version, ((Number)service.detail(0,id).get("version")).longValue());
            @SuppressWarnings("unchecked") var skus = (List<Map<String,Object>>)product.get("skus");
            long sku = ((Number)skus.get(0).get("id")).longValue();
            db.update("UPDATE yshop_store_product_attr_value SET stock=3 WHERE id=?", sku);
            var legacy = ctx.getBean(StoreProductAttrValueMapper.class);
            assertThrows(Exception.class, () -> legacy.decStockIncSales(1,id,"TEST-C01"));
            assertEquals(3, db.queryForObject("SELECT stock FROM yshop_store_product_attr_value WHERE id=?", Integer.class, sku));
            var reg = new CatalogService.Registration(false,"","",null);
            service.presentation(0,new CatalogService.Presentation(id,version,"Edited", "", "", "配件",0,reg,List.of(new CatalogService.Price(sku,100,null,null))));
            var published = service.publication(0, new CatalogService.Publication(id,version + 1,List.of(sku),true));
            assertEquals("ON_SALE", published.get("status"));
            assertEquals(1L, ((Number)service.page(0,1,10,null,null,"ON_SALE",null).get("total")).longValue());
            var customer = service.customer(0,null,null);
            assertEquals(1, customer.size());
            assertFalse(customer.toString().contains("wholesaleFen"));
            assertFalse(customer.toString().contains("erpSkuCode"));
            var storeOnly = service.presentation(0, new CatalogService.Presentation(id, ((Number)published.get("version")).longValue(), "Edited", "", "", "配件", 0, reg, List.of(new CatalogService.Price(sku, null, 100, null))));
            var storePublished = service.publication(0, new CatalogService.Publication(id, ((Number)storeOnly.get("version")).longValue(), List.of(sku), true));
            assertEquals("ON_SALE", storePublished.get("status"));
            @SuppressWarnings("unchecked") var customerSkus = (List<Map<String,Object>>) service.customer(0, "Edited", null).get(0).get("skus");
            assertEquals(false, customerSkus.get(0).get("buyable"));
            assertEquals("未设置零售价", customerSkus.get(0).get("reason"));
            service.sync(0);
            var reread = service.detail(0,id);
            assertEquals("Edited", reread.get("displayName"));
            assertEquals("ON_SALE", reread.get("status"));
            assertThrows(IllegalArgumentException.class, () -> service.presentation(0,new CatalogService.Presentation(id,version,"Stale", "", "", "配件",0,reg,List.of(new CatalogService.Price(sku,100,null,null)))));
            var first = SyntheticCatalogSource.readCompleteSnapshot().get(0);
            var broken = new SyntheticCatalogSource.Product("BROKEN", "Broken", "", false, List.of(), List.of());
            var a = service.page(0,1,100,"TEST-A",null,null,null);
            @SuppressWarnings("unchecked") var aProduct = ((List<Map<String,Object>>)a.get("list")).get(0);
            long aId = ((Number)aProduct.get("id")).longValue();
            @SuppressWarnings("unchecked") var aSkus = (List<Map<String,Object>>) aProduct.get("skus");
            var aPrices = aSkus.stream().map(item -> new CatalogService.Price(((Number)item.get("id")).longValue(), 100, null, null)).toList();
            var aEdit = service.presentation(0, new CatalogService.Presentation(aId, ((Number)aProduct.get("version")).longValue(), "A test", "", "", "日抛", 0,
                    new CatalogService.Registration(true, "TEST", "/app-api/product/cocoflash/demo-document", java.time.LocalDate.of(2035,1,1)), aPrices));
            var aIds = aPrices.stream().map(CatalogService.Price::skuId).toList();
            service.publication(0, new CatalogService.Publication(aId, ((Number)aEdit.get("version")).longValue(), aIds, true));
            @SuppressWarnings("unchecked") var available = (List<Map<String,Object>>)service.customer(0,"A test",null).get(0).get("skus");
            assertEquals("暂无库存", available.get(1).get("reason"));
            assertEquals("库存未知", available.get(2).get("reason"));
            assertEquals(false, available.get(1).get("buyable"));
            assertEquals(false, available.get(2).get("buyable"));
            var publicA = service.customer(0,"A test",null).get(0);
            var publicRegistration = (CatalogService.Registration) publicA.get("registration");
            assertEquals("TEST", publicRegistration.number());
            assertEquals("/app-api/product/cocoflash/demo-document", publicRegistration.documentUrl());
            assertNull(service.customer(0,"Edited",null).get(0).get("registration"));
            db.update("UPDATE cocoflash_catalog_product SET registration_document_url=? WHERE product_id=?", "/private/customer-doc-TEST", aId);
            var withheld = service.customer(0,"A test",null).get(0);
            assertNull(withheld.get("registration"));
            assertFalse(withheld.toString().contains("customer-doc-TEST"));
            db.update("UPDATE cocoflash_catalog_product SET registration_document_url=? WHERE product_id=?", "/app-api/product/cocoflash/demo-document", aId);
            var versionBefore = ((Number)service.detail(0,aId).get("version")).longValue();
            var changedSkus = new ArrayList<>(first.skus());
            var old = changedSkus.get(0);
            changedSkus.set(0, new SyntheticCatalogSource.Sku(old.code(),old.barcode(),old.values(),13,old.active(),old.issues()));
            var changedSource = new SyntheticCatalogSource.Product(first.code(),first.name(),first.category(),first.registrationRequired(),first.dimensions(),changedSkus);
            repo.importComplete(0,List.of(changedSource));
            assertEquals(versionBefore + 1, ((Number)service.detail(0,aId).get("version")).longValue());
            final long staleVersion = versionBefore;
            assertThrows(IllegalArgumentException.class, () -> service.publication(0,new CatalogService.Publication(aId,staleVersion,aIds,false)));
            versionBefore++;
            final long rollbackVersion = versionBefore;
            assertThrows(IllegalArgumentException.class, () -> repo.importComplete(0,List.of(first,broken)));
            assertEquals(rollbackVersion, ((Number)service.detail(0,aId).get("version")).longValue());
            assertEquals(before + 6, db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product", Integer.class));
            var dimension = new SyntheticCatalogSource.Dimension("pack","包装","");
            var upper = new SyntheticCatalogSource.Sku("Sku-商品","",Map.of("pack","一盒"),1,true,List.of());
            var lower = new SyntheticCatalogSource.Sku("sku-商品","",Map.of("pack","一盒"),1,true,List.of());
            repo.importComplete(0,List.of(
                    new SyntheticCatalogSource.Product("Case-产品","Test","配件",false,List.of(dimension),List.of(upper)),
                    new SyntheticCatalogSource.Product("case-产品","Test","配件",false,List.of(dimension),List.of(lower))));
            var hex = java.util.HexFormat.of();
            for (String code : List.of("Sku-商品","sku-商品")) {
                assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM cocoflash_erp_sku_identity WHERE erp_sku_id=UNHEX(?)", Integer.class,
                        hex.formatHex(code.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            }
        }
    }
}
