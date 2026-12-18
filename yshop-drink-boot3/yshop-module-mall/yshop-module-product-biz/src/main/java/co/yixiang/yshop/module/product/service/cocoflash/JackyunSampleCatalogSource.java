package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestReader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The single approved test item is kept as a draft until its source facts are verified. */
public final class JackyunSampleCatalogSource implements CatalogSource {
    public static final String INSTANCE = "jackyun-test-company-0002";
    public static final String SCOPE = "warehouse-CF0002W261201-goods-CFH5G261127AE47";

    @FunctionalInterface
    public interface SampleReader {
        JackyunTestReader.Sample read() throws IOException;
    }

    private final SampleReader reader;

    public JackyunSampleCatalogSource(SampleReader reader) {
        this.reader = java.util.Objects.requireNonNull(reader);
    }

    @Override
    public String instance() {
        return INSTANCE;
    }

    @Override
    public String scope() {
        return SCOPE;
    }

    @Override
    public Page read(String cursor) {
        if (cursor != null) {
            throw new IllegalArgumentException("测试货源游标不正确");
        }
        final JackyunTestReader.Sample sample;
        try {
            sample = reader.read();
        } catch (IOException e) {
            throw new IllegalStateException("测试货源读取失败");
        }
        if (sample == null || sample.goodsId() <= 0 || sample.skuId() <= 0
                || sample.skuCode() == null || sample.skuCode().isBlank()
                || !"盒".equals(sample.unitName())) {
            throw new IllegalStateException("测试货源身份未核实");
        }
        if (sample.skuStatus() == JackyunTestReader.Active.UNKNOWN || sample.skuStatus() == null
                || sample.active() == null) {
            throw new IllegalStateException("测试货源规格状态未核实");
        }
        var issues = new ArrayList<CatalogPublicationRules.Issue>();
        if (sample.active() == JackyunTestReader.Active.UNKNOWN) {
            issues.add(new CatalogPublicationRules.Issue("PARENT_STATUS_UNCONFIRMED", "货品启用状态待核实"));
        }
        issues.add(new CatalogPublicationRules.Issue("UNVERIFIED_SELLING_DIMENSIONS", "销售规格待核实"));
        issues.add(new CatalogPublicationRules.Issue("CLASSIFICATION_UNCONFIRMED", "商品分类和资质要求待核实"));
        Long boxes = sample.availableBoxes();
        Integer stock = null;
        if (boxes != null && boxes >= 0 && boxes <= Integer.MAX_VALUE) {
            stock = boxes.intValue();
        } else if (boxes != null) {
            issues.add(new CatalogPublicationRules.Issue("STOCK_OUT_OF_RANGE", "库存数量待核实"));
        }
        boolean active = sample.skuStatus() == JackyunTestReader.Active.ACTIVE
                && sample.active() != JackyunTestReader.Active.INACTIVE;
        var sku = new Sku(Long.toString(sample.skuId()), sample.skuCode(), "", Map.of(), stock, active, List.copyOf(issues));
        var product = new Product(Long.toString(sample.goodsId()), JackyunTestReader.GOODS, JackyunTestReader.GOODS,
                "", false, List.of(), List.of(sku));
        return new Page(instance(), scope(), null, null, false, List.of(product));
    }

    @Configuration(proxyBeanMethods = false)
    @Profile("jackyun-test-sample")
    @ConditionalOnExpression("'${cocoflash.catalog.enabled:false}' == 'true' && '${cocoflash.catalog.source:synthetic}' == 'jackyun-test-sample'")
    static class SourceConfiguration {
        @Bean
        CatalogSource jackyunSampleSource() {
            // Validate the approved scope and credentials before starting the explicit test profile.
            return configured(System.getenv());
        }

        static CatalogSource configured(Map<String, String> environment) {
            JackyunTestReader.fromEnvironment(environment);
            var configuration = Map.of(
                    "JACKYUN_TEST_APP_KEY", environment.get("JACKYUN_TEST_APP_KEY"),
                    "JACKYUN_TEST_APP_SECRET", environment.get("JACKYUN_TEST_APP_SECRET"),
                    "JACKYUN_TEST_CONFIRMED", environment.get("JACKYUN_TEST_CONFIRMED"),
                    "JACKYUN_TEST_COMPANY_CODE", environment.get("JACKYUN_TEST_COMPANY_CODE"),
                    "JACKYUN_TEST_DEPARTMENT_CODE", environment.get("JACKYUN_TEST_DEPARTMENT_CODE"),
                    "JACKYUN_API_GATEWAY", environment.get("JACKYUN_API_GATEWAY"));
            return new JackyunSampleCatalogSource(
                    () -> JackyunTestReader.fromEnvironment(configuration).readSample());
        }
    }
}
