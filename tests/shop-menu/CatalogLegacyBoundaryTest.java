package co.yixiang.yshop.module.product.service.cocoflash;

public class CatalogLegacyBoundaryTest {
    private static void check(boolean actual, boolean expected, String name) {
        if (actual != expected) throw new AssertionError(name + " expected " + expected);
    }
    public static void main(String[] args) throws Exception {
        Class<?> legacyStore = Class.forName("co.yixiang.yshop.module.store.controller.app.storeshop.AppStoreController");
        java.util.Set<String> mapped = new java.util.HashSet<>();
        for (java.lang.reflect.Method method : legacyStore.getDeclaredMethods()) {
            org.springframework.web.bind.annotation.GetMapping mapping = method.getAnnotation(org.springframework.web.bind.annotation.GetMapping.class);
            if (mapping == null) continue;
            java.util.Collections.addAll(mapped, mapping.value());
            check(CatalogLegacyWebBoundary.blockedController(method.getDeclaringClass().getName()), true, method.getName());
        }
        if (!mapped.equals(java.util.Set.of("/nearby", "/list", "/getShop"))) throw new AssertionError("unexpected store mappings: " + mapped);
        check(CatalogLegacyWebBoundary.class.getAnnotation(org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class).havingValue().equals("true"), true, "opt-in mode");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.shop.controller.app.ad.AppAdController"), false, "customer homepage ads");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.shop.controller.app.service.AppServiceController"), false, "customer support");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.member.controller.app.address.AppUserAddressController"), false, "addresses");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.order.controller.app.cocoflash.CheckoutAppController"), false, "checkout");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.order.controller.admin.cocoflash.StoreAfterSaleController"), false, "store after-sales");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.order.controller.admin.order.StoreOrderController"), true, "upstream orders");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.store.controller.admin.storeshop.StoreShopController"), true, "legacy shops");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.coupon.controller.admin.coupon.CouponController"), true, "coupons");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.member.controller.admin.userbill.UserBillController"), true, "personal bills");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.express.controller.admin.express.ExpressController"), true, "dispatch");
        check(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.product.controller.admin.cocoflash.StorePublicAdminController"), false, "store publication");
        String legacy = "co.yixiang.yshop.module.product.controller.admin.storeproduct.StoreProductController";
        check(CatalogLegacyWebBoundary.blockedLegacyProduct(legacy, "onSale"), true, "legacy write");
        check(CatalogLegacyWebBoundary.blockedLegacyProduct(legacy, "getStoreProductPage"), false, "legacy read");
        System.out.println("CatalogLegacyBoundaryTest: PASS");
    }
}
