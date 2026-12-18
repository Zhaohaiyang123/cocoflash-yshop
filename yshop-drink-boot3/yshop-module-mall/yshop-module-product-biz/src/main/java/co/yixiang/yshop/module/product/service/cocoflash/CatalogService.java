package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import static co.yixiang.yshop.module.product.service.cocoflash.CatalogImportRepository.args;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Date;
import java.time.LocalDate;
import java.util.*;

@Service
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogService {
    public record Price(long skuId,
                        @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=FenDeserializer.class) Integer retailFen,
                        @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=FenDeserializer.class) Integer storeFen,
                        @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=FenDeserializer.class) Integer wholesaleFen) {}
    public record Registration(boolean required, String number, String documentUrl, LocalDate validUntil) {}
    public record Presentation(long id, long version, String displayName, String description, String image,
                               String category, int sort, Registration registration, List<Price> prices, Long categoryId) {
        public Presentation(long id, long version, String displayName, String description, String image,
                            String category, int sort, Registration registration, List<Price> prices) {
            this(id, version, displayName, description, image, category, sort, registration, prices, null);
        }
    }
    public record Publication(long id, long version, List<Long> skuIds, boolean published) {}
    private final CatalogMapper mapper;
    private CatalogCategoryService categories;
    private org.springframework.beans.factory.ObjectProvider<DisplayGroupService> displayGroupProvider;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDisplayGroupProvider(org.springframework.beans.factory.ObjectProvider<DisplayGroupService> provider) { this.displayGroupProvider = provider; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCategories(CatalogCategoryService categories) { this.categories = categories; }
    private final ObjectMapper json;
    private final SyntheticCatalogAssetPolicy assets;
    private final CatalogSyncService syncService;

    public CatalogService(CatalogMapper mapper, ObjectMapper json, SyntheticCatalogAssetPolicy assets, CatalogSyncService syncService) {
        this.mapper = mapper; this.json = json; this.assets = assets; this.syncService = syncService;
    }

    public Map<String, Object> sync(long tenant) { return syncService.sync(tenant); }

    public Map<String, Object> syncStatus(long tenant) { return syncService.status(tenant); }

    @Transactional(readOnly=true)
    public Map<String, Object> page(long tenant, int pageNo, int pageSize, String q, String category, String status, String issue) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("页码或每页数量不正确");
        long offset = (long)(pageNo - 1) * pageSize;
        if (empty(issue)) {
            var rows = mapper.products(tenant,q,category,true,status,pageSize,offset);
            return Map.of("list",renderRows(rows,true),"total",mapper.countProducts(tenant,q,category,true,status));
        }
        // Derived issues include certificate dates and missing prices. Scan in bounded batches.
        var page = new ArrayList<Map<String,Object>>();
        long matched = 0, scanOffset = 0;
        while (true) {
            var rows = mapper.products(tenant,q,category,true,status,100,scanOffset);
            for (var product : renderRows(rows,true)) {
                if (((List<?>)product.get("issues")).toString().contains(issue)) {
                    if (matched >= offset && page.size() < pageSize) page.add(product);
                    matched++;
                }
            }
            if (rows.size() < 100) break;
            scanOffset += rows.size();
        }
        return Map.of("list",page,"total",matched);
    }

    @Transactional(readOnly=true)
    public Map<String, Object> detail(long tenant, long id) {
        var row = mapper.product(tenant,id);
        if (row == null) throw new IllegalArgumentException("商品不存在或无权访问");
        return renderRows(List.of(row),true).get(0);
    }

    @Transactional(readOnly=true)
    public List<Map<String, Object>> customer(long tenant, String q, String category) {
        return customer(tenant,q,category,"RETAIL");
    }

    @Transactional(readOnly=true)
    public List<Map<String, Object>> customer(long tenant, String q, String category, String role) {
        if (!Set.of("RETAIL", "STORE", "WHOLESALE").contains(role)) throw new IllegalArgumentException("购买身份无效");
        DisplayGroupService displayGroups = displayGroupProvider == null ? null : displayGroupProvider.getIfAvailable();
        var rows = renderRows(mapper.products(tenant,displayGroups==null?q:null,displayGroups==null?category:null,false,null,null,0),false,role).stream()
                .filter(p -> !((List<?>)p.get("skus")).isEmpty()).toList();
        if (displayGroups == null) return rows;
        var matching = mapper.products(tenant,q,category,false,null,null,0).stream()
                .map(row -> number(row.get("product_id"))).collect(java.util.stream.Collectors.toSet());
        return displayGroups.project(tenant, rows, matching);
    }

    private List<Map<String, Object>> products(long tenant, boolean staff, String q, String category) {
        return renderRows(mapper.products(tenant,q,category,staff,null,null,0),staff).stream()
                .filter(p -> staff || !((List<?>)p.get("skus")).isEmpty()).toList();
    }

    private List<Map<String,Object>> renderRows(List<Map<String,Object>> rows, boolean staff) {
        return renderRows(rows, staff, "RETAIL");
    }

    private List<Map<String,Object>> renderRows(List<Map<String,Object>> rows, boolean staff, String role) {
        if (rows.isEmpty()) return List.of();
        var ids = rows.stream().map(row -> number(row.get("product_id"))).toList();
        var grouped = new HashMap<Long,List<Map<String,Object>>>();
        for (var sku : mapper.skus(ids)) grouped.computeIfAbsent(number(sku.get("product_id")), ignored -> new ArrayList<>()).add(sku);
        long tenant = number(rows.get(0).get("tenant_id"));
        Map<String, Long> categoryIds = categories == null ? Map.of() : categories.categoryIds(tenant);
        return rows.stream().map(row -> render(row,staff,role,grouped.getOrDefault(number(row.get("product_id")),List.of()),categoryIds)).toList();
    }

    private Map<String, Object> render(Map<String, Object> row, boolean staff, String role, List<Map<String,Object>> skus, Map<String,Long> categoryIds) {
        long id = number(row.get("product_id"));
        var dimensions = read((String)row.get("dimensions"), new TypeReference<List<Map<String,Object>>>(){});
        var registration = registration(row);
        var renderedSkus = new ArrayList<Map<String,Object>>();
        var allIssues = new ArrayList<Map<String,Object>>();
        var dimensionKeys = dimensions.stream().map(d -> (String)d.get("key")).toList();
        var tupleCounts = new HashMap<Map<String,String>,Integer>();
        for (var sku : skus) {
            if (!bool(sku.get("active"))) continue;
            var values = read((String)sku.get("values_json"), new TypeReference<Map<String,String>>(){});
            if (completeValues(values,dimensionKeys)) tupleCounts.merge(values,1,Integer::sum);
        }
        int published = 0;
        for (var sku : skus) {
            long skuId = number(sku.get("sku_id"));
            boolean active = bool(sku.get("active"));
            boolean on = bool(sku.get("published"));
            if (on) published++;
            var values = read((String)sku.get("values_json"), new TypeReference<Map<String,String>>(){});
            var sourceIssues = new ArrayList<>(read((String)sku.get("issues"), new TypeReference<List<CatalogPublicationRules.Issue>>(){}));
            sourceIssues.removeIf(issue -> "DUPLICATE_COMBINATION".equals(issue.code()));
            if (active && tupleCounts.getOrDefault(values,0) > 1)
                sourceIssues.add(new CatalogPublicationRules.Issue("DUPLICATE_COMBINATION", "规格组合重复"));
            Integer price = integer(sku.get("retail_fen"));
            var rules = CatalogPublicationRules.blockingIssues(active, values,
                    dimensionKeys, sourceIssues, price, integer(sku.get("store_fen")), integer(sku.get("wholesale_fen")),
                    new CatalogPublicationRules.Registration(registration.required(), registration.number(), registration.documentUrl(), registration.validUntil()), LocalDate.now());
            var issues = new ArrayList<Map<String,Object>>();
            rules.forEach(i -> issues.add(Map.of("skuId", skuId, "code", i.code(), "message", i.message())));
            if (price == null) issues.add(Map.of("skuId", skuId, "code", "RETAIL_PRICE_MISSING", "message", "未设置零售价"));
            if (sku.get("store_fen") == null) issues.add(Map.of("skuId", skuId, "code", "STORE_PRICE_MISSING", "message", "未设置门店价"));
            if (sku.get("wholesale_fen") == null) issues.add(Map.of("skuId", skuId, "code", "WHOLESALE_PRICE_MISSING", "message", "未设置批发价"));
            allIssues.addAll(issues);
            if (!staff && (!on || !active || rules.stream().anyMatch(issue ->
                    Set.of("SPECIFICATION_INCOMPLETE", "DUPLICATE_COMBINATION", "UNPARSED_SPECIFICATION").contains(issue.code()))))
                continue;
            var item = new LinkedHashMap<String,Object>();
            item.put("id", skuId); item.put("values", values); item.put("availableBoxes", sku.get("available_boxes"));
            if (staff) {
                item.put("erpSkuCode", (String)sku.get("source_display_code"));
                item.put("barcode", sku.get("barcode")); item.put("active", active); item.put("published", on);
                var prices = new LinkedHashMap<String,Object>(); prices.put("retailFen", price); prices.put("storeFen", integer(sku.get("store_fen"))); prices.put("wholesaleFen", integer(sku.get("wholesale_fen")));
                item.put("prices", prices); item.put("issues", issues);
            } else {
                Long stock = sku.get("available_boxes") == null ? null : ((Number) sku.get("available_boxes")).longValue();
                Integer buyerPrice = switch (role) {
                    case "STORE" -> integer(sku.get("store_fen"));
                    case "WHOLESALE" -> integer(sku.get("wholesale_fen"));
                    default -> price;
                };
                String missingPrice = switch (role) {
                    case "STORE" -> "未设置门店价";
                    case "WHOLESALE" -> "未设置批发价";
                    default -> "未设置零售价";
                };
                String reason = !rules.isEmpty() ? rules.get(0).message() : buyerPrice == null ? missingPrice : stock == null ? "库存未知" : stock == 0 ? "暂无库存" : "";
                item.put("priceFen", buyerPrice); item.put("buyable", reason.isEmpty()); item.put("reason", reason);
            }
            renderedSkus.add(item);
        }
        var p = new LinkedHashMap<String,Object>();
        p.put("id", id); p.put("displayName", row.get("display_name")); p.put("description", row.get("description"));
        p.put("image", row.get("image")); p.put("category", row.get("category"));
        p.put("categoryId", categoryIds.get(row.get("category"))); p.put("sort", row.get("sort"));
        p.put("dimensions", dimensions); p.put("skus", renderedSkus);
        if (!staff) {
            boolean publicRegistration = registration.required() && !empty(registration.number()) &&
                    registration.validUntil() != null && assets.isPublicProductDocument(number(row.get("tenant_id")),id,registration.documentUrl());
            p.put("registration", publicRegistration ? registration : null);
        }
        if (staff) {
            p.put("sourceCode", (String)row.get("source_display_code")); p.put("version", number(row.get("version")));
            p.put("registration", registration); p.put("status", published == 0 ? (bool(row.get("ever_published")) ? "OFF_SALE" : "DRAFT") : published == skus.size() ? "ON_SALE" : "PARTIAL");
            p.put("issues", allIssues); p.put("syncedAt", String.valueOf(row.get("synced_at")));
        }
        return p;
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> presentation(long tenant, Presentation request) {
        var row = locked(tenant, request.id(), request.version());
        if (empty(request.displayName()) || request.displayName().length() > 255 || request.description() == null || request.image() == null || request.category() == null || request.registration() == null || request.prices() == null)
            throw new IllegalArgumentException("请填写完整的商品展示资料");
        var registration = request.registration();
        assets.validate(tenant,request.id(),request.image(), registration.documentUrl());
        if (registration.required() != bool(row.get("registration_required"))) throw new IllegalArgumentException("证照是否必需由来源决定");
        var ids = new HashSet<Long>();
        for (var price : request.prices()) {
            if (!ids.add(price.skuId()) || invalid(price.retailFen()) || invalid(price.storeFen()) || invalid(price.wholesaleFen())) throw new IllegalArgumentException("规格重复或价格不是正数");
            if (mapper.prices(args("retail",price.retailFen(),"store",price.storeFen(),"wholesale",price.wholesaleFen(),"productId",request.id(),"skuId",price.skuId())) != 1)
                throw new IllegalArgumentException("规格不属于该商品： " + price.skuId());
        }
        int count = mapper.countSkus(request.id());
        if (ids.size() != count) throw new IllegalArgumentException("请为每个规格提交价格信息");
        mapper.presentation(args("name",request.displayName(),"description",request.description(),"image",request.image(),"category",request.category(),"sort",request.sort(),
                "number",registration.number() == null ? "" : registration.number(),"document",registration.documentUrl() == null ? "" : registration.documentUrl(),"validUntil",registration.validUntil(),"tenant",tenant,"id",request.id()));
        return detail(tenant, request.id());
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> publication(long tenant, Publication request) {
        locked(tenant, request.id(), request.version());
        if (request.skuIds() == null || request.skuIds().isEmpty() || new HashSet<>(request.skuIds()).size() != request.skuIds().size()) throw new IllegalArgumentException("请选择不同的规格");
        var current = detail(tenant, request.id());
        @SuppressWarnings("unchecked") var skus = (List<Map<String,Object>>) current.get("skus");
        for (long skuId : request.skuIds()) {
            var sku = skus.stream().filter(s -> number(s.get("id")) == skuId).findFirst().orElseThrow(() -> new IllegalArgumentException("规格不属于该商品： " + skuId));
            if (request.published()) {
                @SuppressWarnings("unchecked") var issues = (List<Map<String,Object>>)sku.get("issues");
                var blockers = issues.stream().filter(i -> !((String)i.get("code")).endsWith("_PRICE_MISSING")).toList();
                if (!blockers.isEmpty()) throw new IllegalArgumentException("规格 " + skuId + " 暂不能上架：" + blockers);
            }
        }
        for (long skuId : request.skuIds()) mapper.publication(args("published",request.published(),"skuId",skuId,"productId",request.id()));
        mapper.incrementVersion(args("published",request.published(),"tenant",tenant,"id",request.id()));
        return detail(tenant, request.id());
    }

    private Map<String,Object> locked(long tenant, long id, long version) {
        var row = mapper.lockProduct(tenant,id);
        if (row == null) throw new IllegalArgumentException("商品不存在或无权访问");
        if (number(row.get("version")) != version) throw new IllegalArgumentException("Stale product version");
        return row;
    }
    private Registration registration(Map<String,Object> row) {
        Object date = row.get("registration_valid_until");
        return new Registration(bool(row.get("registration_required")), (String)row.get("registration_number"), (String)row.get("registration_document_url"), date == null ? null : ((Date)date).toLocalDate());
    }
    private <T> T read(String value, TypeReference<T> type) {
        try { return json.readValue(value, type); } catch (Exception e) { throw new IllegalStateException("Invalid persisted catalog data", e); }
    }
    private static boolean completeValues(Map<String,String> values, List<String> dimensionKeys) {
        return values != null && dimensionKeys != null && !dimensionKeys.isEmpty()
                && values.size() == dimensionKeys.size()
                && dimensionKeys.stream().allMatch(key -> !empty(key) && !empty(values.get(key)));
    }
    private static boolean bool(Object value) { return value instanceof Boolean b ? b : ((Number)value).intValue() != 0; }
    private static long number(Object value) { return ((Number)value).longValue(); }
    private static Integer integer(Object value) { return value == null ? null : ((Number)value).intValue(); }
    private static boolean invalid(Integer value) { return value != null && value <= 0; }
    private static boolean empty(String value) { return value == null || value.isBlank(); }
}
