import co.yixiang.yshop.framework.tenant.core.context.TenantContextHolder;
import co.yixiang.yshop.module.member.service.cocoflash.WechatAccountService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;

public class IndependentAccount {
    private static JdbcTemplate jdbc;
    private static TransactionTemplate tx;
    private static WechatAccountService service;
    private static int pass;
    private static int fail;
    private static void expect(String name, boolean condition) {
        if (condition) pass++; else fail++;
        System.out.println((condition ? "PASS " : "FAIL ") + name);
    }
    private static void member(long id, int tenant, String phone, String identity, int status, Integer deleted, String marker) {
        jdbc.update("INSERT INTO yshop_user(id,tenant_id,mobile,routine_openid,status,deleted,addres,user_type) VALUES(?,?,?,?,?,?,?,?)", id,tenant,phone,identity,status,deleted,marker,marker);
    }
    private static Long bind(long tenant, String identity, String phone) {
        TenantContextHolder.setTenantId(tenant);
        try { return tx.execute(s -> service.bind(identity, phone, "127.0.0.1").getId()); }
        catch (AccessDeniedException expected) { return null; }
        finally { TenantContextHolder.clear(); }
    }
    private static int count(String sql, Object... values) {
        return jdbc.queryForObject(sql, Integer.class, values);
    }
    private static List<Long> compete(String i1, String p1, String i2, String p2) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        try {
            var first = executor.submit(() -> { start.await(); return bind(7, i1, p1); });
            var second = executor.submit(() -> { start.await(); return bind(7, i2, p2); });
            return java.util.Arrays.asList(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        } finally { executor.shutdownNow(); }
    }
    public static void main(String[] args) throws Exception {
        var ds = new DriverManagerDataSource(System.getenv("JKY_TEST_URL"), System.getenv("JKY_TEST_USER"), System.getenv("JKY_TEST_PASSWORD"));
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        service = new WechatAccountService(jdbc, new BCryptPasswordEncoder(4), 7);
        String upstream = Files.readString(Path.of("yshop-drink-boot3/sql/yixiang-drink-open.sql"));
        for (String table : List.of("yshop_user", "system_social_user", "system_social_user_bind")) {
            String prefix = "CREATE TABLE `" + table + "` (";
            int start = upstream.indexOf(prefix);
            jdbc.execute(upstream.substring(start, upstream.indexOf(';', start)));
        }
        for (String sql : Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/025_wechat_account.sql")).replaceAll("(?m)^--.*$", "").split(";")) {
            if (!sql.isBlank()) jdbc.execute(sql);
        }
        jdbc.execute("ALTER TABLE yshop_user MODIFY status TINYINT NULL");
        member(109,7,"13000001013",null,0,0,"synthetic-null-status");
        jdbc.update("UPDATE yshop_user SET status=NULL WHERE id=109");
        member(101,7,"13000001001","ind-existing",0,0,"synthetic-business-marker");
        member(102,7,"13000001002",null,0,0,"synthetic-other-marker");
        member(103,7,"13000001003",null,1,0,"synthetic-disabled");
        member(104,7,"13000001004",null,0,1,"synthetic-deleted");
        member(105,7,"13000001005",null,0,null,"synthetic-null-deletion");
        member(106,8,"13000001001","ind-existing",0,0,"synthetic-foreign");
        member(107,7,"13000001007",null,0,0,"synthetic-duplicate");
        member(108,7,"13000001007",null,0,0,"synthetic-duplicate");
        System.out.println("Raw synthetic marker before binding: " + jdbc.queryForMap("SELECT id,status,deleted+0 AS deleted,tenant_id,user_type FROM yshop_user WHERE id=101"));
        long correctOwner = args.length > 0 ? 102L : 101L;
        expect("existing qualified member retains owner", Long.valueOf(correctOwner).equals(bind(7,"ind-existing","13000001001")));
        expect("crossed legacy identity and phone rejected", bind(7,"ind-existing","13000001002") == null);
        expect("same phone with different identity rejected", bind(7,"ind-wrong","13000001001") == null);
        expect("disabled member rejected", bind(7,"ind-disabled","13000001003") == null);
        expect("deleted member rejected", bind(7,"ind-deleted","13000001004") == null);
        expect("null status not treated as active", bind(7,"ind-null-status","13000001013") == null);
        expect("null deletion flag not treated as visible active account", bind(7,"ind-null","13000001005") == null);
        expect("foreign caller context rejected", bind(8,"ind-existing","13000001001") == null);
        expect("duplicate same-tenant phone rejected", bind(7,"ind-duplicate","13000001007") == null);
        expect("business and address columns preserved", count("SELECT COUNT(*) FROM yshop_user WHERE id=101 AND user_type=addres AND addres='synthetic-business-marker'") == 1);
        expect("other tenant and crossed member stay unchanged", count("SELECT COUNT(*) FROM yshop_user WHERE (id=102 AND routine_openid IS NULL) OR (id=106 AND tenant_id=8 AND routine_openid='ind-existing')") == 2);
        var same = compete("ind-same","13000001008","ind-same","13000001008");
        expect("two same-person first logins get one member", same.get(0) != null && same.get(0).equals(same.get(1)));
        expect("same-person first login adds exactly one link and account", count("SELECT COUNT(*) FROM cocoflash_wx_account WHERE tenant_id=7 AND openid='ind-same'") == 1 && count("SELECT COUNT(*) FROM yshop_user WHERE tenant_id=7 AND mobile='13000001008'") == 1);
        var raced = compete("ind-raced","13000001009","ind-raced","13000001010");
        expect("same identity with two phones allows one caller", (raced.get(0) == null) != (raced.get(1) == null));
        expect("same identity with two phones leaves one owner and no orphan", count("SELECT COUNT(*) FROM cocoflash_wx_account WHERE tenant_id=7 AND openid='ind-raced'") == 1 && count("SELECT COUNT(*) FROM yshop_user WHERE tenant_id=7 AND mobile IN ('13000001009','13000001010')") == 1);
        Long repeat = bind(7,"ind-same","13000001008");
        expect("later retry returns the existing owner", repeat != null && repeat.equals(same.get(0)));
        expect("independent case-distinct identity anchor", bind(7,"ind-Case","13000001011") != null);
        expect("case-distinct identity can bind its own phone", bind(7,"ind-case","13000001012") != null);
        System.out.printf("Total %d/%d%n", pass, pass+fail);
        if (fail > 0) System.exit(1);
    }
}
