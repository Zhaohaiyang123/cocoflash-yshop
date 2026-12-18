package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.framework.common.exception.ServiceException;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Fail closed at the existing catalog mapper write boundary in catalog-only mode. */
@Intercepts(@Signature(type=Executor.class, method="update", args={MappedStatement.class, Object.class}))
@Component
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class LegacyCatalogWriteInterceptor implements Interceptor {
    private static final String BASE = "co.yixiang.yshop.module.product.dal.mysql.";
    static boolean isLegacyCatalogMapper(String id) {
        return id.startsWith(BASE + "storeproduct.StoreProductMapper.") ||
               id.startsWith(BASE + "storeproductattr.StoreProductAttrMapper.") ||
               id.startsWith(BASE + "storeproductattrvalue.StoreProductAttrValueMapper.") ||
               id.startsWith(BASE + "storeproductattrresult.StoreProductAttrResultMapper.");
    }
    @Override public Object intercept(Invocation invocation) throws Throwable {
        var statement = (MappedStatement)invocation.getArgs()[0];
        if (isLegacyCatalogMapper(statement.getId())) throw new ServiceException(403,"CocoFlash 模式禁止原版商品及库存写入");
        return invocation.proceed();
    }
}
