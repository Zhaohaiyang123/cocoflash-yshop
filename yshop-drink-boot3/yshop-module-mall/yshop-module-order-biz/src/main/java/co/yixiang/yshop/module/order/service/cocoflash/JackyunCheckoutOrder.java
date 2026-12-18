package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient;
import co.yixiang.yshop.module.product.service.cocoflash.JackyunSampleCatalogSource;
import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Maps a committed purchase to the fixed, non-deliverable test-company sale. */
public final class JackyunCheckoutOrder {
    private JackyunCheckoutOrder() { }

    public static JackyunSaleClient.Order from(PurchaseOrderStore.OrderView purchase) {
        if (purchase == null || purchase.snapshot() == null || purchase.lines() == null
                || purchase.snapshot().lines() == null || purchase.snapshot().freightFen() == null
                || purchase.snapshot().totalFen() == null || !purchase.snapshot().canSubmit() || purchase.snapshot().missingBoxes() != 0
                || !Set.of("RETAIL","STORE","WHOLESALE").contains(purchase.snapshot().role())
                || purchase.lines().size() != purchase.snapshot().lines().size())
            throw new IllegalArgumentException("PURCHASE_INCOMPLETE");
        var snapshot = purchase.snapshot();
        List<JackyunSaleClient.Line> lines = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        long boxes = 0;
        for (var line : purchase.lines()) {
            if (line == null || !seen.add(line.skuId()) || line.unitFen() == null || line.lineFen() == null || !line.buyable() || line.boxes() <= 0
                    || !JackyunSampleCatalogSource.INSTANCE.equals(line.erpInstance()))
                throw new IllegalArgumentException("PURCHASE_LINE_SCOPE");
            boxes = Math.addExact(boxes,line.boxes());
            if (line.lineFen() != Math.multiplyExact((long)line.boxes(),line.unitFen().longValue())) throw new IllegalArgumentException("PURCHASE_LINE_AMOUNT");
            var original = snapshot.lines().stream().filter(x -> x.skuId() == line.skuId()).toList();
            if (original.size() != 1 || !java.util.Objects.equals(original.get(0).erpInstance(), line.erpInstance())
                    || !java.util.Objects.equals(original.get(0).erpSkuId(), line.erpSkuId())
                    || original.get(0).boxes() != line.boxes() || !java.util.Objects.equals(original.get(0).unitFen(), line.unitFen()))
                throw new IllegalArgumentException("PURCHASE_LINE_MISMATCH");
            var article = JackyunTestManifest.articles().stream().filter(a -> a.skuId().equals(line.erpSkuId())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("PURCHASE_SKU_SCOPE"));
            lines.add(new JackyunSaleClient.Line(line.lineId(), article.goodsId(), article.skuId(), article.goodsCode(),
                    article.barcode(), article.specification(), "盒", line.boxes(), line.unitFen()));
        }
        if (boxes != snapshot.boxes()) throw new IllegalArgumentException("PURCHASE_BOXES_MISMATCH");
        var order = new JackyunSaleClient.Order(purchase.orderNo(), "2625123664451371264", "可可闪电0002流程联调",
                "2625123451488633856", "CFTEST-" + purchase.orderNo(), "内部测试", "内部样品勿承运",
                "00000000000", "内部测试地址，禁止配送", 6, snapshot.freightFen(), lines);
        if (order.goodsFen() != snapshot.goodsFen() || order.totalFen() != snapshot.totalFen())
            throw new IllegalArgumentException("PURCHASE_AMOUNT_MISMATCH");
        return order;
    }
}
