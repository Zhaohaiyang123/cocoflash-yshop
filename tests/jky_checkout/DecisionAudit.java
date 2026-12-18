package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.Purpose;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient.Order;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.List;
import java.util.regex.Pattern;

public class DecisionAudit {
    static final long TENANT=7, MEMBER=1;
    static final String ACTOR="worker", NO="123456789", OTHER_NO="123456790";
    static final String QUOTE="0123456789abcdef0123456789abcdef", SUBJECT="33333333333333333333333333333333";
    static final String TXN="abcdef0123456789abcdef0123456789", REQUEST="32103210321032103210321032103210";
    static final String REFUND=java.util.UUID.nameUUIDFromBytes(("CANCEL_FULL:"+NO).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-","");
    static final ObjectMapper JSON=new ObjectMapper();
    static final JackyunPurchaseAuthorizer auth=new JackyunPurchaseAuthorizer(TENANT,MEMBER,ACTOR,JSON);
    public static final PurchaseOrderStore.OrderView view=JackyunCheckoutOrderTest.purchase("jackyun-test-company-0002","2625770019728360448",1200,1200);
    public static final Order sale=JackyunCheckoutOrder.from(view);
    static int total, passed;
    interface Probe { boolean evaluate() throws Exception; }
    public static Connection connection() throws SQLException {
        String url=System.getenv("JKY_TEST_URL");
        String schema=System.getenv("JKY_TEST_DATABASE");
        if (schema==null || !schema.matches("cfjky_test_[a-f0-9]{12}") || url==null
                || !url.startsWith("jdbc:mysql://127.0.0.1:43308/"+schema+"?")) throw new IllegalStateException("not disposable");
        return DriverManager.getConnection(url,System.getenv("JKY_TEST_USER"),System.getenv("JKY_TEST_PASSWORD"));
    }
    static void exec(Connection c,String sql,Object... args) throws SQLException {
        try(var p=c.prepareStatement(sql)) {
            for(int i=0;i<args.length;i++) p.setObject(i+1,args[i]);
            p.execute();
        }
    }
    static void applyCreateTables(Connection c,Path file,String tablePattern) throws Exception {
        var tables=Pattern.compile("(?im)^CREATE TABLE (?:IF NOT EXISTS )?`?(?:"+tablePattern+")`? \\(.*?;".replace(".*?;", "(?s:.*?);")).matcher(Files.readString(file));
        boolean found=false;
        while(tables.find()) { exec(c,tables.group()); found=true; }
        if(!found) throw new IllegalStateException("missing required DDL in "+file.getFileName());
    }
    public static void setup(Connection c, Path root) throws Exception {
        Path sql=root.resolve("yshop-drink-boot3/sql");
        applyCreateTables(c,sql.resolve("yixiang-drink-open.sql"),"yshop_user");
        Path migrations=sql.resolve("cocoflash");
        for(String migration:List.of("006_buyer_qualification.sql","007_checkout_quote.sql","008_order_lock.sql","009_local_payment.sql","022_jackyun_sale_ledger.sql","026_jackyun_wms_receipt.sql"))
            applyCreateTables(c,migrations.resolve(migration),"cocoflash_[a-z_]+");
        for(String part:Files.readString(migrations.resolve("024_jackyun_sale_times.sql")).split(";")) if(!part.isBlank()) exec(c,part);
        exec(c,"INSERT INTO yshop_user(id,tenant_id,status,deleted) VALUES (1,7,0,0),(2,7,0,0)");
        exec(c,"INSERT INTO cocoflash_checkout_quote(id,tenant_id,member_id,request_json,snapshot_json,created_at) VALUES (?,7,1,'{}',?,NOW(3))",QUOTE,JSON.writeValueAsString(view.snapshot()));
        exec(c,"INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,send_started,shortages_json,created_at,updated_at) VALUES (?,7,1,?,?,'LOCK_PENDING',1,'[]',NOW(3)-INTERVAL 3 DAY,NOW(3))",NO,QUOTE,JSON.writeValueAsString(view.snapshot()));
        exec(c,"INSERT INTO cocoflash_quote_order_binding VALUES (7,1,?,'SINGLE',?)",QUOTE,NO);
        exec(c,"INSERT INTO cocoflash_purchase_order_line VALUES (?,?,1,?)",QUOTE,NO,JSON.writeValueAsString(view.snapshot().lines().get(0)));
        exec(c,"INSERT INTO cocoflash_jky_sale(source_no,order_json,phase,isolation_marker) VALUES (?,?,'HELD','synthetic')",NO,JSON.writeValueAsString(sale));
        try(var s=c.createStatement();var r=s.executeQuery("SELECT VERSION(),status,deleted FROM yshop_user WHERE id=1")){
            if(!r.next()) throw new AssertionError("missing synthetic member");
            System.out.println("RAW database="+r.getString(1)+" status="+r.getObject(2)+" statusJDBC="+r.getObject(2).getClass().getSimpleName()+" deletedJDBC="+r.getObject(3).getClass().getSimpleName());
        }
    }
    static void check(Connection c,String label,boolean expect,Probe probe) throws Exception {
        total++;
        try {
            boolean actual=probe.evaluate();
            if(actual==expect) passed++;
            System.out.printf("%s %s expected=%s actual=%s%n",actual==expect?"EXPECTED":"COUNTEREXAMPLE",label,expect,actual);
        } finally { c.rollback(); }
    }
    static boolean decision(Connection c,Purpose purpose) throws Exception { return auth.authorize(c,purpose,sale,ACTOR); }
    static void state(Connection c,String state) throws SQLException { exec(c,"UPDATE cocoflash_purchase_order SET state=?",state); }
    static void trade(Connection c,String state) throws SQLException {
        exec(c,"INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,transaction_id,paid_at,created_at) VALUES (?,?,'LOCAL-MERCHANT','LOCAL-APP','CNY',1200,?,IF(?='SUCCESS',?,NULL),IF(?='SUCCESS',NOW(3)-INTERVAL 1 DAY,NULL),NOW(3)-INTERVAL 2 DAY)",NO,REQUEST,state,state,TXN,state);
    }
    static void paid(Connection c,String state) throws SQLException {
        state(c,state);
        trade(c,"SUCCESS");
        exec(c,"INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,NOW(3) FROM cocoflash_mock_wechat_trade");
        exec(c,"UPDATE cocoflash_purchase_order SET payment_deadline=(SELECT paid_at FROM cocoflash_mock_wechat_trade)+INTERVAL 14 MINUTE");
        exec(c,"UPDATE cocoflash_jky_sale SET held_observed_at=(SELECT payment_deadline FROM cocoflash_purchase_order)-INTERVAL 15 MINUTE");
    }
    static void refund(Connection c,String purpose,String transaction,long amount,String chronology) throws SQLException {
        String time = switch(chronology) {
            case "before-paid" -> "(NOW(3)-INTERVAL 2 DAY)";
            case "future" -> "(NOW(3)+INTERVAL 2 DAY)";
            default -> "(NOW(3)-INTERVAL 1 HOUR)";
        };
        exec(c,"INSERT INTO cocoflash_mock_refund VALUES (?,?,?,?,?,'SUCCESS',"+time+")",REFUND,NO,purpose,transaction,amount);
    }
    static void buyer(Connection c,boolean active) throws Exception {
        var s=view.snapshot();
        var snapshot=new CheckoutQuoteService.Snapshot("STORE",SUBJECT,"APPROVED",null,s.addressId(),s.address(),s.ruleVersion(),s.wholesaleMinimum(),s.lines(),s.boxes(),s.missingBoxes(),s.goodsFen(),s.freightFen(),s.totalFen(),s.canSubmit(),s.reason());
        exec(c,"UPDATE cocoflash_purchase_order SET snapshot_json=?",JSON.writeValueAsString(snapshot));
        exec(c,"UPDATE cocoflash_checkout_quote SET snapshot_json=?",JSON.writeValueAsString(snapshot));
        exec(c,"INSERT INTO cocoflash_buyer_subject(id,tenant_id,member_id,business_key,business_name,business_name_key,buyer_role,state,valid_until,created_at,updated_at) VALUES (?,7,1,'synthetic','Synthetic','synthetic','STORE','ACTIVE',CURRENT_DATE+INTERVAL 2 DAY,NOW(3),NOW(3))",SUBJECT);
        exec(c,"INSERT INTO cocoflash_buyer_application(id,tenant_id,member_id,version,buyer_role,business_key,business_name,contact_name,contact_phone,business_scope,state,reason,subject_id,created_at,updated_at) VALUES (?,7,1,1,'STORE','synthetic','Synthetic','Synthetic','000','',?,'',?,NOW(3),NOW(3))",REFUND,active?"APPROVED":"PENDING",SUBJECT);
    }
    static final java.time.Clock FIXED=java.time.Clock.fixed(java.time.Instant.parse("2026-01-02T04:00:00Z"),java.time.ZoneId.of("Asia/Shanghai"));
    static boolean fixedDecision(Connection c,Purpose purpose) throws Exception {
        return new JackyunPurchaseAuthorizer(TENANT,MEMBER,ACTOR,JSON,FIXED).authorize(c,purpose,sale,ACTOR);
    }
    static void fixedPaid(Connection c,String status) throws Exception {
        state(c,status);
        exec(c,"UPDATE cocoflash_purchase_order SET payment_deadline='2026-01-02 12:01:00.000'");
        exec(c,"UPDATE cocoflash_jky_sale SET held_observed_at='2026-01-02 11:46:00.000'");
        exec(c,"INSERT INTO cocoflash_mock_wechat_trade VALUES (?,?,'LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS',?,'2026-01-02 11:59:59.998','2026-01-02 11:59:59.997')",NO,REQUEST,TXN);
        exec(c,"INSERT INTO cocoflash_payment_receipt VALUES (?,?,1200,'2026-01-02 11:59:59.998','2026-01-02 12:00:00.000')",NO,TXN);
    }
    static void fixedRefund(Connection c) throws Exception {
        exec(c,"INSERT INTO cocoflash_mock_refund VALUES (?,?,'CANCEL_FULL',?,1200,'SUCCESS','2026-01-02 12:00:00.000')",REFUND,NO,TXN);
    }
    public static void main(String[] args) throws Exception {
        try(var c=connection()) {
            setup(c,Path.of(args[0]));
            c.setAutoCommit(false);
            check(c,"enabled actual member may create",true,()->decision(c,Purpose.CREATE));
            check(c,"disabled actual member cannot create",false,()->{exec(c,"UPDATE yshop_user SET status=1 WHERE id=1");return decision(c,Purpose.CREATE);});
            check(c,"deleted actual member cannot create",false,()->{exec(c,"UPDATE yshop_user SET deleted=1 WHERE id=1");return decision(c,Purpose.CREATE);});
            check(c,"different member cannot authorize exact original",false,()->new JackyunPurchaseAuthorizer(7,2,ACTOR,JSON).authorize(c,Purpose.CREATE,sale,ACTOR));
            check(c,"second original contradicts apparently single binding",false,()->{exec(c,"INSERT INTO cocoflash_purchase_order SELECT ?,tenant_id,member_id,quote_id,snapshot_json,state,reason,review_previous_state,shortages_json,cancel_requested,send_started,payment_deadline,created_at,updated_at FROM cocoflash_purchase_order",OTHER_NO);return decision(c,Purpose.CREATE);});
            check(c,"stored line drift from quote cannot create",false,()->{exec(c,"UPDATE cocoflash_purchase_order_line SET line_json=JSON_SET(line_json,'$.boxes',2)");return decision(c,Purpose.CREATE);});
            check(c,"stale worker cannot recover interrupted dispatch",false,()->decision(c,Purpose.RECOVER_INTERRUPTED));
            check(c,"same receipt observed after payment but at valid predeadline time may audit",true,()->{paid(c,"PAID_PENDING_HANDOFF"); return decision(c,Purpose.AUDIT);});
            check(c,"receipt paid exactly at deadline cannot audit",false,()->{paid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_purchase_order SET payment_deadline=(SELECT paid_at FROM cocoflash_mock_wechat_trade)");return decision(c,Purpose.AUDIT);});
            check(c,"same original receipt with one-fen mismatch cannot audit",false,()->{paid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_payment_receipt SET amount_fen=1199");return decision(c,Purpose.AUDIT);});
            check(c,"receipt observation before provider payment cannot audit",false,()->{paid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_payment_receipt SET observed_at=paid_at-INTERVAL 1 SECOND");return decision(c,Purpose.AUDIT);});
            check(c,"receipt observation in the future cannot audit",false,()->{paid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_payment_receipt SET observed_at=NOW(3)+INTERVAL 1 DAY");return decision(c,Purpose.AUDIT);});
            check(c,"provider payment predating its own request cannot audit",false,()->{paid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_mock_wechat_trade SET created_at=paid_at+INTERVAL 1 SECOND");return decision(c,Purpose.AUDIT);});
            check(c,"current approved store may audit",true,()->{paid(c,"PAID_PENDING_HANDOFF");buyer(c,true);return decision(c,Purpose.AUDIT);});
            check(c,"pending qualification cannot audit",false,()->{paid(c,"PAID_PENDING_HANDOFF");buyer(c,false);return decision(c,Purpose.AUDIT);});
            check(c,"refund marker blocks re-audit",false,()->{paid(c,"PAID_PENDING_HANDOFF");refund(c,"CANCEL_FULL",TXN,1200,"valid");return decision(c,Purpose.REAUDIT);});
            check(c,"partial lock may release without a payment request",true,()->{state(c,"RELEASE_PENDING");exec(c,"UPDATE cocoflash_jky_sale SET phase='HELD_OR_PARTIAL'");return decision(c,Purpose.CANCEL);});
            check(c,"partial lock may not release with an unclosed payment request",false,()->{state(c,"RELEASE_PENDING");exec(c,"UPDATE cocoflash_jky_sale SET phase='HELD_OR_PARTIAL'");trade(c,"UNPAID");return decision(c,Purpose.CANCEL);});
            check(c,"cancellation with confirmed closed payment may release",true,()->{state(c,"CANCEL_PENDING_PAYMENT_CHECK");exec(c,"UPDATE cocoflash_purchase_order SET cancel_requested=1");trade(c,"CLOSED");return decision(c,Purpose.CANCEL);});
            check(c,"refund pending without merchant trade or receipt cannot release",false,()->{state(c,"REFUND_PENDING");return decision(c,Purpose.CANCEL);});
            check(c,"refund pending contradicted by merely CLOSED cannot release",false,()->{state(c,"REFUND_PENDING");trade(c,"CLOSED");return decision(c,Purpose.CANCEL);});
            check(c,"refund pending without confirmed refund cannot release",false,()->{paid(c,"REFUND_PENDING");return decision(c,Purpose.CANCEL);});
            check(c,"confirmed exact same-transaction CANCEL_FULL may release",true,()->{paid(c,"REFUND_PENDING");refund(c,"CANCEL_FULL",TXN,1200,"valid");return decision(c,Purpose.CANCEL);});
            check(c,"refund for different original transaction cannot release",false,()->{paid(c,"REFUND_PENDING");refund(c,"CANCEL_FULL",REQUEST,1200,"valid");return decision(c,Purpose.CANCEL);});
            check(c,"refund belonging to unrelated purpose cannot release",false,()->{paid(c,"REFUND_PENDING");refund(c,"AFTER_SALE:synthetic",TXN,1200,"valid");return decision(c,Purpose.CANCEL);});
            check(c,"refund completion before payment cannot release",false,()->{paid(c,"REFUND_PENDING");refund(c,"CANCEL_FULL",TXN,1200,"before-paid");return decision(c,Purpose.CANCEL);});
            check(c,"refund completion in future cannot release",false,()->{paid(c,"REFUND_PENDING");refund(c,"CANCEL_FULL",TXN,1200,"future");return decision(c,Purpose.CANCEL);});
            check(c,"millisecond valid latest observation may audit",true,()->{fixedPaid(c,"PAID_PENDING_HANDOFF");return fixedDecision(c,Purpose.AUDIT);});
            check(c,"millisecond future observation denied",false,()->{fixedPaid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_payment_receipt SET observed_at='2026-01-02 12:00:00.001'");return fixedDecision(c,Purpose.AUDIT);});
            check(c,"millisecond request after payment denied",false,()->{fixedPaid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_mock_wechat_trade SET created_at='2026-01-02 11:59:59.999'");return fixedDecision(c,Purpose.AUDIT);});
            check(c,"millisecond observation before payment denied",false,()->{fixedPaid(c,"PAID_PENDING_HANDOFF");exec(c,"UPDATE cocoflash_payment_receipt SET observed_at='2026-01-02 11:59:59.997'");return fixedDecision(c,Purpose.AUDIT);});
            check(c,"millisecond completion at current time allowed",true,()->{fixedPaid(c,"REFUND_PENDING");fixedRefund(c);return fixedDecision(c,Purpose.CANCEL);});
            check(c,"millisecond completion at payment allowed",true,()->{fixedPaid(c,"REFUND_PENDING");fixedRefund(c);exec(c,"UPDATE cocoflash_mock_refund SET completed_at='2026-01-02 11:59:59.998'");return fixedDecision(c,Purpose.CANCEL);});
            check(c,"millisecond completion before payment denied",false,()->{fixedPaid(c,"REFUND_PENDING");fixedRefund(c);exec(c,"UPDATE cocoflash_mock_refund SET completed_at='2026-01-02 11:59:59.997'");return fixedDecision(c,Purpose.CANCEL);});
            check(c,"millisecond future completion denied",false,()->{fixedPaid(c,"REFUND_PENDING");fixedRefund(c);exec(c,"UPDATE cocoflash_mock_refund SET completed_at='2026-01-02 12:00:00.001'");return fixedDecision(c,Purpose.CANCEL);});
            check(c,"different valid refund identity denied",false,()->{fixedPaid(c,"REFUND_PENDING");fixedRefund(c);exec(c,"UPDATE cocoflash_mock_refund SET refund_no='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'");return fixedDecision(c,Purpose.CANCEL);});
            check(c,"malformed refund identity denied",false,()->{fixedPaid(c,"REFUND_PENDING");fixedRefund(c);exec(c,"UPDATE cocoflash_mock_refund SET refund_no='invalid'");return fixedDecision(c,Purpose.CANCEL);});
            check(c,"zero refund denied",false,()->{fixedPaid(c,"REFUND_PENDING");fixedRefund(c);exec(c,"UPDATE cocoflash_mock_refund SET amount_fen=0");return fixedDecision(c,Purpose.CANCEL);});
            System.out.printf("REPLAY %d/%d%n",passed,total);
            if(passed!=total) System.exit(1);
        }
    }
}
