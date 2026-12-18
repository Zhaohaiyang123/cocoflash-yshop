package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.product.service.cocoflash.CatalogSource;
import co.yixiang.yshop.module.product.service.cocoflash.CatalogSyncService;
import co.yixiang.yshop.module.product.service.cocoflash.JackyunSampleCatalogSource;
import co.yixiang.yshop.module.product.service.cocoflash.JackyunStoreCatalogSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Local evidence only; never called by an order transaction. */
@Component
@Profile("jackyun-test-store & cocoflash-order-mock & cocoflash-jackyun-test")
@ConditionalOnExpression("'${cocoflash.catalog.enabled:false}' == 'true' && '${cocoflash.catalog.source:}' == 'jackyun-test-store' && '${cocoflash.order.mock.enabled:false}' == 'true' && '${cocoflash.order.jackyun-test.enabled:false}' == 'true' && '${cocoflash.order.jackyun-test.isolation-marker:}' == 'CF-ISOLATED-0002' && '${cocoflash.stock-followup.enabled:false}' == 'true'")
public class StockFollowupJob {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(StockFollowupJob.class);
    private static final String SCOPE="warehouse-CF0002W261201-approved-test-goods-v1";
    private final JdbcTemplate db;
    private final CatalogSource source;
    private final CatalogSyncService sync;
    private final long tenant;
    private String completed;
    private long nextRetry;
    private String failedFingerprint;
    private int failures;

    public StockFollowupJob(JdbcTemplate db, CatalogSource source, CatalogSyncService sync,
                            @Value("${cocoflash.catalog.tenant-id}") long tenant,
                            @Value("${cocoflash.stock-followup.interval-ms:10000}") long interval) {
        if (interval < 5000) throw new IllegalArgumentException("stock followup interval too short");
        this.db=db; this.source=source; this.sync=sync; this.tenant=tenant;
    }

    @Scheduled(initialDelayString="${cocoflash.stock-followup.initial-delay-ms:5000}", fixedDelayString="${cocoflash.stock-followup.interval-ms:10000}")
    public synchronized void timer() {
        if (tenant != 1 || source.getClass()!=JackyunStoreCatalogSource.class
                || !JackyunSampleCatalogSource.INSTANCE.equals(source.instance()) || !SCOPE.equals(source.scope())
                || TransactionSynchronizationManager.isActualTransactionActive() || System.currentTimeMillis()<nextRetry) return;
        String fingerprint=null;
        try {
            fingerprint=db.queryForObject("SELECT COUNT(*), COALESCE(SUM(s.held_observed_at IS NOT NULL),0), COALESCE(SUM(s.partial_observation_json IS NOT NULL),0), COALESCE(SUM(s.phase='RELEASED'),0), COALESCE(SUM(s.wms_observed_at IS NOT NULL),0) FROM cocoflash_jky_sale s JOIN cocoflash_purchase_order o ON o.order_no=s.source_no WHERE o.tenant_id=? AND s.isolation_marker='CF-ISOLATED-0002' AND (s.held_observed_at IS NOT NULL OR s.partial_observation_json IS NOT NULL OR s.phase='RELEASED' OR s.wms_observed_at IS NOT NULL) AND EXISTS (SELECT 1 FROM cocoflash_purchase_order_line l WHERE l.order_no=o.order_no) AND NOT EXISTS (SELECT 1 FROM cocoflash_purchase_order_line l WHERE l.order_no=o.order_no AND (JSON_UNQUOTE(JSON_EXTRACT(l.line_json,'$.erpInstance')) IS NULL OR JSON_UNQUOTE(JSON_EXTRACT(l.line_json,'$.erpInstance'))<>? OR NOT EXISTS (SELECT 1 FROM cocoflash_catalog_sku k JOIN cocoflash_catalog_product p ON p.product_id=k.product_id JOIN cocoflash_erp_sku_identity i ON i.sku_id=k.sku_id WHERE k.sku_id=l.sku_id AND p.tenant_id=o.tenant_id AND p.source_instance=? AND p.source_scope=? AND i.erp_instance=? AND i.erp_sku_id=JSON_UNQUOTE(JSON_EXTRACT(l.line_json,'$.erpSkuId')))))",
                    (rs,n)->rs.getLong(1)+":"+rs.getLong(2)+":"+rs.getLong(3)+":"+rs.getLong(4)+":"+rs.getLong(5),
                    tenant,JackyunSampleCatalogSource.INSTANCE,JackyunSampleCatalogSource.INSTANCE,SCOPE,JackyunSampleCatalogSource.INSTANCE);
            if (fingerprint==null || fingerprint.equals("0:0:0:0:0") || fingerprint.equals(completed)) return;
            if (!fingerprint.equals(failedFingerprint)) { failedFingerprint=fingerprint; failures=0; }
            if (failures>=3) return;
            Long before=db.queryForObject("SELECT COALESCE(MAX(id),0) FROM cocoflash_catalog_sync_run WHERE tenant_id=? AND source_instance=? AND source_scope=?",Long.class,tenant,JackyunSampleCatalogSource.INSTANCE,SCOPE);
            sync.sync(tenant);
            var runs=db.queryForMap("SELECT COUNT(*) AS n, COALESCE(MAX(id),0) AS id FROM cocoflash_catalog_sync_run WHERE tenant_id=? AND source_instance=? AND source_scope=? AND id>?",tenant,JackyunSampleCatalogSource.INSTANCE,SCOPE,before);
            var status=sync.status(tenant);
            Object attempt=status.get("lastAttempt"), success=status.get("lastSuccess");
            if (!JackyunSampleCatalogSource.INSTANCE.equals(status.get("source")) || !SCOPE.equals(status.get("scope"))
                    || ((Number)runs.get("n")).longValue()!=1 || !(attempt instanceof java.util.Map<?,?> a)
                    || !(success instanceof java.util.Map<?,?> s) || !(a.get("id") instanceof Number aid)
                    || !(s.get("id") instanceof Number sid) || aid.longValue()!=((Number)runs.get("id")).longValue()
                    || sid.longValue()!=aid.longValue() || !"SUCCESS".equals(a.get("state"))
                    || !(a.get("affected") instanceof java.util.List<?> affected) || !affected.isEmpty())
                throw new IllegalStateException("Stock followup snapshot is incomplete or superseded");
            completed=fingerprint; failures=0; nextRetry=0;
        } catch (RuntimeException failure) {
            if (fingerprint!=null) { failedFingerprint=fingerprint; failures++; }
            LOG.warn("Stock followup failed; automatic retry is limited to three attempts per local evidence state");
            nextRetry=System.currentTimeMillis()+60000;
        }
    }
}
