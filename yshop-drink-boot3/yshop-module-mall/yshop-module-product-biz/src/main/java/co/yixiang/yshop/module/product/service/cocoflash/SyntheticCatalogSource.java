package co.yixiang.yshop.module.product.service.cocoflash;

import java.util.List;
import java.util.Map;

/** Synthetic source for the local catalog evaluation; it makes no vendor requests. */
public final class SyntheticCatalogSource {
    private SyntheticCatalogSource() {}

    public record Dimension(String key, String name, String unit) {}
    public record Sku(String code, String barcode, Map<String, String> values, Integer availableBoxes,
                      boolean active, List<CatalogPublicationRules.Issue> issues) {}
    public record Product(String code, String name, String category, boolean registrationRequired,
                          List<Dimension> dimensions, List<Sku> skus, String retailProductKind) {
        public Product(String code,String name,String category,boolean registrationRequired,List<Dimension> dimensions,List<Sku> skus) {
            this(code,name,category,registrationRequired,dimensions,skus,"UNKNOWN");
        }
    }

    public static List<Product> readCompleteSnapshot() {
        var diameter = new Dimension("diameter", "镜片直径", "mm");
        var color = new Dimension("color", "花色", "");
        var power = new Dimension("power", "度数", "度");
        var period = new Dimension("period", "抛期", "");
        var packageSize = new Dimension("package", "包装", "");
        return List.of(
            new Product("TEST-A", "云柔日抛", "日抛", true, List.of(diameter, color, power, period), List.of(
                sku("TEST-A01", Map.of("diameter", "14.2", "color", "棕色", "power", "0", "period", "日抛"), 12),
                sku("TEST-A02", Map.of("diameter", "14.2", "color", "棕色", "power", "200", "period", "日抛"), 0),
                sku("TEST-A03", Map.of("diameter", "14.5", "color", "灰色", "power", "0", "period", "日抛"), null)), "SEALED_LENS"),
            new Product("TEST-B", "微光彩片", "月抛", true, List.of(diameter, color, period), List.of(
                sku("TEST-B01", Map.of("diameter", "14.0", "color", "茶色", "period", "月抛"), 8),
                new Sku("TEST-B03", "", Map.of("diameter", "14.0", "color", "蓝色", "period", "月抛"), 3, true,
                    List.of(new CatalogPublicationRules.Issue("PACKAGING_MISSING", "缺少包装资料"))),
                sku("TEST-B02", Map.of("diameter", "14.0", "color", "灰色", "period", "月抛"), 4),
                new Sku("TEST-B04", "", Map.of("diameter", "14.0", "color", "紫色", "period", "月抛"), 5, false, List.of())), "SEALED_LENS"),
            new Product("TEST-C", "随行护理盒", "配件", false, List.of(packageSize), List.of(
                sku("TEST-C01", Map.of("package", "单个装"), 16)), "ACCESSORY"),
            new Product("TEST-D", "待完善示例", "日抛", true, List.of(diameter, color, power, period), List.of(
                sku("TEST-D01", Map.of("diameter", "14.2", "color", "棕色", "power", "", "period", "日抛"), null)), "SEALED_LENS"),
            new Product("TEST-E", "重复规格示例", "日抛", true, List.of(diameter, color), List.of(
                new Sku("TEST-E01", "", Map.of("diameter", "14.2", "color", "灰色"), 2, true, List.of()),
                new Sku("TEST-E02", "", Map.of("diameter", "14.2", "color", "灰色"), 2, true, List.of())), "SEALED_LENS"),
            new Product("TEST-F", "未拆分规格示例", "日抛", true, List.of(diameter, color), List.of(
                new Sku("TEST-F01", "", Map.of("diameter", "14.2 灰色", "color", ""), 2, true, List.of(new CatalogPublicationRules.Issue("UNPARSED_SPECIFICATION", "规格尚未拆分，请核对")))), "SEALED_LENS")
        );
    }

    private static Sku sku(String code, Map<String, String> values, Integer availableBoxes) {
        return new Sku(code, code.equals("TEST-C01") ? "6900000000011" : "", values, availableBoxes, true, List.of());
    }
}
