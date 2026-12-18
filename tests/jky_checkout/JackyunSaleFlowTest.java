package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.nio.file.*;
import java.sql.*;
import java.io.IOException;
import java.util.*;

/** Disposable MySQL and in-process supplier only. */
public class JackyunSaleFlowTest {
    static final String NO="123456789";
    static void check(boolean v,String label) { if (!v) throw new AssertionError(label); System.out.println("PASS "+label); }
    static void reset(JdbcTemplate jdbc,Path root) throws Exception {
        try (var c=DecisionAudit.connection(); var st=c.createStatement()) {
            st.execute("SET FOREIGN_KEY_CHECKS=0");
            var names=new java.util.ArrayList<String>(); try (var rs=st.executeQuery("SHOW TABLES")) { while(rs.next()) names.add(rs.getString(1)); }
            for (String table:names) st.execute("DROP TABLE `"+table+"`");
            st.execute("SET FOREIGN_KEY_CHECKS=1");
        }
        try(var c=DecisionAudit.connection()) { DecisionAudit.setup(c,root); }
        jdbc.update("DELETE FROM cocoflash_jky_sale");
        jdbc.update("UPDATE cocoflash_purchase_order SET send_started=0 WHERE order_no=?",NO);
        jdbc.execute("CREATE TABLE cocoflash_retail_lens_consent(order_no VARCHAR(32),tenant_id BIGINT,member_id BIGINT,quote_id VARCHAR(32),notice_version VARCHAR(32),notice_text TEXT,accepted_at DATETIME(3))");
    }
    static final class Store extends PurchaseOrderStore {
        final TransactionTemplate tx;
        Store(JdbcTemplate db,ObjectMapper json,TransactionTemplate tx) { super(db,null,json,(t,m)->new co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi.Buyer("STORE","33333333333333333333333333333333","ACTIVE",null),new NativeReadOnlySupplier()); this.tx=tx; }
        @Override public boolean claimSend(long t,long m,String no) { return Boolean.TRUE.equals(tx.execute(x->super.claimSend(t,m,no))); }
    }
    static final class Wire implements JackyunTradeService.Transport {
        final JackyunPurchaseLedgerTest.Wire delegate=new JackyunPurchaseLedgerTest.Wire(DecisionAudit.sale);
        int calls;
        void safe() { if (TransactionSynchronizationManager.isActualTransactionActive()) throw new AssertionError("supplier inside transaction"); calls++; }
        public JsonNode call(String m,ObjectNode b) throws IOException { safe(); JsonNode value=delegate.call(m,b); if (m.equals("wms.order.query-info")) for (JsonNode row:value.path("result").path("data")) ((ObjectNode)row).put("platOrderNo",NO); return value; }
        public JsonNode authorizedCall(String m,ObjectNode b,String no,String trade) throws IOException { safe(); return delegate.authorizedCall(m,b,no,trade); }
    }
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args[0]); var ds=new JackyunLedgerTest.DS(); var jdbc=new JdbcTemplate(ds);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds)); var json=new ObjectMapper();
        reset(jdbc,root);
        jdbc.update("UPDATE cocoflash_purchase_order SET state='CANCEL_REQUESTED',cancel_requested=1,send_started=1 WHERE order_no=?",NO);
        var absentWire=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures"));
        var absentFlow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,absentWire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        check("CANCELLED".equals(absentFlow.release(7,1,NO).status()),"historical cancelled original with independently absent supplier sale closes");
        check(absentWire.actions.isEmpty(),"historical absence recovery writes no supplier command");
        check("ABANDONED".equals(jdbc.queryForObject("SELECT phase FROM cocoflash_jky_sale WHERE source_no=?",String.class,NO)),"historical absence retains durable barrier");
        check("CANCELLED".equals(absentFlow.submit(7,1,NO,"synthetic-isolated").status()) && absentWire.actions.isEmpty(),"late submit cannot create after cancellation barrier");
        reset(jdbc,root); Wire mappedWire=new Wire(); mappedWire.delegate.mock.supplierAccount="fixture-ref"; mappedWire.delegate.mock.saleMethod=2;
        var configured=new ChannelIdentity("fixture-ref","fixture-name",null,"2");
        var mappedFlow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,mappedWire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",configured);
        check("WAIT_PAY".equals(mappedFlow.submit(7,1,NO,"synthetic-isolated").status()),"mapped ordinary port");
        check("fixture-ref".equals(mappedWire.delegate.mock.sentAccount) && "fixture-name".equals(mappedWire.delegate.mock.sentName),"mapped supplier request");
        var buyer=(co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi)(t,m)->new co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi.Buyer("RETAIL",null,"ACTIVE",null);
        var nativePort=new NativeReadOnlySupplier();
        var localStore=new PurchaseOrderStore(jdbc,null,json,buyer,nativePort);
        var merchant=new LocalWechatLedger(jdbc,localStore,buyer); merchant.setNativeFlow(mappedFlow);
        var payments=new LocalPaymentService(jdbc,localStore,nativePort,buyer,merchant,new DataSourceTransactionManager(ds),""); payments.setNativeFlow(mappedFlow);
        var driftFlow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,mappedWire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",new ChannelIdentity("fixture-ref","fixture-name",null));
        payments.setNativeFlow(driftFlow);
        boolean driftBlocked=Boolean.TRUE.equals(tx.execute(st -> { try { payments.prepare(7,1,NO); return false; } catch(IllegalArgumentException ex) { return "原单锁货待核实".equals(ex.getMessage()); } }));
        check(driftBlocked,"changed method blocks preparation");
        payments.setNativeFlow(mappedFlow);
        String savedOrder=jdbc.queryForObject("SELECT order_json FROM cocoflash_jky_sale WHERE source_no=?",String.class,NO);
        jdbc.update("UPDATE cocoflash_jky_sale SET order_json=JSON_REMOVE(order_json,'$.channelBinding') WHERE source_no=?",NO);
        boolean missingBlocked=Boolean.TRUE.equals(tx.execute(st -> { try { payments.prepare(7,1,NO); return false; } catch(IllegalArgumentException ex) { return "原单锁货待核实".equals(ex.getMessage()); } }));
        check(missingBlocked,"missing channel binding blocks preparation");
        jdbc.update("UPDATE cocoflash_jky_sale SET order_json=JSON_SET(order_json,'$.channelBinding',?) WHERE source_no=?","0".repeat(64),NO);
        boolean badBlocked=Boolean.TRUE.equals(tx.execute(st -> { try { payments.prepare(7,1,NO); return false; } catch(IllegalArgumentException ex) { return "原单锁货待核实".equals(ex.getMessage()); } }));
        check(badBlocked,"altered channel binding blocks payment");
        jdbc.update("UPDATE cocoflash_jky_sale SET order_json=? WHERE source_no=?",savedOrder,NO);
        var prepared=tx.execute(st -> payments.prepare(7,1,NO));
        check(prepared!=null,"mapped payment preparation");
        jdbc.update("UPDATE cocoflash_jky_sale SET order_json=JSON_REMOVE(order_json,'$.channelBinding') WHERE source_no=?",NO);
        boolean missingConfirm=Boolean.TRUE.equals(tx.execute(st -> { try { merchant.confirm(7,1,NO,prepared.requestId()); return false; } catch(IllegalArgumentException ex) { return "原单锁货待核实".equals(ex.getMessage()); } }));
        check(missingConfirm,"missing channel binding blocks confirmation");
        jdbc.update("UPDATE cocoflash_jky_sale SET order_json=JSON_SET(order_json,'$.channelBinding',?) WHERE source_no=?","0".repeat(64),NO);
        boolean changedConfirm=Boolean.TRUE.equals(tx.execute(st -> { try { merchant.confirm(7,1,NO,prepared.requestId()); return false; } catch(IllegalArgumentException ex) { return "原单锁货待核实".equals(ex.getMessage()); } }));
        check(changedConfirm,"altered channel binding blocks confirmation");
        check("UNPAID".equals(jdbc.queryForObject("SELECT state FROM cocoflash_mock_wechat_trade WHERE order_no=?",String.class,NO)),"blocked confirmations preserve unpaid receipt");
        jdbc.update("UPDATE cocoflash_jky_sale SET order_json=? WHERE source_no=?",savedOrder,NO);
        tx.executeWithoutResult(st -> merchant.confirm(7,1,NO,prepared.requestId()));
        check("SUCCESS".equals(jdbc.queryForObject("SELECT state FROM cocoflash_mock_wechat_trade WHERE order_no=?",String.class,NO)),"mapped same-order payment receipt");

        mappedFlow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,mappedWire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",configured);
        check("WAIT_PAY".equals(mappedFlow.reconcile(7,1,NO).status()) && mappedWire.delegate.writes==1,"mapped restart and no resend");
        jdbc.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,paid_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",NO);
        jdbc.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",NO);
        var mappedHandoff=mappedFlow.handoff(7,1,NO); System.out.println("RAW method 2 handoff status="+mappedHandoff.status());
        check("WAREHOUSE_CONFIRMED".equals(mappedHandoff.status()),"method 2 paid original reaches same job");
        check(mappedWire.delegate.writes==3 && "W1".equals(mappedFlow.times(7,1,NO).warehouseJobNo()),"method 2 one sale and same job");
        reset(jdbc,root); Wire lostMappedWire=new Wire(); lostMappedWire.delegate.mock.supplierAccount="fixture-ref"; lostMappedWire.delegate.mock.saleMethod=2; lostMappedWire.delegate.mock.lostCreate=true;
        var lostMappedFlow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,lostMappedWire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",configured);
        check("WAIT_PAY".equals(lostMappedFlow.submit(7,1,NO,"synthetic-isolated").status()),"method 2 lost create reconciles");
        lostMappedFlow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,lostMappedWire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",configured);
        check("WAIT_PAY".equals(lostMappedFlow.reconcile(7,1,NO).status()) && lostMappedWire.delegate.writes==1,"method 2 restart no resend");
        reset(jdbc,root); Wire cancelWire=new Wire(); cancelWire.delegate.mock.supplierAccount="fixture-ref"; cancelWire.delegate.mock.saleMethod=2;
        var cancelFlow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,cancelWire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",configured);
        check("WAIT_PAY".equals(cancelFlow.submit(7,1,NO,"synthetic-isolated").status()),"mapped cancellation setup");
        jdbc.update("UPDATE cocoflash_purchase_order SET state='CANCEL_PENDING_PAYMENT_CHECK',cancel_requested=1 WHERE order_no=?",NO);
        check("CANCELLED".equals(cancelFlow.release(7,1,NO).status()) && cancelWire.delegate.writes==2,"mapped cancellation releases same original");
        reset(jdbc,root); Wire wire=new Wire(); wire.delegate.mock.lostCreate=true;
        var flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,wire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        var submitted=flow.submit(7,1,NO,"synthetic-isolated"); check("WAIT_PAY".equals(submitted.status()),"lost create reconciles to wait pay");
        var deadline=jdbc.queryForObject("SELECT payment_deadline FROM cocoflash_purchase_order WHERE order_no=?",Timestamp.class,NO);
        var held=flow.times(7,1,NO).heldObservedAt(); check(held!=null && held.plusMinutes(15).equals(deadline.toLocalDateTime()),"deadline from durable first observation");
        try (var c=ds.getConnection();var st=c.createStatement()) { for(String part:Files.readString(root.resolve("yshop-drink-boot3/sql/cocoflash/024_jackyun_sale_times.sql")).split(";")) if(!part.isBlank()) st.execute(part); }
        check(held.equals(flow.times(7,1,NO).heldObservedAt()),"migration replay preserves time");
        jdbc.update("UPDATE cocoflash_purchase_order SET state='LOCK_PENDING',payment_deadline=NULL WHERE order_no=?",NO);
        check("WAIT_PAY".equals(flow.reconcile(7,1,NO).status()) && deadline.equals(jdbc.queryForObject("SELECT payment_deadline FROM cocoflash_purchase_order WHERE order_no=?",Timestamp.class,NO)),"restart after held retains first deadline");
        flow.submit(7,1,NO,"synthetic-isolated"); check(wire.delegate.writes==1,"duplicate create did not dispatch");
        check(deadline.equals(jdbc.queryForObject("SELECT payment_deadline FROM cocoflash_purchase_order WHERE order_no=?",Timestamp.class,NO)),"deadline not extended");
        jdbc.update("UPDATE cocoflash_purchase_order SET state='CANCEL_PENDING_PAYMENT_CHECK',cancel_requested=1 WHERE order_no=?",NO);
        wire.delegate.mock.lostCancel=true;
        check("CANCELLED".equals(flow.release(7,1,NO).status()),"lost cancel readback releases same original");
        flow.release(7,1,NO); check(wire.delegate.writes==2,"release replay did not dispatch");
        reset(jdbc,root); wire=new Wire(); wire.delegate.mock.lostBeforeCreate=true;
        flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,wire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        check("PENDING".equals(flow.submit(7,1,NO,"synthetic-isolated").status()),"uncertain create remains pending");
        flow.reconcile(7,1,NO); check("PENDING".equals(flow.submit(7,1,NO,"synthetic-isolated").status()),"uncertain duplicate remains pending"); check(wire.delegate.writes==1,"uncertain create never replayed");
        reset(jdbc,root); wire=new Wire(); flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,wire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        flow.submit(7,1,NO,"synthetic-isolated");
        jdbc.update("INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,transaction_id,paid_at,created_at) VALUES (?,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS','22222222222222222222222222222222',NOW(3),NOW(3))",NO);
        jdbc.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,paid_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",NO);
        jdbc.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",NO);
        jdbc.update("UPDATE yshop_user SET status=1 WHERE id=1");
        check("PENDING".equals(flow.handoff(7,1,NO).status()) && wire.delegate.writes==1,"disabled buyer blocks approval");
        jdbc.update("UPDATE yshop_user SET status=0 WHERE id=1");
        wire.delegate.mock.lostAudit=true; wire.delegate.mock.lostReaudit=true; wire.delegate.mock.wmsWrong=true;
        check("PENDING".equals(flow.handoff(7,1,NO).status()),"foreign WMS remains pending");
        try(var c=ds.getConnection()) { c.setAutoCommit(false); check(!flow.cancellationRefundAllowed(c,7,1,NO),"approval claim blocks refund"); c.rollback(); }
        wire.delegate.mock.wmsWrong=false;
        check("WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,NO).status()),"same job readback confirmed");
        check(flow.times(7,1,NO).warehouseObservedAt()!=null && "W1".equals(flow.times(7,1,NO).warehouseJobNo()),"warehouse job and observed time saved");
        flow.handoff(7,1,NO); check(wire.delegate.writes==3,"handoff replay never redispatches");
        reset(jdbc,root);
        var a=new CheckoutQuoteService.QuoteLine(1,2,"A",Map.of(),"jackyun-test-company-0002","2625770019728360448",1,1200,1200L,4L,true,"");
        var b=new CheckoutQuoteService.QuoteLine(2,3,"B",Map.of(),"jackyun-test-company-0002","2629054047417533953",1,300,300L,4L,true,"");
        var snap=new CheckoutQuoteService.Snapshot("RETAIL",null,"NONE",null,9,Map.of(),1L,2,List.of(a,b),2,0,1500,0,1500L,true,"");
        String encoded=json.writeValueAsString(snap);
        jdbc.update("UPDATE cocoflash_checkout_quote SET snapshot_json=?",encoded); jdbc.update("UPDATE cocoflash_purchase_order SET snapshot_json=?",encoded);
        jdbc.update("UPDATE cocoflash_purchase_order_line SET line_json=? WHERE sku_id=1",json.writeValueAsString(a));
        jdbc.update("INSERT INTO cocoflash_purchase_order_line(line_id,order_no,sku_id,line_json) VALUES ('1234567890abcdef1234567890abcdef',?,2,?)",NO,json.writeValueAsString(b));
        var supplier=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures")); supplier.partial=true;
        flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,supplier,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        check("RELEASE_PENDING".equals(flow.submit(7,1,NO,"synthetic-isolated").status()),"two line partial detected");
        String shortages=jdbc.queryForObject("SELECT shortages_json FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO);
        var missing=json.readTree(shortages); check(missing.size()==1 && missing.get(0).path("skuId").asInt()==2 && missing.get(0).path("missingBoxes").asInt()==1,"partial missing one named line");
        check("SHORTAGE".equals(flow.release(7,1,NO).status()),"partial cancellation and restoration");
        check(shortages.equals(jdbc.queryForObject("SELECT shortages_json FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO)),"partial evidence survives release");
        reset(jdbc,root); supplier=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures"));
        supplier.inventory.put("CFH5NG261202A",0);
        flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,supplier,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        check("SHORTAGE".equals(flow.submit(7,1,NO,"synthetic-isolated").status()) && supplier.actions.isEmpty(),"baseline shortage has no sale");
        check(json.readTree(jdbc.queryForObject("SELECT shortages_json FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO)).get(0).path("missingBoxes").asInt()==1,"baseline shortage identifies missing line");
        reset(jdbc,root); supplier=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures"));
        supplier.beforeDispatch=()->jdbc.update("UPDATE cocoflash_purchase_order SET state='CANCEL_REQUESTED',cancel_requested=1 WHERE order_no=?",NO);
        flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,supplier,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        check("CANCEL_REQUESTED".equals(flow.submit(7,1,NO,"synthetic-isolated").status()),"cancel race never opens payment");
        check("CANCELLED".equals(flow.release(7,1,NO).status()),"cancel race releases original");
        reset(jdbc,root); supplier=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures"));
        flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,supplier,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        flow.submit(7,1,NO,"synthetic-isolated");
        jdbc.update("INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,transaction_id,paid_at,created_at) VALUES (?,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS','22222222222222222222222222222222',NOW(3),NOW(3))",NO);
        jdbc.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,paid_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",NO);
        jdbc.update("INSERT INTO cocoflash_mock_refund(refund_no,order_no,purpose,transaction_id,amount_fen,state,completed_at) VALUES (?,?,'CANCEL_FULL','22222222222222222222222222222222',1200,'SUCCESS',NOW(3))",UUID.nameUUIDFromBytes(("CANCEL_FULL:"+NO).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-",""),NO);
        jdbc.update("UPDATE cocoflash_purchase_order SET state='REFUND_PENDING',cancel_requested=1 WHERE order_no=?",NO);
        check("REFUNDED".equals(flow.release(7,1,NO).status()),"complete linked refund and release");
        reset(jdbc,root);
        var base=DecisionAudit.view.snapshot();
        var qualified=new CheckoutQuoteService.Snapshot("STORE","33333333333333333333333333333333","APPROVED",null,base.addressId(),base.address(),base.ruleVersion(),base.wholesaleMinimum(),base.lines(),base.boxes(),base.missingBoxes(),base.goodsFen(),base.freightFen(),base.totalFen(),base.canSubmit(),base.reason());
        String qualifiedJson=json.writeValueAsString(qualified); jdbc.update("UPDATE cocoflash_checkout_quote SET snapshot_json=?",qualifiedJson); jdbc.update("UPDATE cocoflash_purchase_order SET snapshot_json=?",qualifiedJson);
        jdbc.update("INSERT INTO cocoflash_buyer_subject(id,tenant_id,member_id,business_key,business_name,business_name_key,buyer_role,state,valid_until,created_at,updated_at) VALUES ('33333333333333333333333333333333',7,1,'synthetic','Synthetic','synthetic','STORE','ACTIVE',CURRENT_DATE+INTERVAL 2 DAY,NOW(3),NOW(3))");
        jdbc.update("INSERT INTO cocoflash_buyer_application(id,tenant_id,member_id,version,buyer_role,business_key,business_name,contact_name,contact_phone,business_scope,state,reason,subject_id,created_at,updated_at) VALUES ('44444444444444444444444444444444',7,1,1,'STORE','synthetic','Synthetic','Synthetic','000','','APPROVED','','33333333333333333333333333333333',NOW(3),NOW(3))");
        supplier=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures")); flow=new JackyunSaleFlow(ds,new Store(jdbc,json,tx),json,supplier,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        check("WAIT_PAY".equals(flow.submit(7,1,NO,"synthetic-isolated").status()),"qualified store sale held");
        jdbc.update("INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,transaction_id,paid_at,created_at) VALUES (?,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS','22222222222222222222222222222222',NOW(3),NOW(3))",NO);
        jdbc.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,paid_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",NO); jdbc.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",NO);
        jdbc.update("UPDATE cocoflash_buyer_subject SET state='SUSPENDED' WHERE member_id=1");
        check("PENDING".equals(flow.handoff(7,1,NO).status()) && supplier.actions.get(NO).size()==1,"revoked qualification prevents audit");
        jdbc.update("UPDATE cocoflash_buyer_subject SET state='ACTIVE' WHERE member_id=1");
        check("WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,NO).status()),"restored qualification allows same original");
        System.out.println("Observed lifecycle controls completed against disposable MySQL");
    }
}
