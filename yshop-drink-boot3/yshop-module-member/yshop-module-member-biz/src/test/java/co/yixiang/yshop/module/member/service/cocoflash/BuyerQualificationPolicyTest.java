package co.yixiang.yshop.module.member.service.cocoflash;

import co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog;
import co.yixiang.yshop.framework.security.core.annotations.PreAuthenticated;
import co.yixiang.yshop.module.member.controller.admin.cocoflash.BuyerAdminController;
import co.yixiang.yshop.module.member.controller.app.cocoflash.BuyerAppController;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import java.lang.reflect.Method;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class BuyerQualificationPolicyTest {
    @Test void memberRoutesRequireMemberAuthenticationAndHideSensitiveLogs() {
        var routes = Arrays.stream(BuyerAppController.class.getDeclaredMethods()).filter(BuyerQualificationPolicyTest::route).toList();
        assertEquals(6, routes.size());
        for (Method method : routes) {
            assertNotNull(method.getAnnotation(PreAuthenticated.class), method.getName());
            var logging = method.getAnnotation(ApiAccessLog.class);
            assertNotNull(logging, method.getName());
            assertFalse(logging.enable(), method.getName());
        }
    }

    @Test void staffRoutesHaveDedicatedPermissionsAndHideSensitiveLogs() {
        var routes = Arrays.stream(BuyerAdminController.class.getDeclaredMethods()).filter(BuyerQualificationPolicyTest::route).toList();
        assertEquals(10, routes.size());
        for (Method method : routes) {
            var permission = method.getAnnotation(PreAuthorize.class);
            assertNotNull(permission, method.getName());
            assertTrue(permission.value().contains("member:qualification:"), method.getName());
            var logging = method.getAnnotation(ApiAccessLog.class);
            assertNotNull(logging, method.getName());
            assertFalse(logging.enable(), method.getName());
        }
    }
    private static boolean route(Method method) {
        return method.isAnnotationPresent(RequestMapping.class) || method.isAnnotationPresent(GetMapping.class)
                || method.isAnnotationPresent(PostMapping.class) || method.isAnnotationPresent(PutMapping.class);
    }
}
