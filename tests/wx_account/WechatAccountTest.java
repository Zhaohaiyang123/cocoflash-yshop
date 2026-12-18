import co.yixiang.yshop.framework.tenant.core.context.TenantContextHolder;
import co.yixiang.yshop.module.member.dal.dataobject.user.MemberUserDO;
import co.yixiang.yshop.module.member.service.cocoflash.WechatAccountService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.util.concurrent.*;


public class WechatAccountTest {
    static JdbcTemplate db;
    static TransactionTemplate tx;
    static WechatAccountService service;
    static void require(boolean condition, String label) { if (!condition) throw new AssertionError(label); }
    static MemberUserDO bind(String oid, String phone) { TenantContextHolder.setTenantId(1L); return tx.execute(s -> service.bind(oid, phone, "127.0.0.1")); }
    static void deny(String label, Runnable r) { try { r.run(); throw new AssertionError(label + " unexpectedly allowed"); } catch (org.springframework.security.access.AccessDeniedException expected) {} }
    static void member(long id, String phone, String oid, int status, int deleted) { db.update("INSERT INTO yshop_user (id,tenant_id,mobile,routine_openid,status,deleted) VALUES (?,?,?,?,?,?)", id, 1, phone, oid, status, deleted); }
    public static void main(String[] args) throws Exception {
        var ds = new DriverManagerDataSource(System.getenv("LEDGER_TEST_URL"), System.getenv("LEDGER_TEST_USER"), System.getenv("LEDGER_TEST_PASSWORD"));
        db = new JdbcTemplate(ds); tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        String upstream = Files.readString(Path.of("yshop-drink-boot3/sql/yixiang-drink-open.sql"));
        for (String table : new String[]{"yshop_user", "system_social_user", "system_social_user_bind"}) {
            int from = upstream.indexOf("CREATE TABLE `" + table + "` (");
            int to = upstream.indexOf(";", from);
            require(from >= 0 && to > from, "upstream table " + table);
            db.execute(upstream.substring(from, to));
        }
        for (String sql : Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/025_wechat_account.sql")).replaceAll("(?m)^--.*$", "").split(";")) if (!sql.isBlank()) db.execute(sql);
        PasswordEncoder passwords = new PasswordEncoder() { public String encode(CharSequence raw) { return "encoded"; } public boolean matches(CharSequence raw, String encoded) { return false; } };
        service = new WechatAccountService(db, passwords, 1);
        member(1,"13000000001",null,0,0);
        require(bind("wx-a","13000000001").getId()==1, "first bind");
        require(bind("wx-a","13000000001").getId()==1, "repeat bind");
        deny("mismatched identity", () -> bind("wx-b","13000000001"));
        member(2,"13000000002",null,0,0);
        deny("mismatched phone", () -> bind("wx-a","13000000002"));
        member(3,"13000000003",null,1,0);
        deny("inactive", () -> bind("wx-c","13000000003"));
        member(4,"13000000004",null,0,1);
        deny("deleted", () -> bind("wx-d","13000000004"));
        deny("missing phone", () -> bind("wx-e", ""));
        deny("missing identity", () -> bind("", "13000000002"));
        db.update("INSERT INTO system_social_user (id,tenant_id,type,openid,deleted,raw_token_info,nickname,raw_user_info,code) VALUES (1,1,34,'wx-social',0,'{}','','{}','')");
        db.update("INSERT INTO system_social_user_bind (id,tenant_id,user_id,user_type,social_type,social_user_id,deleted) VALUES (1,1,2,1,34,1,0)");
        deny("social owner conflict", () -> bind("wx-social","13000000001"));
        deny("member social conflict", () -> bind("wx-other","13000000002"));
        deny("case-sensitive social identity", () -> bind("WX-SOCIAL","13000000002"));
        TenantContextHolder.setTenantId(2L);
        deny("wrong tenant", () -> tx.execute(s -> service.bind("wx-tenant","13000000002","127.0.0.1")));
        var executor=Executors.newFixedThreadPool(2); var start=new CountDownLatch(1);
        Callable<Boolean> a=() -> { start.await(); try { bind("wx-race-a","13000000005"); return true; } catch (org.springframework.security.access.AccessDeniedException ex) { return false; } };
        Callable<Boolean> b=() -> { start.await(); try { bind("wx-race-b","13000000005"); return true; } catch (org.springframework.security.access.AccessDeniedException ex) { return false; } };
        var fa=executor.submit(a); var fb=executor.submit(b); start.countDown();
        require(fa.get()!=fb.get(), "concurrent competing identity"); executor.shutdown();
        require(db.queryForObject("SELECT COUNT(*) FROM cocoflash_wx_account WHERE tenant_id=1",Integer.class)==2,"no extra bindings");
        System.out.println("Observed: isolated account scenarios completed");
    }
}
