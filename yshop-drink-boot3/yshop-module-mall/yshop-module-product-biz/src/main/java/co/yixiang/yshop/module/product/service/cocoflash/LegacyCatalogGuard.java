package co.yixiang.yshop.module.product.service.cocoflash;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.util.Locale;

/** The local evaluation has no legacy food ordering or legacy catalog writes. */
@Aspect
@Component
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class LegacyCatalogGuard {
    @Around("execution(* co.yixiang.yshop.module.product.dal.mysql.storeproduct.StoreProductMapper.*(..)) || " +
            "execution(* co.yixiang.yshop.module.product.dal.mysql.storeproductattrvalue.StoreProductAttrValueMapper.*(..)) || " +
            "execution(* co.yixiang.yshop.module.product.dal.mysql.storeproductattr.StoreProductAttrMapper.*(..)) || " +
            "execution(* co.yixiang.yshop.module.product.dal.mysql.storeproductattrresult.StoreProductAttrResultMapper.*(..)) || " +
            "execution(* co.yixiang.yshop.module.product.service.storeproduct..*.*(..)) || " +
            "execution(* co.yixiang.yshop.module.product.service.storeproductattr..*.*(..)) || " +
            "execution(* co.yixiang.yshop.module.product.service.storeproductattrvalue..*.*(..)) || " +
            "execution(* co.yixiang.yshop.module.product.service.storeproductattrresult..*.*(..))")
    public Object protectLegacyCatalog(ProceedingJoinPoint call) throws Throwable {
        String name = call.getSignature().getName().toLowerCase(Locale.ROOT);
        if (name.startsWith("create") || name.startsWith("insert") || name.startsWith("update") ||
            name.startsWith("delete") || name.startsWith("remove") || name.startsWith("save") ||
            name.startsWith("dec") || name.startsWith("inc") || name.equals("onsale") ||
            name.contains("stock") && !name.startsWith("get")) {
            throw new co.yixiang.yshop.framework.common.exception.ServiceException(403, "CocoFlash 模式禁止原版商品及库存写入");
        }
        return call.proceed();
    }

    @Around("execution(* co.yixiang.yshop.module.order.service.storeorder.AppStoreOrderServiceImpl.createOrder(..)) || " +
            "execution(* co.yixiang.yshop.module.order.service.storeorder.AppStoreOrderServiceImpl.pay(..)) || " +
            "execution(* co.yixiang.yshop.module.order.service.storeorder.AppStoreOrderServiceImpl.yuePay(..)) || " +
            "execution(* co.yixiang.yshop.module.order.service.storeorder.AppStoreOrderServiceImpl.deStockIncSale(..)) || " +
            "execution(* co.yixiang.yshop.module.order.service.storeorder.StoreOrderServiceImpl.createStoreOrder(..)) || " +
            "execution(* co.yixiang.yshop.module.order.service.storeorder.StoreOrderServiceImpl.payStoreOrder(..))")
    public Object protectLegacyOrder(ProceedingJoinPoint call) {
        throw new co.yixiang.yshop.framework.common.exception.ServiceException(403, "CocoFlash 模式暂不支持原版餐饮下单或支付");
    }
}
