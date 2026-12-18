package co.yixiang.yshop.module.product.service.cocoflash;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Publication checks for a source-confirmed SKU. Inventory is a display snapshot. */
public final class CatalogPublicationRules {
    private CatalogPublicationRules() {}

    public record Registration(boolean required, String number, String documentUrl, LocalDate validUntil) {}
    public record Issue(String code, String message) {}

    public static List<Issue> blockingIssues(boolean active, Map<String, String> values,
                                             List<String> dimensionKeys, List<Issue> sourceIssues,
                                             Integer retailFen, Integer storeFen, Integer wholesaleFen, Registration registration,
                                             LocalDate today) {
        List<Issue> issues = new ArrayList<>();
        if (!active) issues.add(new Issue("INACTIVE", "该规格已停用"));
        if (values == null || dimensionKeys == null || dimensionKeys.isEmpty()
                || dimensionKeys.stream().anyMatch(k -> k == null || k.isBlank()
                    || values.get(k) == null || values.get(k).isBlank())
                || values.size() != dimensionKeys.size()) {
            issues.add(new Issue("SPECIFICATION_INCOMPLETE", "规格信息不完整"));
        }
        if (sourceIssues != null) issues.addAll(sourceIssues);
        if (!positive(retailFen) && !positive(storeFen) && !positive(wholesaleFen)) {
            issues.add(new Issue("PRICE_REQUIRED", "至少填写一种大于零的身份价格"));
        }
        if (registration == null || (registration.required()
                && (blank(registration.number()) || blank(registration.documentUrl())
                    || registration.validUntil() == null || registration.validUntil().isBefore(today)))) {
            issues.add(new Issue("REGISTRATION_REQUIRED", "请填写有效的注册证信息"));
        }
        return List.copyOf(issues);
    }

    private static boolean positive(Integer value) { return value != null && value > 0; }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
