package co.yixiang.yshop.module.product.service.cocoflash;

import java.util.*;

/** Builds one validated, scoped snapshot before any catalog writes are made. */
public final class CatalogSnapshotReader {
    private CatalogSnapshotReader() {}
    public record Snapshot(boolean authoritative, List<CatalogSource.Product> products, List<String> unknownStock) {}
    public static final class ReadFailure extends IllegalArgumentException {
        private final List<String> affected;
        ReadFailure(String reason, Collection<CatalogSource.Product> partial) {
            super(reason);
            affected = partial.stream().map(CatalogSource.Product::code).filter(Objects::nonNull).limit(100).toList();
        }
        ReadFailure(String reason, List<String> affected) {
            super(reason);
            this.affected = List.copyOf(affected);
        }
        public List<String> affected() { return affected; }
    }

    public static Snapshot read(CatalogSource source) {
        String instance = source.instance(), scope = source.scope();
        if (blank(instance) || blank(scope)) throw new IllegalArgumentException("货源或同步范围未配置");
        String cursor = null;
        Boolean authoritative = null;
        var seen = new HashSet<String>();
        var products = new LinkedHashMap<String, CatalogSource.Product>();
        var skuIds = new HashSet<String>();
        for (int pageNumber = 1; pageNumber <= 1000; pageNumber++) {
            CatalogSource.Page page;
            try { page = source.read(cursor); }
            catch (JackyunStoreCatalogSource.SourceReadFailure e) { throw new ReadFailure(e.getMessage(), e.affected); }
            catch (RuntimeException e) { throw new ReadFailure("第 " + pageNumber + " 页读取失败",products.values()); }
            if (page == null || !Objects.equals(instance, page.instance()) || !Objects.equals(scope, page.scope())
                    || !Objects.equals(cursor, page.cursor()) || page.products() == null)
                throw new ReadFailure("第 " + pageNumber + " 页范围或游标不一致",products.values());
            if (authoritative == null) authoritative = page.authoritative();
            else if (authoritative != page.authoritative()) throw new IllegalArgumentException("分页完整性标记不一致");
            for (var product : page.products()) {
                if (product == null || blank(product.id()) || blank(product.code()) || blank(product.name())
                        || product.category() == null || product.dimensions() == null || product.skus() == null)
                    throw new IllegalArgumentException("商品资料不完整");
                var old = products.get(product.id());
                if (old != null && (!old.code().equals(product.code()) || !old.name().equals(product.name())
                        || !old.category().equals(product.category()) || old.registrationRequired() != product.registrationRequired()
                        || !old.dimensions().equals(product.dimensions()) || !Objects.equals(old.retailProductKind(),product.retailProductKind())))
                    throw new IllegalArgumentException("商品跨页资料不一致：" + product.code());
                var merged = new ArrayList<CatalogSource.Sku>();
                if (old != null) merged.addAll(old.skus());
                for (var sku : product.skus()) {
                    if (sku == null || blank(sku.id()) || blank(sku.code()) || sku.values() == null || sku.issues() == null
                            || sku.barcode() == null || sku.issues().stream().anyMatch(Objects::isNull)
                            || (sku.availableBoxes() != null && sku.availableBoxes() < 0))
                        throw new IllegalArgumentException("货品资料不完整：" + product.code());
                    if (!skuIds.add(sku.id())) throw new IllegalArgumentException("货品编号重复：" + sku.code());
                    merged.add(sku);
                }
                products.put(product.id(), new CatalogSource.Product(product.id(), product.code(), product.name(),
                        product.category(), product.registrationRequired(), product.dimensions(), List.copyOf(merged), product.retailProductKind()));
            }
            if (page.nextCursor() == null) {
                var result = new ArrayList<CatalogSource.Product>();
                var unknown = new ArrayList<String>();
                for (var product : products.values()) {
                    if (product.skus().isEmpty()) throw new IllegalArgumentException("商品没有货品：" + product.code());
                    var dimensionKeys = product.dimensions().stream().map(CatalogSource.Dimension::key).toList();
                    if (dimensionKeys.isEmpty()) {
                        boolean quarantined = product.skus().stream().allMatch(sku -> sku.values().isEmpty()
                                && sku.issues().stream().anyMatch(issue -> "UNVERIFIED_SELLING_DIMENSIONS".equals(issue.code())));
                        if (!quarantined) throw new IllegalArgumentException("商品规格定义不完整：" + product.code());
                    } else if (dimensionKeys.stream().anyMatch(CatalogSnapshotReader::blank)
                            || new HashSet<>(dimensionKeys).size() != dimensionKeys.size()) {
                        throw new IllegalArgumentException("商品规格定义不完整：" + product.code());
                    }
                    var counts = new HashMap<Map<String, String>, Integer>();
                    for (var sku : product.skus()) {
                        if (!dimensionKeys.isEmpty() && sku.active() && sku.values().size() == dimensionKeys.size()
                                && dimensionKeys.stream().allMatch(k -> !blank(sku.values().get(k))))
                            counts.merge(sku.values(), 1, Integer::sum);
                        if (sku.availableBoxes() == null) unknown.add(sku.code());
                    }
                    var normalized = new ArrayList<CatalogSource.Sku>();
                    for (var sku : product.skus()) {
                        var issues = new ArrayList<>(sku.issues());
                        issues.removeIf(i -> "DUPLICATE_COMBINATION".equals(i.code()));
                        if (sku.active() && counts.getOrDefault(sku.values(), 0) > 1)
                            issues.add(new CatalogPublicationRules.Issue("DUPLICATE_COMBINATION", "规格组合重复"));
                        normalized.add(new CatalogSource.Sku(sku.id(), sku.code(), sku.barcode(), sku.values(),
                                sku.availableBoxes(), sku.active(), List.copyOf(issues)));
                    }
                    result.add(new CatalogSource.Product(product.id(), product.code(), product.name(), product.category(),
                            product.registrationRequired(), product.dimensions(), List.copyOf(normalized), product.retailProductKind()));
                }
                return new Snapshot(Boolean.TRUE.equals(authoritative), List.copyOf(result), List.copyOf(unknown));
            }
            if (page.nextCursor().isBlank() || !seen.add(page.nextCursor()) || page.nextCursor().equals(cursor))
                throw new IllegalArgumentException("第 " + pageNumber + " 页游标重复");
            cursor = page.nextCursor();
        }
        throw new IllegalArgumentException("分页超过安全上限");
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
