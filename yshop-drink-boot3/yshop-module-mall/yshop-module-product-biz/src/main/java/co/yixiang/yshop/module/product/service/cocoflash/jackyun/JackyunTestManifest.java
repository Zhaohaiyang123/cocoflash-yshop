package co.yixiang.yshop.module.product.service.cocoflash.jackyun;

import java.util.List;

/** Independently observed synthetic test-company articles, never a general catalog. */
public final class JackyunTestManifest {
    public record Article(String goodsCode, String goodsId, String skuId, String skuCode, String barcode, String specification) {
        public Article {
            if (goodsCode == null || goodsCode.isBlank() || goodsId == null || !goodsId.matches("[1-9][0-9]{0,18}")
                    || skuId == null || !skuId.matches("[1-9][0-9]{0,18}") || skuCode == null || skuCode.isBlank()
                    || barcode == null || barcode.isBlank() || specification == null || specification.isBlank()) throw new IllegalArgumentException("MANIFEST_INVALID");
        }
    }
    private static final List<Article> ARTICLES = List.of(
        new Article("CFH5G261127AE47", "2622093239546479488", "2622093239546479489", "CFH5G261127AE47S", "CFH5B261127AE47SKU", "接口测试规格"),
        new Article("CFH5NG261202A", "2625770019719971840", "2625770019728360448", "CFH5NG261202A01", "CFH5NG261202AB1", "米白色 2只/盒"),
        new Article("CFMT261207A", "2629054047417533952", "2629054047417533953", "CFMT261207A01", "CFMT261207AB", "12 月 7 日分包 A 盒"),
        new Article("CFMT261207B", "2629054047417533954", "2629054047417533955", "CFMT261207B01", "CFMT261207BB", "12 月 7 日分包 B 盒"),
        new Article("CFMT261207D", "2629076637729162752", "2629076637729162753", "CFMT261207D01", "CFMT261207DB", "12 月 7 日分包接续 D 盒"),
        new Article("CFMT261207E", "2629076637729162754", "2629076637729162755", "CFMT261207E01", "CFMT261207EB", "12 月 7 日分包接续 E 盒"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826081146369", "CFLENS261216AS01", "CFLENS261216AB01", "雾茶棕 0度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826081146371", "CFLENS261216AS02", "CFLENS261216AB02", "雾茶棕 100度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534976", "CFLENS261216AS03", "CFLENS261216AB03", "雾茶棕 125度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534978", "CFLENS261216AS04", "CFLENS261216AB04", "雾茶棕 150度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534980", "CFLENS261216AS05", "CFLENS261216AB05", "雾茶棕 200度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534982", "CFLENS261216AS06", "CFLENS261216AB06", "星河灰 0度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534984", "CFLENS261216AS07", "CFLENS261216AB07", "星河灰 100度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534986", "CFLENS261216AS08", "CFLENS261216AB08", "星河灰 125度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534988", "CFLENS261216AS09", "CFLENS261216AB09", "星河灰 150度"),
        new Article("CFLENS261216A", "2635585826081146368", "2635585826089534990", "CFLENS261216AS10", "CFLENS261216AB10", "星河灰 200度"));
    private JackyunTestManifest() {}
    public static List<Article> articles() { return ARTICLES; }
    public static boolean permits(String goods, String spec, String barcode) {
        return ARTICLES.stream().anyMatch(a -> a.goodsCode().equals(goods) && a.specification().equals(spec) && a.barcode().equals(barcode));
    }
}
