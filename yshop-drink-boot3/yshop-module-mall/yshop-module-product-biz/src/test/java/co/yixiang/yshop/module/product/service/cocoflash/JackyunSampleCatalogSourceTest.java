package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestReader;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class JackyunSampleCatalogSourceTest {
    private static JackyunTestReader.Sample sample(JackyunTestReader.Active parent,
                                                    JackyunTestReader.Active sku, Long boxes) {
        return new JackyunTestReader.Sample(11, 22, 33, "SYNTHETIC-SKU", "sample", "盒",
                parent, sku, boxes, null);
    }

    private static JackyunSampleCatalogSource source(JackyunTestReader.Sample sample) {
        return new JackyunSampleCatalogSource(() -> sample);
    }

    private static Set<String> codes(CatalogSource.Sku sku) {
        return sku.issues().stream().map(CatalogPublicationRules.Issue::code).collect(Collectors.toSet());
    }

    @Test
    void scopedSampleHasStableIdentitiesAndExplicitQuarantine() {
        var source = source(sample(JackyunTestReader.Active.UNKNOWN, JackyunTestReader.Active.ACTIVE, 25L));
        var page = source.read(null);
        assertEquals(JackyunSampleCatalogSource.INSTANCE, page.instance());
        assertEquals(JackyunSampleCatalogSource.SCOPE, page.scope());
        assertNull(page.cursor());
        assertNull(page.nextCursor());
        assertFalse(page.authoritative());
        var product = page.products().get(0);
        assertEquals("22", product.id());
        assertEquals(JackyunTestReader.GOODS, product.code());
        assertTrue(product.dimensions().isEmpty());
        assertEquals("", product.category());
        var sku = product.skus().get(0);
        assertEquals("33", sku.id());
        assertEquals("SYNTHETIC-SKU", sku.code());
        assertTrue(sku.values().isEmpty());
        assertEquals(25, sku.availableBoxes());
        assertTrue(sku.active());
        assertEquals(Set.of("PARENT_STATUS_UNCONFIRMED", "UNVERIFIED_SELLING_DIMENSIONS",
                "CLASSIFICATION_UNCONFIRMED"), codes(sku));
        var problems = CatalogPublicationRules.blockingIssues(sku.active(), sku.values(), java.util.List.of(), sku.issues(),
                8800, null, null, new CatalogPublicationRules.Registration(false, "", "", null),
                java.time.LocalDate.of(2026, 12, 10));
        assertFalse(problems.isEmpty());
        assertTrue(problems.stream().anyMatch(i -> i.code().equals("UNVERIFIED_SELLING_DIMENSIONS")));
        assertThrows(IllegalArgumentException.class, () -> source.read("unexpected"));
    }

    @Test
    void stockZeroUnknownAndOverflowRemainDistinct() {
        var zero = source(sample(JackyunTestReader.Active.UNKNOWN, JackyunTestReader.Active.ACTIVE, 0L))
                .read(null).products().get(0).skus().get(0);
        var unknown = source(sample(JackyunTestReader.Active.UNKNOWN, JackyunTestReader.Active.ACTIVE, null))
                .read(null).products().get(0).skus().get(0);
        var overflow = source(sample(JackyunTestReader.Active.UNKNOWN, JackyunTestReader.Active.ACTIVE, 2147483648L))
                .read(null).products().get(0).skus().get(0);
        assertEquals(0, zero.availableBoxes());
        assertNull(unknown.availableBoxes());
        assertNull(overflow.availableBoxes());
        assertTrue(codes(overflow).contains("STOCK_OUT_OF_RANGE"));
    }

    @Test
    void unknownSkuStatusFailsAndExplicitInactiveIsRetained() {
        var unknown = source(sample(JackyunTestReader.Active.UNKNOWN, JackyunTestReader.Active.UNKNOWN, 12L));
        assertEquals("测试货源规格状态未核实",
                assertThrows(IllegalStateException.class, () -> unknown.read(null)).getMessage());
        var inactive = source(sample(JackyunTestReader.Active.INACTIVE, JackyunTestReader.Active.INACTIVE, 12L))
                .read(null).products().get(0).skus().get(0);
        assertFalse(inactive.active());
        assertTrue(codes(inactive).contains("UNVERIFIED_SELLING_DIMENSIONS"));
    }

    @Test
    void readerFailureDoesNotExposeTransportDetails() {
        var source = new JackyunSampleCatalogSource(() -> { throw new IOException("sensitive transport details"); });
        assertEquals("测试货源读取失败", assertThrows(IllegalStateException.class, () -> source.read(null)).getMessage());
    }

    @Test
    void invalidEnvironmentIsRejectedAndAuthorizedShapeDoesNotCallNetworkAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> JackyunSampleCatalogSource.SourceConfiguration.configured(Map.of()));
        var environment = Map.of(
                "JACKYUN_TEST_APP_KEY", "synthetic-key",
                "JACKYUN_TEST_APP_SECRET", "synthetic-secret",
                "JACKYUN_TEST_CONFIRMED", "true",
                "JACKYUN_TEST_COMPANY_CODE", "0002",
                "JACKYUN_TEST_DEPARTMENT_CODE", "0001",
                "JACKYUN_API_GATEWAY", JackyunTestReader.GATEWAY);
        var configured = JackyunSampleCatalogSource.SourceConfiguration.configured(environment);
        assertEquals(JackyunSampleCatalogSource.INSTANCE, configured.instance());
        assertEquals(JackyunSampleCatalogSource.SCOPE, configured.scope());
    }

    @Test
    void sourceRequiresBothExplicitProfileAndSelection() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture",
                    Map.of("cocoflash.catalog.enabled", "true", "cocoflash.catalog.source", "jackyun-test-sample")));
            context.register(JackyunSampleCatalogSource.SourceConfiguration.class);
            context.refresh();
            assertTrue(context.getBeansOfType(CatalogSource.class).isEmpty());
        }
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles("jackyun-test-sample");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture",
                    Map.of("cocoflash.catalog.enabled", "true", "cocoflash.catalog.source", "synthetic")));
            context.register(JackyunSampleCatalogSource.SourceConfiguration.class);
            context.refresh();
            assertTrue(context.getBeansOfType(CatalogSource.class).isEmpty());
        }
    }
}
