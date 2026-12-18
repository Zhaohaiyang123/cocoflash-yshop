import cn.binarywang.wx.miniapp.api.*;
import cn.binarywang.wx.miniapp.bean.*;
import cn.binarywang.wx.miniapp.config.WxMaConfig;
import co.yixiang.yshop.module.member.controller.app.auth.vo.AppAuthWeixinMiniAppLoginReqVO;
import co.yixiang.yshop.module.member.dal.dataobject.user.MemberUserDO;
import co.yixiang.yshop.module.member.service.auth.MemberAuthServiceImpl;
import co.yixiang.yshop.module.member.service.cocoflash.WechatAccountService;
import co.yixiang.yshop.module.system.api.logger.LoginLogApi;
import co.yixiang.yshop.module.system.api.oauth2.OAuth2TokenApi;
import co.yixiang.yshop.module.system.api.oauth2.dto.OAuth2AccessTokenRespDTO;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicInteger;

public class WechatProviderTest {
    static Object proxy(Class<?> type, InvocationHandler h) { return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, h); }
    static void field(Object obj, String name, Object value) throws Exception { Field f=obj.getClass().getDeclaredField(name); f.setAccessible(true); f.set(obj,value); }
    static void require(boolean ok, String label) { if (!ok) throw new AssertionError(label); }
    static void deny(Runnable r) { try { r.run(); throw new AssertionError("unexpected login"); } catch (org.springframework.security.access.AccessDeniedException expected) {} }
    public static void main(String[] args) throws Exception {
        var auth = new MemberAuthServiceImpl(); field(auth,"cocoEnabled",true);
        AtomicInteger token=new AtomicInteger(); AtomicInteger bind=new AtomicInteger(); AtomicInteger calls=new AtomicInteger();
        var accounts=new WechatAccountService(null,null,1) {
            @Override public MemberUserDO bind(String id,String phone,String ip) { require(id.equals("synthetic-openid") && phone.equals("13000000001"),"verified provider result"); bind.incrementAndGet(); var u=new MemberUserDO(); u.setId(7L); return u; }
        };
        field(auth,"wechatAccounts",accounts);
        field(auth,"userService",proxy(co.yixiang.yshop.module.member.service.user.MemberUserService.class,(o,m,a)->null));
        field(auth,"loginLogApi",proxy(LoginLogApi.class,(o,m,a)->null));
        field(auth,"oauth2TokenApi",proxy(OAuth2TokenApi.class,(o,m,a)->{ token.incrementAndGet(); return new OAuth2AccessTokenRespDTO(); }));
        WxMaConfig config=(WxMaConfig)proxy(WxMaConfig.class,(o,m,a)-> switch(m.getName()) { case "getAppid", "getSecret" -> "synthetic"; default -> null; });
        WxMaUserService user=(WxMaUserService)proxy(WxMaUserService.class,(o,m,a)->{
            calls.incrementAndGet();
            if(m.getName().equals("getSessionInfo")) { require(a[0].equals("login-code"),"login code"); var r=new WxMaJscode2SessionResult(); r.setOpenid("synthetic-openid"); return r; }
            if(m.getName().equals("getNewPhoneNoInfo")) { require(a[0].equals("phone-code"),"phone code"); var r=new WxMaPhoneNumberInfo(); r.setPurePhoneNumber("13000000001"); r.setWatermark(new cn.binarywang.wx.miniapp.bean.Watermark().setAppid("synthetic")); return r; }
            return null;
        });
        WxMaService sdk=(WxMaService)proxy(WxMaService.class,(o,m,a)->switch(m.getName()) { case "getWxMaConfig" -> config; case "getUserService" -> user; default -> null; });
        field(auth,"wxMaService",sdk);
        auth.weixinMiniAppLogin(new AppAuthWeixinMiniAppLoginReqVO("phone-code","login-code"));
        require(calls.get()==2 && bind.get()==1 && token.get()==1,"provider login");
        deny(() -> auth.weixinMiniAppLogin(new AppAuthWeixinMiniAppLoginReqVO("", "login-code")));
        field(auth,"wxMaService",proxy(WxMaService.class,(o,m,a)->null));
        deny(() -> auth.weixinMiniAppLogin(new AppAuthWeixinMiniAppLoginReqVO("phone-code", "login-code")));
        require(bind.get()==1 && token.get()==1,"denials issue no session");
        field(auth,"wxMaService",proxy(WxMaService.class,(o,m,a)->switch(m.getName()) { case "getWxMaConfig" -> config; case "getUserService" -> proxy(WxMaUserService.class,(u,method,args2)->{throw new IllegalStateException("synthetic provider denial");}); default -> null; }));
        deny(() -> auth.weixinMiniAppLogin(new AppAuthWeixinMiniAppLoginReqVO("phone-code", "login-code")));
        require(bind.get()==1 && token.get()==1,"provider failure issues no session");
        field(auth,"cocoEnabled",false);
        AtomicInteger legacyBind = new AtomicInteger();
        field(auth,"wxMaService",sdk);
        field(auth,"socialUserApi",proxy(co.yixiang.yshop.module.system.api.social.SocialUserApi.class,(o,m,a)->{ legacyBind.incrementAndGet(); return null; }));
        field(auth,"userService",proxy(co.yixiang.yshop.module.member.service.user.MemberUserService.class,(o,m,a)->{ if (m.getName().equals("createUserIfAbsent")) { var member=new MemberUserDO(); member.setId(8L); member.setMobile("13000000001"); return member; } return null; }));
        auth.weixinMiniAppLogin(new AppAuthWeixinMiniAppLoginReqVO("phone-code","login-code"));
        require(legacyBind.get()==1 && token.get()==2,"upstream login path");
        System.out.println("Observed: simulated provider and missing input scenarios completed");
    }
}
