package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogLegacyWebBoundaryTest {
    @Test void deniesCommerceControllerGroupsAndAllowsCatalogAndLogin() {
        assertTrue(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.order.controller.app.order.AppOrderController"));
        assertFalse(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.order.controller.app.cocoflash.OrdinaryAfterSaleController"));
        assertTrue(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.pay.controller.admin.MerchantController"));
        assertTrue(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.score.controller.app.order.AppScoreOrderController"));
        assertFalse(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.product.controller.app.cocoflash.CatalogAppController"));
        assertFalse(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.system.controller.admin.auth.AuthController"));
        assertFalse(CatalogLegacyWebBoundary.blockedController("co.yixiang.yshop.module.member.controller.app.auth.AppAuthController"));
        String legacy = "co.yixiang.yshop.module.product.controller.admin.storeproduct.StoreProductController";
        assertTrue(CatalogLegacyWebBoundary.blockedLegacyProduct(legacy,"onSale"));
        assertTrue(CatalogLegacyWebBoundary.blockedLegacyProduct(legacy,"deleteStoreProduct"));
        assertFalse(CatalogLegacyWebBoundary.blockedLegacyProduct(legacy,"getStoreProductPage"));
    }
    @org.junit.jupiter.api.Test
    void permitsTheAuthorizedQualificationReviewController() {
        org.junit.jupiter.api.Assertions.assertFalse(CatalogLegacyWebBoundary.blockedController(
                "co.yixiang.yshop.module.order.controller.admin.cocoflash.PaymentReviewController"));
    }
}
