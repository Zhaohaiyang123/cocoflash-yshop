package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static co.yixiang.yshop.module.product.service.cocoflash.CatalogPublicationRules.*;

class CatalogPublicationRulesTest {
    private final LocalDate today = LocalDate.of(2026, 12, 10);
    private final Registration valid = new Registration(true, "TEST", "local:test", today);

    @Test void completeSkuCanBePublishedOnCertificateExpiryDay() {
        assertTrue(blockingIssues(true, Map.of("power", "0"), List.of("power"), List.of(), 1, null, null, valid, today).isEmpty());
    }

    @Test void inactiveMissingSpecificationsAndPriceAreIndependentlyReported() {
        var issues = blockingIssues(false, Map.of("power", ""), List.of("power"), List.of(), null, null, null, valid, today);
        assertEquals(List.of("INACTIVE", "SPECIFICATION_INCOMPLETE", "PRICE_REQUIRED"),
                issues.stream().map(Issue::code).toList());
    }

    @Test void expiredCertificateAndSourceDefectBlockPublication() {
        var issues = blockingIssues(true, Map.of("pack", "one"), List.of("pack"),
                List.of(new Issue("DUPLICATE", "Duplicate combination")), 100, null, null,
                new Registration(true, "TEST", "local:test", today.minusDays(1)), today);
        assertEquals(List.of("DUPLICATE", "REGISTRATION_REQUIRED"), issues.stream().map(Issue::code).toList());
    }

    @Test void zeroRetailPriceBlocksPublication() {
        var issues = blockingIssues(true, Map.of("pack", "one"), List.of("pack"), List.of(), 0, null, null, valid, today);
        assertEquals(List.of("PRICE_REQUIRED"), issues.stream().map(Issue::code).toList());
    }

    @Test void anySingleEligibleTierAllowsPublication() {
        assertTrue(blockingIssues(true, Map.of("pack", "one"), List.of("pack"), List.of(), null, 100, null, valid, today).isEmpty());
        assertTrue(blockingIssues(true, Map.of("pack", "one"), List.of("pack"), List.of(), 100, null, null, valid, today).isEmpty());
    }

    @Test void certificateNotRequiredForNonMedicalProduct() {
        assertTrue(blockingIssues(true, Map.of("pack", "one"), List.of("pack"), List.of(), 100, null, null,
                new Registration(false, "", "", null), today).isEmpty());
    }
}
