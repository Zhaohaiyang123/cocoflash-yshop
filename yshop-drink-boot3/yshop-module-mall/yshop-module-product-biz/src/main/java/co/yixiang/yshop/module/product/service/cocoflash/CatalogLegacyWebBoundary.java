package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.common.util.servlet.ServletUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** All restaurant commerce controllers are unavailable in catalog-only mode. */
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogLegacyWebBoundary implements WebMvcConfigurer {
    static boolean blockedController(String className) {
        return className.equals("co.yixiang.yshop.module.store.controller.app.storeshop.AppStoreController") ||
               className.startsWith("co.yixiang.yshop.module.store.controller.admin.storeshop.") ||
               className.startsWith("co.yixiang.yshop.module.express.controller.admin.") ||
               className.startsWith("co.yixiang.yshop.module.coupon.controller.") ||
               className.startsWith("co.yixiang.yshop.module.member.controller.admin.userbill.") ||
               className.startsWith("co.yixiang.yshop.module.shop.controller.admin.service.") ||
               className.startsWith("co.yixiang.yshop.module.shop.controller.admin.shopads.") ||
               className.startsWith("co.yixiang.yshop.module.product.controller.admin.storeproductrule.") ||
               className.startsWith("co.yixiang.yshop.module.product.controller.admin.storeproductreply.") ||
               (className.startsWith("co.yixiang.yshop.module.product.controller.app.") && !className.startsWith("co.yixiang.yshop.module.product.controller.app.cocoflash.")) ||
               (className.startsWith("co.yixiang.yshop.module.order.controller.") &&
                !className.equals("co.yixiang.yshop.module.order.controller.app.cocoflash.CheckoutAppController") &&
                !className.equals("co.yixiang.yshop.module.order.controller.admin.cocoflash.PaymentReviewController") &&
                !className.equals("co.yixiang.yshop.module.order.controller.admin.cocoflash.ShipmentAdminController") &&
                !className.equals("co.yixiang.yshop.module.order.controller.admin.cocoflash.TransactionDeskController") &&
                !className.equals("co.yixiang.yshop.module.order.controller.admin.cocoflash.StoreAfterSaleController") &&
                !className.equals("co.yixiang.yshop.module.order.controller.app.cocoflash.PurchaseOrderAppController") &&
                !className.equals("co.yixiang.yshop.module.order.controller.app.cocoflash.OrdinaryAfterSaleController") &&
                !className.equals("co.yixiang.yshop.module.order.controller.admin.cocoflash.CheckoutRuleAdminController")) ||
               className.startsWith("co.yixiang.yshop.module.pay.controller.") ||
               className.startsWith("co.yixiang.yshop.module.score.controller.");
    }
    static boolean blockedLegacyProduct(String className, String methodName) {
        String prefix = "co.yixiang.yshop.module.product.controller.admin.";
        if (className.startsWith(prefix + "storeproductattr.") || className.startsWith(prefix + "storeproductattrvalue.") ||
            className.startsWith(prefix + "storeproductattrresult.")) return true;
        if (!className.equals(prefix + "storeproduct.StoreProductController")) return false;
        return !java.util.Set.of("getStoreProduct", "getStoreProductList", "getStoreProductPage", "exportStoreProductExcel", "info").contains(methodName);
    }
    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (handler instanceof HandlerMethod method && (blockedController(method.getBeanType().getName()) || blockedLegacyProduct(method.getBeanType().getName(), method.getMethod().getName()))) {
                    ServletUtils.writeJSON(response, CommonResult.error(403, "商品演示模式暂不支持原版订单、支付、积分或商品写入操作"));
                    return false;
                }
                return true;
            }
        });
    }
}
