package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.util.*;

@Repository
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogSyncStore {
    private final JdbcTemplate db;
    private final CatalogImportRepository imports;
    private final ObjectMapper json;
    public CatalogSyncStore(JdbcTemplate db, CatalogImportRepository imports, ObjectMapper json) {
        this.db = db; this.imports = imports; this.json = json;
    }
    private byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalArgumentException("Invalid synchronization result"); }
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public long start(long tenant, String source, String scope) {
        db.update("INSERT IGNORE INTO cocoflash_catalog_sync_scope(tenant_id,source_instance,source_scope) VALUES(?,?,?)",
                tenant,bytes(source),bytes(scope));
        byte[] registered = db.queryForObject("SELECT source_scope FROM cocoflash_catalog_sync_scope WHERE tenant_id=? AND source_instance=? FOR UPDATE",
                byte[].class,tenant,bytes(source));
        if (!Arrays.equals(registered,bytes(scope)))
            throw new IllegalArgumentException("该货源已有同步范围，暂不支持切换或重叠");
        Integer conflicting = db.queryForObject("SELECT COUNT(*) FROM cocoflash_catalog_product WHERE tenant_id=? AND source_instance=? AND source_scope<>?",
                Integer.class,tenant,bytes(source),bytes(scope));
        if (conflicting == null || conflicting != 0)
            throw new IllegalArgumentException("已有商品属于其他同步范围，请先核对");
        var keys = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement("INSERT INTO cocoflash_catalog_sync_run(tenant_id,source_instance,source_scope,started_at,state,affected) VALUES (?,?,?,UTC_TIMESTAMP(3),'RUNNING','[]')", Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1,tenant); statement.setBytes(2,bytes(source)); statement.setBytes(3,bytes(scope));
            return statement;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void fail(long id, String reason, List<String> affected) {
        String safe = reason == null ? "同步失败" : reason.substring(0, Math.min(255, reason.length()));
        db.update("UPDATE cocoflash_catalog_sync_run SET completed_at=UTC_TIMESTAMP(3),state='FAILED',reason=?,affected=? WHERE id=? AND state='RUNNING'",safe,encode(affected),id);
    }

    @Transactional(rollbackFor=Exception.class)
    public boolean apply(long tenant, String source, String scope, long id, CatalogSnapshotReader.Snapshot snapshot, int issueCount) {
        var last = db.queryForObject("SELECT last_success_id FROM cocoflash_catalog_sync_scope WHERE tenant_id=? AND source_instance=? AND source_scope=? FOR UPDATE",
                Long.class,tenant,bytes(source),bytes(scope));
        if (last != null && last > id) {
            db.update("UPDATE cocoflash_catalog_sync_run SET completed_at=UTC_TIMESTAMP(3),state='SUPERSEDED',reason=? WHERE id=?",
                    "较新的同步已完成",id);
            return false;
        }
        if (!snapshot.products().isEmpty()) imports.importComplete(tenant,source,scope,snapshot.products());
        if (snapshot.authoritative()) revokeAbsent(tenant,source,scope,snapshot.products());
        int skus = snapshot.products().stream().mapToInt(p -> p.skus().size()).sum();
        db.update("UPDATE cocoflash_catalog_sync_scope SET last_success_id=? WHERE tenant_id=? AND source_instance=? AND source_scope=?",
                id,tenant,bytes(source),bytes(scope));
        db.update("UPDATE cocoflash_catalog_sync_run SET completed_at=UTC_TIMESTAMP(3),state='SUCCESS',reason=?,affected=?,products=?,skus=?,issues=? WHERE id=?",
                snapshot.unknownStock().isEmpty() ? "" : "部分库存未知",encode(snapshot.unknownStock()),snapshot.products().size(),skus,issueCount,id);
        return true;
    }

    private void revokeAbsent(long tenant, String source, String scope, List<CatalogSource.Product> products) {
        var productSkus = new HashMap<String, Set<String>>();
        for (var product : products) {
            var ids = new HashSet<String>();
            for (var sku : product.skus()) ids.add(sku.id());
            productSkus.put(product.id(), ids);
        }
        var rows = db.queryForList("SELECT p.product_id,p.source_code,s.sku_id,i.erp_sku_id FROM cocoflash_catalog_product p JOIN cocoflash_catalog_sku s ON s.product_id=p.product_id JOIN cocoflash_erp_sku_identity i ON i.sku_id=s.sku_id WHERE p.tenant_id=? AND p.source_instance=? AND p.source_scope=? AND s.active=1 FOR UPDATE",
                tenant,bytes(source),bytes(scope));
        Set<Long> changed = new HashSet<>();
        for (var row : rows) {
            String product = new String((byte[])row.get("source_code"),StandardCharsets.UTF_8);
            String sku = new String((byte[])row.get("erp_sku_id"),StandardCharsets.UTF_8);
            if (!productSkus.getOrDefault(product,Set.of()).contains(sku)) {
                db.update("UPDATE cocoflash_catalog_sku SET active=0 WHERE sku_id=?",row.get("sku_id"));
                changed.add(((Number)row.get("product_id")).longValue());
            }
        }
        for (Long productId : changed) db.update("UPDATE cocoflash_catalog_product SET version=version+1 WHERE product_id=? AND tenant_id=?",productId,tenant);
    }

    public Map<String,Object> status(long tenant, String source, String scope) {
        var result = new LinkedHashMap<String,Object>();
        result.put("source",source); result.put("scope",scope);
        result.put("lastAttempt", run(tenant,source,scope,false));
        result.put("lastSuccess", run(tenant,source,scope,true));
        return result;
    }
    private Map<String,Object> run(long tenant, String source, String scope, boolean success) {
        var rows = db.queryForList("SELECT id,started_at,completed_at,state,reason,affected,products,skus,issues FROM cocoflash_catalog_sync_run WHERE tenant_id=? AND source_instance=? AND source_scope=? " +
                (success ? "AND state='SUCCESS' " : "") + "ORDER BY id DESC LIMIT 1",tenant,bytes(source),bytes(scope));
        if (rows.isEmpty()) return null;
        var row = rows.get(0);
        var result = new LinkedHashMap<String,Object>();
        result.put("id",row.get("id"));
        result.put("startedAt",row.get("started_at").toString().replace(' ','T')+"Z");
        result.put("completedAt",row.get("completed_at") == null ? null : row.get("completed_at").toString().replace(' ','T')+"Z");
        result.put("state",row.get("state")); result.put("reason",row.get("reason"));
        try { result.put("affected",json.readValue(row.get("affected").toString(),List.class)); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid stored synchronization status"); }
        result.put("products",row.get("products")); result.put("skus",row.get("skus")); result.put("issues",row.get("issues"));
        return result;
    }
}
