package co.yixiang.yshop.module.product.service.cocoflash;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import java.util.List;

/** The explicitly configured local source produces no external requests. */
@Component
@ConditionalOnExpression("'${cocoflash.catalog.enabled:false}' == 'true' && '${cocoflash.catalog.source:synthetic}' == 'synthetic'")
public class LocalCatalogSource implements CatalogSource {
    private final java.nio.file.Path faultFile;
    public LocalCatalogSource(@org.springframework.beans.factory.annotation.Value("${cocoflash.catalog.source:synthetic}") String configured,
                              @org.springframework.beans.factory.annotation.Value("${cocoflash.catalog.fixture-control:}") String control,
                              org.springframework.core.env.Environment environment) {
        if (!"synthetic".equals(configured)) throw new IllegalStateException("Unsupported catalog source");
        if (control.isBlank()) {
            faultFile = null;
        } else {
            if (!java.util.Arrays.asList(environment.getActiveProfiles()).contains("cocoflash-source-fault"))
                throw new IllegalStateException("Fixture control requires its test profile");
            faultFile = java.nio.file.Path.of(control);
            if (!faultFile.isAbsolute()) throw new IllegalStateException("Fixture control path must be absolute");
        }
    }
    public String instance() { return "local-synthetic"; }
    public String scope() { return "local-all"; }

    public Page read(String cursor) {
        var all = SyntheticCatalogSource.readCompleteSnapshot();
        int start;
        if (cursor == null) start = 0;
        else if ("3".equals(cursor)) {
            if (faultFile != null) {
                try {
                    if ("FAIL_SECOND_PAGE".equals(java.nio.file.Files.readString(faultFile).trim()))
                        throw new IllegalStateException("Synthetic second page failure");
                } catch (java.io.IOException e) { throw new IllegalStateException("Synthetic fixture control unavailable"); }
            }
            start = 3;
        }
        else throw new IllegalArgumentException("Invalid source cursor");
        List<Product> products = all.subList(start, Math.min(start + 3, all.size())).stream()
                .map(p -> new Product(p.code(), p.code(), p.name(), p.category(), p.registrationRequired(),
                        p.dimensions().stream().map(d -> new Dimension(d.key(), d.name(), d.unit())).toList(),
                        p.skus().stream().map(s -> new Sku(s.code(), s.code(), s.barcode(), s.values(),
                                s.availableBoxes(), s.active(), s.issues())).toList(), p.retailProductKind())).toList();
        return new Page(instance(), scope(), cursor, start + 3 < all.size() ? "3" : null, true, products);
    }
}
