package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CATALOG_UPGRADE_TEST", matches="true")
class CatalogUpgradeMySqlTest {
    @Test void syncAfterUpgradeReusesOriginalSkuAndAllPrices() {
        try (var ctx = new AnnotationConfigApplicationContext(CatalogMySqlTest.Config.class)) {
            var db=ctx.getBean(JdbcTemplate.class);
            var service=ctx.getBean(CatalogService.class);
            var before=db.queryForMap("SELECT p.product_id,p.display_name,p.category,s.sku_id,s.retail_fen,s.store_fen,s.wholesale_fen,s.published FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id WHERE p.product_id=90000001");
            assertEquals(6,service.sync(1).get("products"));
            var after=db.queryForMap("SELECT p.product_id,p.display_name,p.category,s.sku_id,s.retail_fen,s.store_fen,s.wholesale_fen,s.published FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id WHERE p.product_id=90000001");
            assertEquals(before,after);
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product WHERE source_code=?",Integer.class,"TEST-C".getBytes(StandardCharsets.UTF_8)));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_erp_sku_identity WHERE erp_instance=? AND erp_sku_id=?",Integer.class,
                    "local-synthetic".getBytes(StandardCharsets.UTF_8),"TEST-C01".getBytes(StandardCharsets.UTF_8)));
            assertEquals(16,db.queryForObject("SELECT available_boxes FROM cocoflash_catalog_sku WHERE sku_id=90000002",Integer.class));
        }
    }
}
