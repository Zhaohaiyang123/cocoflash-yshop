package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.Purpose;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;

public final class JackyunPurchaseAuthorizerTest {
    static final ObjectMapper JSON=new ObjectMapper();
    static final String NO="123456789", QUOTE="0123456789abcdef0123456789abcdef", LINE=QUOTE;
    static final String SOURCE="jackyun-test-company-0002", SKU="2625770019728360448";
    static int count;
    static Connection connect() throws Exception { return DriverManager.getConnection(System.getenv("JKY_TEST_URL"),System.getenv("JKY_TEST_USER"),System.getenv("JKY_TEST_PASSWORD")); }
    static void sql(Connection c,String s,Object... args) throws Exception { try (PreparedStatement p=c.prepareStatement(s)) { for(int i=0;i<args.length;i++) p.setObject(i+1,args[i]);p.executeUpdate(); } }
    static void check(boolean value,boolean expected,String name) { count++;if(value!=expected) throw new AssertionError(name+" expected "+expected+" got "+value); }
    public static void main(String[] args) throws Exception {
        try(Connection c=connect()) {
            for(String ddl:new String[]{
                "CREATE TABLE yshop_user (id BIGINT UNSIGNED,tenant_id BIGINT,status TINYINT(1),deleted BIT(1))",
                "CREATE TABLE cocoflash_purchase_order (order_no VARCHAR(32),tenant_id BIGINT,member_id BIGINT,quote_id VARCHAR(32),snapshot_json JSON,state VARCHAR(40),cancel_requested BOOLEAN,send_started BOOLEAN,payment_deadline DATETIME(3))",
                "CREATE TABLE cocoflash_quote_order_binding (tenant_id BIGINT,member_id BIGINT,quote_id VARCHAR(32),state VARCHAR(20),order_no VARCHAR(32))",
                "CREATE TABLE cocoflash_checkout_quote (id VARCHAR(32),tenant_id BIGINT,member_id BIGINT,snapshot_json JSON)",
                "CREATE TABLE cocoflash_purchase_order_line (line_id VARCHAR(32),order_no VARCHAR(32),sku_id BIGINT NOT NULL,line_json JSON)",
                "CREATE TABLE cocoflash_buyer_subject (id VARCHAR(32),tenant_id BIGINT,member_id BIGINT,buyer_role VARCHAR(20),state VARCHAR(20),valid_until DATE)",
                "CREATE TABLE cocoflash_buyer_application (tenant_id BIGINT,member_id BIGINT,state VARCHAR(20))",
                "CREATE TABLE cocoflash_jky_sale (source_no VARCHAR(32),phase VARCHAR(32),held_observed_at DATETIME(3),observation_json JSON,active_action VARCHAR(32),wms_observed_at DATETIME(3))",
                "CREATE TABLE cocoflash_jky_sale_command (source_no VARCHAR(32),action VARCHAR(32),claimed_at DATETIME(3))"}) sql(c,ddl);
            var ddl009=java.nio.file.Files.readString(java.nio.file.Path.of("yshop-drink-boot3/sql/cocoflash/009_local_payment.sql"));
            var tables=java.util.regex.Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS cocoflash_(?:mock_wechat_trade|payment_receipt|mock_refund) \\(.*?;").matcher(ddl009);
            int schemaTables=0; while(tables.find()) { sql(c,tables.group()); schemaTables++; }
            if(schemaTables!=3) throw new AssertionError("missing 009 payment schema");
            var purchase=JackyunCheckoutOrderTest.purchase(SOURCE,SKU,1200,1200);
            String snap=JSON.writeValueAsString(purchase.snapshot()), line=JSON.writeValueAsString(purchase.snapshot().lines().get(0));
            sql(c,"INSERT INTO yshop_user VALUES (1,7,0,0)");
            sql(c,"INSERT INTO cocoflash_purchase_order VALUES (?,7,1,?,?,'LOCK_PENDING',0,1,NULL)",NO,QUOTE,snap);
            sql(c,"INSERT INTO cocoflash_quote_order_binding VALUES (7,1,?,'SINGLE',?)",QUOTE,NO);
            sql(c,"INSERT INTO cocoflash_checkout_quote VALUES (?,7,1,?)",QUOTE,snap);
            sql(c,"INSERT INTO cocoflash_purchase_order_line VALUES (?,?,1,?)",LINE,NO,line);
            sql(c,"INSERT INTO cocoflash_jky_sale (source_no,phase,held_observed_at) VALUES (?,'HELD',NULL)",NO);
            var sale=JackyunCheckoutOrder.from(purchase); var auth=new JackyunPurchaseAuthorizer(7,1,"worker",JSON);
            c.setAutoCommit(false);
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),true,"create committed purchase");
            sql(c,"UPDATE yshop_user SET status=1");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"disabled member cannot create");
            sql(c,"UPDATE yshop_user SET status=NULL");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"unknown status cannot create");
            sql(c,"UPDATE yshop_user SET status=0");
            sql(c,"UPDATE cocoflash_purchase_order SET send_started=0");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"send barrier required");
            sql(c,"UPDATE cocoflash_purchase_order SET send_started=1");
            check(auth.authorize(c,Purpose.CREATE,sale,"other"),false,"wrong actor");
            check(new JackyunPurchaseAuthorizer(8,1,"worker",JSON).authorize(c,Purpose.CREATE,sale,"worker"),false,"wrong tenant");
            check(auth.authorize(c,Purpose.RECOVER_INTERRUPTED,sale,"worker"),false,"lease safety");
            var unsafe=new co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient.Order(sale.source(),sale.shopId(),sale.shopName(),sale.warehouseId(),sale.buyerAccount(),sale.buyerName(),"real name","12345678901","private address",6,sale.freightFen(),sale.lines());
            check(auth.authorize(c,Purpose.CREATE,unsafe,"worker"),false,"contact excluded");
            sql(c,"UPDATE cocoflash_checkout_quote SET snapshot_json=JSON_SET(snapshot_json,'$.totalFen',1234)");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"quote mismatch");
            sql(c,"UPDATE cocoflash_checkout_quote SET snapshot_json=?",snap);
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"unpaid audit");
            sql(c,"UPDATE cocoflash_quote_order_binding SET state='AMBIGUOUS'");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"ambiguous binding");
            sql(c,"UPDATE cocoflash_quote_order_binding SET state='SINGLE'");
            sql(c,"UPDATE cocoflash_purchase_order_line SET sku_id=2");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"line mismatch");
            sql(c,"UPDATE cocoflash_purchase_order_line SET sku_id=1");
            sql(c,"UPDATE cocoflash_purchase_order SET cancel_requested=1");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"cancel blocks create");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),false,"cancel state barrier required");
            sql(c,"UPDATE cocoflash_purchase_order SET state='CANCEL_REQUESTED'");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),true,"cancel no payment request");
            sql(c,"UPDATE cocoflash_purchase_order SET cancel_requested=0,payment_deadline=DATE_ADD(NOW(3),INTERVAL 14 MINUTE),state='WAIT_PAY'");
            sql(c,"UPDATE cocoflash_jky_sale SET held_observed_at=(SELECT payment_deadline FROM cocoflash_purchase_order)-INTERVAL 15 MINUTE");
            sql(c,"INSERT INTO cocoflash_mock_wechat_trade VALUES (?,'0123456789abcdef0123456789abcdef','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'UNPAID',NULL,NULL,NOW(3)-INTERVAL 1 SECOND)",NO);
            sql(c,"UPDATE cocoflash_purchase_order SET cancel_requested=1,state='CANCEL_PENDING_PAYMENT_CHECK'");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),false,"unclosed payment");
            sql(c,"UPDATE cocoflash_mock_wechat_trade SET state='CLOSED'");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),true,"closed payment");
            sql(c,"UPDATE yshop_user SET status=1");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),true,"disabled member can release");
            sql(c,"UPDATE yshop_user SET status=0");
            sql(c,"UPDATE cocoflash_purchase_order SET cancel_requested=0,state='PAID_PENDING_HANDOFF'");
            sql(c,"UPDATE cocoflash_mock_wechat_trade SET state='SUCCESS',transaction_id='abcdef0123456789abcdef0123456789',paid_at=NOW(3)-INTERVAL 10 SECOND,created_at=NOW(3)-INTERVAL 11 SECOND");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"receipt missing");
            sql(c,"INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,paid_at+INTERVAL 1 SECOND FROM cocoflash_mock_wechat_trade");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),true,"paid audit");
            sql(c,"UPDATE cocoflash_mock_wechat_trade SET created_at=(SELECT held_observed_at FROM cocoflash_jky_sale)-INTERVAL 1 SECOND");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"payment request before hold cannot approve");
            sql(c,"UPDATE cocoflash_mock_wechat_trade SET created_at=paid_at-INTERVAL 1 SECOND");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),true,"restored payment chronology approves");
            sql(c,"UPDATE yshop_user SET status=1");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"disabled member cannot approve");
            sql(c,"UPDATE yshop_user SET status=0");
            check(auth.authorize(c,Purpose.REAUDIT,sale,"worker"),false,"reaudit requires audit evidence");
            sql(c,"INSERT INTO cocoflash_jky_sale_command SELECT ?,'AUDIT',observed_at FROM cocoflash_payment_receipt",NO);
            check(auth.authorize(c,Purpose.REAUDIT,sale,"worker"),true,"paid reaudit");
            sql(c,"UPDATE cocoflash_payment_receipt SET observed_at=(SELECT claimed_at FROM cocoflash_jky_sale_command WHERE action='AUDIT')+INTERVAL 1 SECOND");
            check(auth.authorize(c,Purpose.REAUDIT,sale,"worker"),false,"approval before receipt cannot reapprove");
            sql(c,"UPDATE cocoflash_payment_receipt SET observed_at=(SELECT claimed_at FROM cocoflash_jky_sale_command WHERE action='AUDIT')");
            check(auth.authorize(c,Purpose.REAUDIT,sale,"worker"),true,"restored approval chronology reapproves");
            sql(c,"INSERT INTO cocoflash_mock_refund(refund_no,order_no,purpose,transaction_id,amount_fen,state,completed_at) VALUES ('11111111111111111111111111111111',?,'CANCEL_FULL','abcdef0123456789abcdef0123456789',100,'SUCCESS',NOW(3))",NO);
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"refunded payment cannot approve");
            check(auth.authorize(c,Purpose.REAUDIT,sale,"worker"),false,"refunded payment cannot reapprove");
            sql(c,"DELETE FROM cocoflash_mock_refund");
            check(auth.authorize(c,Purpose.REAUDIT,sale,"worker"),true,"reaudit restored after refund removed");
            sql(c,"DELETE FROM cocoflash_jky_sale_command");
            sql(c,"UPDATE cocoflash_mock_wechat_trade SET merchant_id='OTHER'");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"wrong merchant");
            sql(c,"UPDATE cocoflash_mock_wechat_trade SET merchant_id='LOCAL-MERCHANT'");
            sql(c,"UPDATE cocoflash_purchase_order SET state='REFUND_PENDING',payment_deadline=DATE_SUB(NOW(3),INTERVAL 1 MINUTE)");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"late receipt");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),false,"paid without refund");
            sql(c,"INSERT INTO cocoflash_mock_refund(refund_no,order_no,purpose,transaction_id,amount_fen,state,completed_at) VALUES (?,?,'CANCEL_FULL','abcdef0123456789abcdef0123456789',1200,'SUCCESS',NOW(3))",java.util.UUID.nameUUIDFromBytes(("CANCEL_FULL:"+NO).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-",""),NO);
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),true,"complete refund");
            sql(c,"UPDATE cocoflash_mock_refund SET amount_fen=1000");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),false,"partial refund");
            sql(c,"DELETE FROM cocoflash_mock_refund");
            sql(c,"DELETE FROM cocoflash_payment_receipt"); sql(c,"DELETE FROM cocoflash_mock_wechat_trade");
            sql(c,"UPDATE cocoflash_purchase_order SET state='RELEASE_PENDING',payment_deadline=NULL");
            sql(c,"UPDATE cocoflash_jky_sale SET phase='HELD_OR_PARTIAL'");
            check(auth.authorize(c,Purpose.CANCEL,sale,"worker"),true,"partial lock release");
            sql(c,"INSERT INTO cocoflash_buyer_subject VALUES ('subject',7,1,'STORE','ACTIVE',DATE_ADD(CURDATE(),INTERVAL 1 DAY))");
            sql(c,"INSERT INTO cocoflash_buyer_application VALUES (7,1,'APPROVED')");
            sql(c,"UPDATE cocoflash_purchase_order SET state='LOCK_UNKNOWN'");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"changed qualification");
            var old=purchase.snapshot();
            var store=new CheckoutQuoteService.Snapshot("STORE","subject","APPROVED",null,old.addressId(),old.address(),old.ruleVersion(),old.wholesaleMinimum(),old.lines(),old.boxes(),old.missingBoxes(),old.goodsFen(),old.freightFen(),old.totalFen(),old.canSubmit(),old.reason());
            String storeJson=JSON.writeValueAsString(store);
            sql(c,"UPDATE cocoflash_purchase_order SET snapshot_json=?",storeJson);
            sql(c,"UPDATE cocoflash_checkout_quote SET snapshot_json=?",storeJson);
            sql(c,"UPDATE cocoflash_purchase_order SET state='LOCK_UNKNOWN'");
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),true,"active store qualification");
            sql(c,"UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF',payment_deadline=DATE_ADD(NOW(3),INTERVAL 14 MINUTE)");
            sql(c,"UPDATE cocoflash_jky_sale SET held_observed_at=(SELECT payment_deadline FROM cocoflash_purchase_order)-INTERVAL 15 MINUTE");
            sql(c,"INSERT INTO cocoflash_mock_wechat_trade VALUES (?,'0123456789abcdef0123456789abcdef','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS','abcdef0123456789abcdef0123456789',NOW(3),NOW(3)-INTERVAL 1 SECOND)",NO);
            sql(c,"INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,NOW(3) FROM cocoflash_mock_wechat_trade");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),true,"paid qualified store");
            sql(c,"UPDATE cocoflash_buyer_subject SET valid_until=DATE_SUB(CURDATE(),INTERVAL 1 DAY)");
            check(auth.authorize(c,Purpose.AUDIT,sale,"worker"),false,"expired store qualification");
            c.rollback();
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),true,"lock test create");
            var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
            var attempted=new java.util.concurrent.CountDownLatch(1);
            var concurrent=pool.submit(() -> { try(Connection other=connect()) { attempted.countDown(); sql(other,"UPDATE cocoflash_purchase_order SET cancel_requested=1 WHERE order_no=?",NO); } return null; });
            if(!attempted.await(5,java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("concurrent update not started");
            try { concurrent.get(300,java.util.concurrent.TimeUnit.MILLISECONDS); throw new AssertionError("purchase lock not retained"); }
            catch(java.util.concurrent.TimeoutException expected) { count++; }
            c.commit(); concurrent.get(5,java.util.concurrent.TimeUnit.SECONDS); pool.shutdown();
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"cancel visible after lock release");
            c.rollback();
            c.setAutoCommit(true);
            check(auth.authorize(c,Purpose.CREATE,sale,"worker"),false,"requires transaction");
            sql(c,"UPDATE cocoflash_purchase_order SET cancel_requested=0 WHERE order_no=?",NO);
            System.out.println(count+" JDBC authorization cases passed");
        }
    }
}
