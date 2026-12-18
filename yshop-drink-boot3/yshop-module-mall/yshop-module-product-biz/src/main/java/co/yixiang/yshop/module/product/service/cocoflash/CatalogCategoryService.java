package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Mall-owned category configuration backed by yshop category records. */
@Service
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class CatalogCategoryService {
    public record Category(long id, String name, int sort, long version, List<String> filters,
                           List<Dimension> availableFilters) {}
    public record Dimension(String key, String name, String unit) {}
    public record Edit(long id, long version, String name, int sort, List<String> filters) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final int shopId;

    public CatalogCategoryService(JdbcTemplate db, ObjectMapper json,
                                  @Value("${cocoflash.catalog.shop-id:0}") int shopId) {
        this.db = db;
        this.json = json;
        this.shopId = shopId;
    }

    @Transactional(rollbackFor = Exception.class)
    public void bootstrap(long tenant) {
        if (shopId <= 0) return;
        lockScope(tenant);
        List<String> names = db.queryForList(
                "SELECT DISTINCT category FROM cocoflash_catalog_product WHERE tenant_id=? AND category<>'' ORDER BY category",
                String.class, tenant);
        for (String name : names) {
            if (!findByName(tenant, name).isEmpty()) continue;
            insert(tenant, name, dimensions(tenant, name).stream().map(Dimension::key).toList());

        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Category create(long tenant, String name) {
        if (shopId <= 0) throw new IllegalArgumentException("请先配置商城店铺");
        if (name == null || name.isBlank() || name.trim().length() > 255)
            throw new IllegalArgumentException("请填写分类名称");
        lockScope(tenant);
        if (!findByName(tenant, name.trim()).isEmpty()) throw new IllegalArgumentException("分类名称重复");
        long id = insert(tenant, name.trim(), List.of());
        return list(tenant).stream().filter(category -> category.id() == id).findFirst().orElseThrow();
    }

    private long insert(long tenant, String name, List<String> filters) {
        KeyHolder key = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement(
                    "INSERT INTO yshop_store_product_category (tenant_id,shop_id,parent_id,name,pic_url,sort,description,status) VALUES (?,?,0,?,'',0,'',0)",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, tenant);
            statement.setInt(2, shopId);
            statement.setString(3, name);
            return statement;
        }, key);
        long id = java.util.Objects.requireNonNull(key.getKey()).longValue();
        db.update("INSERT INTO cocoflash_catalog_category(category_id,tenant_id,shop_id,filter_keys) VALUES (?,?,?,?)",
                id, tenant, shopId, write(filters));
        return id;
    }

    @Transactional(readOnly = true)
    public List<Category> list(long tenant) {
        if (shopId <= 0) return List.of();
        List<Map<String, Object>> rows = db.queryForList(
                "SELECT c.id,c.name,c.sort,m.version,m.filter_keys FROM cocoflash_catalog_category m " +
                "JOIN yshop_store_product_category c ON c.id=m.category_id AND c.tenant_id=m.tenant_id AND c.shop_id=m.shop_id " +
                "WHERE m.tenant_id=? AND m.shop_id=? AND c.deleted=0 AND c.status=0 ORDER BY c.sort ASC,c.id ASC",
                tenant, shopId);
        var result = new ArrayList<Category>();
        for (var row : rows) {
            String name = (String) row.get("name");
            result.add(new Category(((Number) row.get("id")).longValue(), name,
                    ((Number) row.get("sort")).intValue(), ((Number) row.get("version")).longValue(),
                    readKeys(row.get("filter_keys").toString()), dimensions(tenant, name)));
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public Category update(long tenant, Edit edit) {
        if (shopId <= 0) throw new IllegalArgumentException("请先配置商城店铺");
        if (edit == null || edit.name() == null || edit.name().isBlank() || edit.name().length() > 255
                || edit.sort() < 0 || edit.filters() == null) throw new IllegalArgumentException("分类资料不完整");
        lockScope(tenant);
        var rows = db.queryForList(
                "SELECT c.name,m.version FROM cocoflash_catalog_category m JOIN yshop_store_product_category c ON c.id=m.category_id " +
                "WHERE m.tenant_id=? AND m.shop_id=? AND c.tenant_id=m.tenant_id AND c.shop_id=m.shop_id AND c.status=0 AND c.deleted=0 AND c.id=? FOR UPDATE",
                tenant, shopId, edit.id());
        if (rows.size() != 1) throw new IllegalArgumentException("分类不存在或不属于本店");
        var row = rows.get(0);
        if (((Number) row.get("version")).longValue() != edit.version()) throw new IllegalArgumentException("Stale category version");
        String oldName = (String) row.get("name");
        String name = edit.name().trim();
        if (!oldName.equals(name) && !findByName(tenant, name).isEmpty()) throw new IllegalArgumentException("分类名称重复");
        Set<String> available = new LinkedHashSet<>(dimensions(tenant, oldName).stream().map(Dimension::key).toList());
        if (new LinkedHashSet<>(edit.filters()).size() != edit.filters().size() || !available.containsAll(edit.filters()))
            throw new IllegalArgumentException("筛选项不属于该分类商品");
        db.update("UPDATE yshop_store_product_category SET name=?,sort=? WHERE id=? AND tenant_id=? AND shop_id=?",
                name, edit.sort(), edit.id(), tenant, shopId);
        if (!oldName.equals(name)) {
            db.update("UPDATE cocoflash_catalog_product SET category=?,version=version+1 WHERE tenant_id=? AND category=?",
                    name, tenant, oldName);
        }
        db.update("UPDATE cocoflash_catalog_category SET filter_keys=?,version=version+1 WHERE category_id=? AND tenant_id=? AND shop_id=?",
                write(edit.filters()), edit.id(), tenant, shopId);
        return list(tenant).stream().filter(category -> category.id() == edit.id()).findFirst().orElseThrow();
    }

    @Transactional(rollbackFor = Exception.class)
    public String name(long tenant, long categoryId) {
        if (shopId <= 0) throw new IllegalArgumentException("请先配置商城店铺");
        lockScope(tenant);
        var names = db.queryForList("SELECT c.name FROM cocoflash_catalog_category m " +
                "JOIN yshop_store_product_category c ON c.id=m.category_id AND c.tenant_id=m.tenant_id AND c.shop_id=m.shop_id " +
                "WHERE m.tenant_id=? AND m.shop_id=? AND c.id=? AND c.deleted=0 AND c.status=0 FOR UPDATE",
                String.class, tenant, shopId, categoryId);
        if (names.size() != 1) throw new IllegalArgumentException("分类不存在或不属于本店");
        return names.get(0);
    }

    @Transactional(rollbackFor = Exception.class)
    public String resolveChangedName(long tenant, String category) {
        if (shopId <= 0) return category;
        if (category == null || category.isBlank()) throw new IllegalArgumentException("请选择商城分类");
        lockScope(tenant);
        var ids = findByName(tenant, category);
        if (ids.size() != 1) throw new IllegalArgumentException("分类不存在或不属于本店");
        return name(tenant, ids.get(0));
    }

    /** Refuse changes to managed categories through the original yshop mutation path. */
    @Transactional(rollbackFor = Exception.class)
    public void guardLegacyChange(long categoryId) {
        Integer tables = db.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='cocoflash_catalog_category'",
                Integer.class);
        if (tables == null || tables == 0) return;
        var managed = db.queryForList(
                "SELECT c.id FROM yshop_store_product_category c JOIN cocoflash_catalog_category m ON m.category_id=c.id " +
                "WHERE c.id=? FOR UPDATE", Long.class, categoryId);
        if (!managed.isEmpty()) {
            throw new co.yixiang.yshop.framework.common.exception.ServiceException(
                    409, "该分类已用于商城，请到商品管理的“分类与筛选”维护");
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Long> categoryIds(long tenant) {
        if (shopId <= 0) return Map.of();
        var rows = db.queryForList(
                "SELECT c.id,c.name FROM cocoflash_catalog_category m JOIN yshop_store_product_category c " +
                "ON c.id=m.category_id AND c.tenant_id=m.tenant_id AND c.shop_id=m.shop_id " +
                "WHERE m.tenant_id=? AND m.shop_id=? AND c.deleted=0 AND c.status=0", tenant, shopId);
        var result = new java.util.HashMap<String, Long>();
        for (var row : rows) result.put((String) row.get("name"), ((Number) row.get("id")).longValue());
        return result;
    }

    private void lockScope(long tenant) {
        Integer shops = db.queryForObject("SELECT COUNT(*) FROM yshop_store_shop WHERE id=? AND deleted=0", Integer.class, shopId);
        if (shops == null || shops != 1) throw new IllegalArgumentException("商城店铺不存在");
        db.update("INSERT INTO cocoflash_catalog_category_scope(tenant_id,shop_id) VALUES (?,?) ON DUPLICATE KEY UPDATE tenant_id=tenant_id", tenant, shopId);
        Integer activeShop = db.queryForObject("SELECT shop_id FROM cocoflash_catalog_category_scope WHERE tenant_id=? FOR UPDATE",
                Integer.class, tenant);
        if (activeShop == null || activeShop != shopId) throw new IllegalArgumentException("商城店铺配置不一致");
    }

    private List<Long> findByName(long tenant, String name) {
        return db.queryForList("SELECT c.id FROM cocoflash_catalog_category m JOIN yshop_store_product_category c ON c.id=m.category_id " +
                "WHERE m.tenant_id=? AND m.shop_id=? AND c.tenant_id=m.tenant_id AND c.shop_id=m.shop_id AND c.deleted=0 AND c.name=? FOR UPDATE",
                Long.class, tenant, shopId, name);
    }

    private List<Dimension> dimensions(long tenant, String name) {
        var dimensions = new java.util.LinkedHashMap<String, Dimension>();
        for (String data : db.queryForList("SELECT dimensions FROM cocoflash_catalog_product WHERE tenant_id=? AND category=? ORDER BY product_id",
                String.class, tenant, name)) {
            try {
                for (Dimension dimension : json.readValue(data, new TypeReference<List<Dimension>>() {})) {
                    if (dimension.key() != null && !dimension.key().isBlank()) dimensions.putIfAbsent(dimension.key(), dimension);
                }
            } catch (Exception e) {
                throw new IllegalStateException("商品规格资料无法读取", e);
            }
        }
        return List.copyOf(dimensions.values());
    }

    private List<String> readKeys(String value) {
        try { return json.readValue(value, new TypeReference<List<String>>() {}); }
        catch (Exception e) { throw new IllegalStateException("分类筛选资料无法读取", e); }
    }

    private String write(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalArgumentException("分类筛选资料不正确", e); }
    }
}
