package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.product.service.cocoflash.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.Map;

public class StockFollowupTest {
    static int checks;
    static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    static class Sync extends CatalogSyncService {
        int calls; boolean fail, unknown, missing, concurrent; Runnable during; final JdbcTemplate db;
        Sync(JdbcTemplate db) { super(null,null); this.db=db; }
        @Override public Map<String,Object> sync(long tenant) {
            calls++;
            db.update("INSERT INTO cocoflash_catalog_sync_run(tenant_id,source_instance,source_scope,state,affected) VALUES (1,?,?,'RUNNING','[]')",JackyunSampleCatalogSource.INSTANCE,SCOPE);
            Long id=db.queryForObject("SELECT MAX(id) FROM cocoflash_catalog_sync_run",Long.class);
            if (during!=null) { Runnable r=during; during=null; r.run(); }
            if (concurrent) db.update("INSERT INTO cocoflash_catalog_sync_run(tenant_id,source_instance,source_scope,state,affected) VALUES (1,?,?,'SUCCESS','[]')",JackyunSampleCatalogSource.INSTANCE,SCOPE);
            db.update("UPDATE cocoflash_catalog_sync_run SET state=?,affected=? WHERE id=?",fail?"FAILED":"SUCCESS",unknown?"[\"sku\"]":"[]",id);
            if(fail) throw new IllegalStateException("fixture failure");
            return Map.of();
        }
        @Override public Map<String,Object> status(long tenant) {
            var last=db.queryForList("SELECT id,state,affected FROM cocoflash_catalog_sync_run WHERE tenant_id=? AND source_instance=? AND source_scope=? ORDER BY id DESC LIMIT 1",tenant,JackyunSampleCatalogSource.INSTANCE,SCOPE);
            var success=db.queryForList("SELECT id,state,affected FROM cocoflash_catalog_sync_run WHERE tenant_id=? AND source_instance=? AND source_scope=? AND state='SUCCESS' ORDER BY id DESC LIMIT 1",tenant,JackyunSampleCatalogSource.INSTANCE,SCOPE);
            if(last.isEmpty() || success.isEmpty()) return Map.of("source",JackyunSampleCatalogSource.INSTANCE,"scope",SCOPE);
            var a=new java.util.HashMap<String,Object>(last.get(0));
            a.put("affected",missing?"invalid":unknown?java.util.List.of("sku"):java.util.List.of());
            return Map.of("source",JackyunSampleCatalogSource.INSTANCE,"scope",SCOPE,"lastAttempt",a,"lastSuccess",success.get(0));
        }
    }
    static final String SCOPE="warehouse-CF0002W261201-approved-test-goods-v1";
    public static void main(String[] args) throws Exception {
        var ds=new DriverManagerDataSource(System.getenv("JKY_TEST_URL"),System.getenv("JKY_TEST_USER"),System.getenv("JKY_TEST_PASSWORD"));
        var db=new JdbcTemplate(ds);
        for(String ddl: new String[]{
            "CREATE TABLE cocoflash_catalog_sync_run(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,source_instance VARBINARY(128),source_scope VARBINARY(128),state VARCHAR(32),affected JSON)",
            "CREATE TABLE cocoflash_purchase_order(order_no VARCHAR(32) PRIMARY KEY,tenant_id BIGINT)",
            "CREATE TABLE cocoflash_purchase_order_line(order_no VARCHAR(32),sku_id BIGINT,line_json JSON)",
            "CREATE TABLE cocoflash_jky_sale(source_no VARCHAR(32) PRIMARY KEY,held_observed_at DATETIME(3),partial_observation_json JSON,phase VARCHAR(32),wms_observed_at DATETIME(3),isolation_marker VARCHAR(96))",
            "CREATE TABLE cocoflash_catalog_product(product_id BIGINT PRIMARY KEY,tenant_id BIGINT,source_instance VARBINARY(128),source_scope VARBINARY(128))",
            "CREATE TABLE cocoflash_catalog_sku(sku_id BIGINT PRIMARY KEY,product_id BIGINT)",
            "CREATE TABLE cocoflash_erp_sku_identity(sku_id BIGINT PRIMARY KEY,erp_instance VARBINARY(128),erp_sku_id VARBINARY(128))"}) db.execute(ddl);
        String instance=JackyunSampleCatalogSource.INSTANCE, scope="warehouse-CF0002W261201-approved-test-goods-v1";
        db.update("INSERT INTO cocoflash_catalog_product VALUES (1,1,?,?)",instance,scope);
        db.update("INSERT INTO cocoflash_catalog_sku VALUES (1,1)");
        db.update("INSERT INTO cocoflash_erp_sku_identity VALUES (1,?,'sku')",instance);
        var source=new JackyunStoreCatalogSource((method,body)->{ throw new AssertionError("unexpected vendor request"); });
        var sync=new Sync(db); var job=new StockFollowupJob(db,source,sync,1,10000);
        job.timer(); check(sync.calls==0,"empty history");
        db.update("INSERT INTO cocoflash_purchase_order VALUES ('a',1)");
        db.update("INSERT INTO cocoflash_purchase_order_line VALUES ('a',1,?)","{\"erpInstance\":\""+instance+"\",\"erpSkuId\":\"sku\"}");
        db.update("INSERT INTO cocoflash_jky_sale VALUES ('a',NULL,NULL,'PREPARING',NULL,'CF-ISOLATED-0002')");
        job.timer(); check(sync.calls==0,"unproven hold");
        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=NOW(3),phase='HELD'");
        job.timer(); job.timer(); check(sync.calls==1,"hold and idle duplicate");
        sync.during=()->db.update("UPDATE cocoflash_jky_sale SET phase='RELEASED'");
        db.update("UPDATE cocoflash_jky_sale SET wms_observed_at=NOW(3)");
        job.timer(); job.timer(); check(sync.calls==3,"change during read must follow up");
        var restarted=new StockFollowupJob(db,source,sync,1,10000); restarted.timer(); check(sync.calls==4,"restart recovers existing history");
        db.update("UPDATE cocoflash_catalog_product SET source_scope='foreign'");
        var foreign=new StockFollowupJob(db,source,sync,1,10000); foreign.timer(); check(sync.calls==4,"foreign scope");
        var wrongTenant=new StockFollowupJob(db,source,sync,2,10000); wrongTenant.timer(); check(sync.calls==4,"foreign tenant");
        db.update("UPDATE cocoflash_catalog_product SET source_scope=?",scope);
        sync.fail=true; var failing=new StockFollowupJob(db,source,sync,1,10000); failing.timer(); failing.timer(); check(sync.calls==5,"failure must back off");
        sync.fail=false;
        var retryAt=StockFollowupJob.class.getDeclaredField("nextRetry"); retryAt.setAccessible(true); retryAt.setLong(failing,0);
        failing.timer(); check(sync.calls==6,"failed refresh must retry");
        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=NULL,wms_observed_at=NULL,phase='HELD_OR_PARTIAL',partial_observation_json='{}'");
        var partial=new StockFollowupJob(db,source,sync,1,10000); partial.timer(); check(sync.calls==7,"partial hold");
        db.update("UPDATE cocoflash_jky_sale SET phase='RELEASED'");
        var a=new Thread(partial::timer); var b=new Thread(partial::timer); a.start(); b.start(); a.join(); b.join();
        check(sync.calls==8,"concurrent duplicate");
        check(StockFollowupJob.class.getAnnotation(org.springframework.boot.autoconfigure.condition.ConditionalOnExpression.class).value().contains("${cocoflash.stock-followup.enabled:false}"),"default must be off");
        try { new StockFollowupJob(db,source,sync,1,1); throw new AssertionError("short interval accepted"); } catch (IllegalArgumentException expected) { checks++; }
        CatalogSource unrelated=new CatalogSource() {
            public String instance() { return instance; }
            public String scope() { return scope; }
            public Page read(String cursor) { throw new AssertionError("unrelated source read"); }
        };
        new StockFollowupJob(db,unrelated,sync,1,10000).timer(); check(sync.calls==8,"unrelated source must not run");
        sync.fail=true; var bounded=new StockFollowupJob(db,source,sync,1,10000);
        for(int i=0;i<5;i++) { retryAt.setLong(bounded,0); bounded.timer(); }
        check(sync.calls==11,"permanent failure limited to three attempts");
        sync.fail=false;
        for(int i=0;i<1001;i++) {
            String id="bulk"+i;
            db.update("INSERT INTO cocoflash_purchase_order VALUES (?,1)",id);
            db.update("INSERT INTO cocoflash_purchase_order_line VALUES (?,1,?)",id,"{\"erpInstance\":\""+instance+"\",\"erpSkuId\":\"sku\"}");
            db.update("INSERT INTO cocoflash_jky_sale VALUES (?,NOW(3),NULL,'HELD',NULL,'CF-ISOLATED-0002')",id);
        }
        new StockFollowupJob(db,source,sync,1,10000).timer(); check(sync.calls==12,"large history must not stop refresh");
        sync.unknown=true; var unknownJob=new StockFollowupJob(db,source,sync,1,10000);
        int before=sync.calls; unknownJob.timer(); unknownJob.timer(); check(sync.calls==before+1,"unknown must wait");
        retryAt.setLong(unknownJob,0); unknownJob.timer(); retryAt.setLong(unknownJob,0); unknownJob.timer(); retryAt.setLong(unknownJob,0); unknownJob.timer();
        check(sync.calls==before+3,"persistent unknown limited to three attempts");
        sync.unknown=false; var resolved=new StockFollowupJob(db,source,sync,1,10000);
        sync.unknown=true; resolved.timer(); sync.unknown=false; retryAt.setLong(resolved,0); resolved.timer(); resolved.timer();
        check(sync.calls==before+5,"unknown resolved without new event becomes idle");
        sync.missing=true; var missingJob=new StockFollowupJob(db,source,sync,1,10000); missingJob.timer(); sync.missing=false; retryAt.setLong(missingJob,0); missingJob.timer();
        check(sync.calls==before+7,"missing affected status must retry");
        sync.concurrent=true; var concurrentJob=new StockFollowupJob(db,source,sync,1,10000); concurrentJob.timer(); sync.concurrent=false; retryAt.setLong(concurrentJob,0); concurrentJob.timer();
        check(sync.calls==before+9,"concurrent manual import cannot acknowledge task import");
        sync.fail=true; var laterFailure=new StockFollowupJob(db,source,sync,1,10000); laterFailure.timer(); sync.fail=false; retryAt.setLong(laterFailure,0); laterFailure.timer();
        check(sync.calls==before+11,"old success cannot acknowledge later failure");
        System.out.println("stock followup: "+checks+" checks observed");
    }
}
