import cn.binarywang.wx.miniapp.api.impl.BaseWxMaServiceImpl;
import cn.binarywang.wx.miniapp.api.impl.WxMaServiceImpl;
import cn.binarywang.wx.miniapp.config.impl.WxMaDefaultConfigImpl;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog;
import co.yixiang.yshop.framework.apilog.core.interceptor.ApiAccessLogInterceptor;
import co.yixiang.yshop.framework.tenant.core.context.TenantContextHolder;
import co.yixiang.yshop.framework.web.core.handler.GlobalExceptionHandler;
import co.yixiang.yshop.module.member.controller.app.auth.AppAuthController;
import co.yixiang.yshop.module.member.controller.app.auth.vo.AppAuthLoginReqVO;
import co.yixiang.yshop.module.member.controller.app.auth.vo.AppAuthSmsLoginReqVO;
import co.yixiang.yshop.module.member.controller.app.auth.vo.AppAuthWeixinMiniAppLoginReqVO;
import co.yixiang.yshop.module.member.controller.app.social.AppSocialUserController;
import co.yixiang.yshop.module.member.service.auth.MemberAuthServiceImpl;
import co.yixiang.yshop.module.member.service.cocoflash.WechatAccountService;
import co.yixiang.yshop.module.member.service.user.MemberUserServiceImpl;
import jakarta.servlet.http.HttpServletRequest;
import me.chanjar.weixin.common.enums.WxType;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.common.util.http.RequestExecutor;
import me.chanjar.weixin.common.util.http.ResponseHandler;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.method.HandlerMethod;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

public class IndependentWeb {
    private static final String LOGIN_MARKER = "STUB_LOGIN_MARKER_A";
    private static final String PHONE_MARKER = "STUB_PHONE_MARKER_B";
    private static final String URL_MARKER = "STUB_URL_MARKER_C";
    private static final String OPEN_MARKER = "STUB_OPEN_MARKER_D";
    private static final String SESSION_MARKER = "STUB_SESSION_MARKER_E";
    private static int pass;
    private static int fail;
    private static void expect(String name, boolean condition) {
        if (condition) pass++; else fail++;
        System.out.println((condition ? "PASS " : "FAIL ") + name);
    }
    private static void field(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
    private static AccessDeniedException denied(Runnable action) {
        try { action.run(); }
        catch (AccessDeniedException expected) { return expected; }
        throw new AssertionError("synthetic denial did not happen");
    }
    private static final class OfflineSdk extends WxMaServiceImpl {
        boolean failLogin;
        boolean failPhone;
        String stubWatermarkApp = "stub-application";
        String watermarkShape = "normal";
        int requests;

        @Override
        public Object execute(RequestExecutor unusedTransport, String url, Object data) throws WxErrorException {
            boolean login = url.endsWith("/jscode2session");
            return super.execute(new RequestExecutor<Object,Object>() {
                @Override
                public Object execute(String finalUrl, Object payload, WxType type) throws IOException {
                    requests++;
                    if (login ? failLogin : failPhone) throw new IOException("synthetic transport denial");
                    if (!login && watermarkShape.equals("missing")) return "{\"errcode\":0,\"phone_info\":{\"purePhoneNumber\":\"13000001001\"}}";
                    if (!login && watermarkShape.equals("malformed")) return "{\"errcode\":0,\"phone_info\":{\"purePhoneNumber\":\"13000001001\",\"watermark\":[]}}";
                    if (!login) return "{\"errcode\":0,\"phone_info\":{\"purePhoneNumber\":\"13000001001\",\"watermark\":{\"appid\":\"" + stubWatermarkApp + "\"}}}";
                    return ("{\"openid\":\"" + OPEN_MARKER + "\",\"session_key\":\"" + SESSION_MARKER + "\"}");
                }
                @Override
                public void execute(String finalUrl, Object payload, ResponseHandler<Object> handler, WxType type) {
                    throw new AssertionError("unexpected synthetic streaming request");
                }
            }, url, data);
        }
    }
    private static boolean contains(ListAppender<ILoggingEvent> appender, Level level, String marker) {
        return appender.list.stream().anyMatch(event -> event.getLevel().equals(level) && event.getFormattedMessage().contains(marker));
    }
    public static void main(String[] args) throws Exception {
        String productLogging = java.nio.file.Files.readString(java.nio.file.Path.of("yshop-drink-boot3/yshop-server/src/main/resources/logback-spring.xml"));
        expect("product logging enables actual console and async appenders", productLogging.contains("<appender-ref ref=\"STDOUT\"/>") && productLogging.contains("<appender-ref ref=\"ASYNC\"/>") && productLogging.contains("<root level=\"INFO\">"));
        var configured = new WxMaDefaultConfigImpl();
        configured.setAppid("stub-application");
        configured.setSecret("stubplaceholder");
        configured.setApiHostUrl("https://invalid.example");
        configured.updateAccessToken(URL_MARKER,3600);
        var sdk = new OfflineSdk();
        sdk.setWxMaConfig(configured);
        var auth = new MemberAuthServiceImpl();
        field(auth,"cocoEnabled",true);
        field(auth,"wxMaService",sdk);
        field(auth,"wechatAccounts",new WechatAccountService(null,null,7));
        TenantContextHolder.setTenantId(7L);
        var codes = new AppAuthWeixinMiniAppLoginReqVO(PHONE_MARKER,LOGIN_MARKER);

        var log = (Logger) LoggerFactory.getLogger(BaseWxMaServiceImpl.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        log.setAdditive(false);
        log.setLevel(Level.WARN);
        log.addAppender(appender);
        try {
            sdk.failLogin = true;
            var failedLogin = denied(() -> auth.weixinMiniAppLogin(codes));
            expect("provider failure returns safe retry exception", failedLogin.getMessage().contains("请重试") && failedLogin.getCause() == null);
            expect("SDK WARN omits login placeholder", !contains(appender,Level.WARN,LOGIN_MARKER));
            expect("SDK WARN omits URL placeholder", !contains(appender,Level.WARN,URL_MARKER));
            expect("logging check detects a deliberately planted placeholder", !contains(appender,Level.WARN,"STUB_PLANTED_SENTINEL"));
            log.warn("STUB_PLANTED_SENTINEL");
            expect("planted placeholder appears in capture", contains(appender,Level.WARN,"STUB_PLANTED_SENTINEL"));

            sdk.failLogin = false;
            sdk.failPhone = true;
            log.setLevel(Level.DEBUG);
            denied(() -> auth.weixinMiniAppLogin(codes));
            expect("SDK WARN omits phone placeholder", !contains(appender,Level.WARN,PHONE_MARKER));
            expect("SDK DEBUG omits identity placeholder", !contains(appender,Level.DEBUG,OPEN_MARKER));
            expect("SDK DEBUG omits session placeholder", !contains(appender,Level.DEBUG,SESSION_MARKER));
            expect("actual SDK dispatch reached offline executor exactly three times", sdk.requests == 3);
        } finally { log.detachAppender(appender); appender.stop(); }

        sdk.failPhone = false;
        log.setLevel(Level.OFF);
        var bindCalls = new java.util.concurrent.atomic.AtomicInteger();
        field(auth,"wechatAccounts",new WechatAccountService(null,null,7) {
            @Override public co.yixiang.yshop.module.member.dal.dataobject.user.MemberUserDO bind(String identity,String phone,String ip) {
                bindCalls.incrementAndGet();
                throw new AccessDeniedException("synthetic bind interception");
            }
        });
        denied(() -> auth.weixinMiniAppLogin(codes));
        expect("same-app provider response reaches binding", bindCalls.get() == 1);
        sdk.stubWatermarkApp = "stub-different-application";
        denied(() -> auth.weixinMiniAppLogin(codes));
        expect("wrong-app watermark is denied before account binding", bindCalls.get() == 1);

        var requestAttributes = new HashMap<String,Object>();
        var request = (HttpServletRequest) Proxy.newProxyInstance(IndependentWeb.class.getClassLoader(),new Class<?>[]{HttpServletRequest.class},(proxy, method, callArgs) -> switch (method.getName()) {
            case "getAttribute" -> requestAttributes.get(callArgs[0]);
            case "getRequestURL" -> new StringBuffer("http://localhost/app-api/member/auth/weixin-mini-app-login");
            case "getRequestURI" -> "/app-api/member/auth/weixin-mini-app-login";
            default -> null;
        });
        var exceptionHandler = new GlobalExceptionHandler("synthetic",null);
        var controller = new AppAuthController();
        field(controller,"cocoEnabled",true);
        field(controller,"authService", Proxy.newProxyInstance(IndependentWeb.class.getClassLoader(), new Class<?>[]{co.yixiang.yshop.module.member.service.auth.MemberAuthService.class}, (p,m,a) -> { throw new AccessDeniedException("sensitive synthetic exception"); }));
        var outcome = controller.weixinMiniAppLogin(codes);
        expect("HTTP-facing denial uses project code 403", outcome.getCode() == 403);
        expect("HTTP-facing denial preserves staff-action guidance", outcome.getMsg().contains("联系工作人员") && !outcome.getMsg().contains("sensitive"));
        var generic = exceptionHandler.accessDeniedExceptionHandler(request,new AccessDeniedException("sensitive synthetic exception"));
        expect("unrelated handler remains generic", !generic.getMsg().contains("sensitive"));
        sdk.stubWatermarkApp = "";
        denied(() -> auth.weixinMiniAppLogin(codes));
        expect("blank watermark denied before binding", bindCalls.get() == 1);
        sdk.watermarkShape = "missing";
        denied(() -> auth.weixinMiniAppLogin(codes));
        expect("missing watermark denied before binding", bindCalls.get() == 1);
        sdk.watermarkShape = "malformed";
        denied(() -> auth.weixinMiniAppLogin(codes));
        expect("malformed watermark denied before binding", bindCalls.get() == 1);

        var authEndpoint = AppAuthController.class.getMethod("weixinMiniAppLogin",AppAuthWeixinMiniAppLoginReqVO.class);
        var authLog = authEndpoint.getAnnotation(ApiAccessLog.class);
        expect("endpoint annotation disables framework request and response capture", authLog != null && !authLog.requestEnable() && !authLog.responseEnable());

        var loginReq = new AppAuthLoginReqVO();
        loginReq.setSocialType(34);
        var smsReq = new AppAuthSmsLoginReqVO();
        smsReq.setOpenid(OPEN_MARKER);
        var social = new AppSocialUserController();
        field(social,"cocoEnabled",true);
        var user = new MemberUserServiceImpl();
        field(user,"cocoEnabled",true);
        for (Map.Entry<String,Runnable> entry : Map.<String,Runnable>of(
                "password social binding", () -> auth.login(loginReq),
                "SMS caller identity binding", () -> auth.smsLogin(smsReq),
                "legacy open-id login", () -> auth.weixinMiniAppLogin2(null),
                "legacy encrypted bind", () -> auth.weixinMiniAppLogin3(null,null,null),
                "legacy public-account login", () -> auth.wechatAuth(null),
                "app social bind", () -> social.socialBind(null),
                "app social unbind", () -> social.socialUnbind(null),
                "verified phone mutation", () -> user.updateUserMobile(1L,null)).entrySet()) {
            expect(entry.getKey() + " disabled before dependencies", denied(entry.getValue()) != null);
        }
        System.out.printf("Total %d/%d%n", pass, pass+fail);
        if (fail > 0) System.exit(1);
    }
}
