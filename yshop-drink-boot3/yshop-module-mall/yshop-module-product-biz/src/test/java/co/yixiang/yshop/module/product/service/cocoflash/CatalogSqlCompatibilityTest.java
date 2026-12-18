package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogSqlCompatibilityTest {
    @Test void updatesParseWithYshopDataPermissionParser() {
        for (var method : CatalogMapper.class.getMethods()) {
            var update = method.getAnnotation(Update.class);
            if (update == null) continue;
            String sql = String.join(" ", update.value()).replaceAll("#\\{[^}]+}", "?");
            assertDoesNotThrow(() -> CCJSqlParserUtil.parse(sql), () -> method.getName() + ": " + sql);
        }
    }
}
