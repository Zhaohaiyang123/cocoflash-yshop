package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.sql.Connection;
import java.util.concurrent.*;

public class FlowAudit {
    static final String NO="123456789", ISOLATION="independent-isolated";
    static final String CANCEL="oms.trade.ordercancel", AUDIT="oms.trade.audit.pass", REAUDIT="oms.trade.order.reAudit";
    static final String TXN="22222222222222222222222222222222";
    static final ObjectMapper JSON=new ObjectMapper();
    static final JackyunSaleClient.Statuses DICTIONARY=new JackyunSaleClient.Statuses(1010,1050,4112,5010,1);
    final JackyunLedgerTest.DS ds=new JackyunLedgerTest.DS();
    final JdbcTemplate db=new JdbcTemplate(ds);
    final TransactionTemplate tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
    final JackyunSaleFlowTest.Store store=new JackyunSaleFlowTest.Store(db,JSON,tx);
    FixtureSupplier supplier;
    JackyunSaleFlow flow;
    final Path root;

    FlowAudit(Path root) { this.root=root; }
    void fresh() throws Exception {
        JackyunSaleFlowTest.reset(db,root);
        supplier=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures"));
        flow=new JackyunSaleFlow(ds,store,JSON,supplier,DICTIONARY,"worker");
    }
    JackyunSaleFlow another() { return new JackyunSaleFlow(ds,store,JSON,supplier,DICTIONARY,"worker"); }
    String state() { return db.queryForObject("SELECT state FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO); }
    String phase() { return db.queryForObject("SELECT phase FROM cocoflash_jky_sale WHERE source_no=?",String.class,NO); }
    int rows(String table) { return db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class); }
    int count(String action) { return supplier.actions.getOrDefault(NO,java.util.Map.of()).getOrDefault(action,0); }
    void hold() throws Exception {
        if(!"WAIT_PAY".equals(flow.submit(7,1,NO,ISOLATION).status()) || !"HELD".equals(phase()) || rows("cocoflash_jky_sale_sku_guard")!=1)
            throw new AssertionError("held original setup");
    }
    void cancelRequested() { db.update("UPDATE cocoflash_purchase_order SET state='CANCEL_PENDING_PAYMENT_CHECK',cancel_requested=1 WHERE order_no=?",NO); }
    void writePaid() {
        db.update("INSERT INTO cocoflash_mock_wechat_trade SELECT source_no,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS',?,held_observed_at,held_observed_at FROM cocoflash_jky_sale WHERE source_no=?",TXN,NO);
        db.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,NOW(3) FROM cocoflash_mock_wechat_trade WHERE order_no=?",NO);
    }
    void paidReady() { writePaid(); db.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",NO); }
    void refundPending() { db.update("UPDATE cocoflash_purchase_order SET state='REFUND_PENDING' WHERE order_no=?",NO); }
    boolean refundFollowsUnpaidRelease() throws Exception {
        hold(); cancelRequested();
        if(!"CANCELLED".equals(flow.release(7,1,NO).status()) || !"RELEASED".equals(phase()) || count(CANCEL)!=1)
            throw new AssertionError("unpaid release setup");
        writePaid(); refundPending();
        var result=another().reconcile(7,1,NO);
        System.out.printf("RAW restart projection: purchase=%s journal=%s refundRows=%d commands=%d%n",state(),phase(),rows("cocoflash_mock_refund"),count(CANCEL));
        return !"REFUNDED".equals(result.status()) && !"REFUNDED".equals(state()) && count(CANCEL)==1;
    }
    boolean refundConditionChangesInFlight() throws Exception {
        hold(); cancelRequested();
        supplier.beforeDispatch=()->{writePaid();refundPending();};
        var result=flow.release(7,1,NO);
        System.out.printf("RAW cancel race: purchase=%s journal=%s receiptRows=%d refundRows=%d cancels=%d%n",state(),phase(),rows("cocoflash_payment_receipt"),rows("cocoflash_mock_refund"),count(CANCEL));
        return !"REFUNDED".equals(result.status()) && !"REFUNDED".equals(state()) && count(CANCEL)==1;
    }
    boolean cancellationConditionChangesInFlight() throws Exception {
        hold(); cancelRequested();
        supplier.beforeDispatch=this::writePaid;
        var result=flow.release(7,1,NO);
        System.out.printf("RAW late receipt: purchase=%s journal=%s receiptRows=%d refundRows=%d cancels=%d%n",state(),phase(),rows("cocoflash_payment_receipt"),rows("cocoflash_mock_refund"),count(CANCEL));
        return !"CANCELLED".equals(result.status()) && !"CANCELLED".equals(state()) && count(CANCEL)==1;
    }
    static void expectLatch(CountDownLatch latch) {
        try { if(!latch.await(30,TimeUnit.SECONDS)) throw new AssertionError("latch timeout"); }
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
    }
    boolean approvalWinsReleaseGuard() throws Exception {
        hold(); paidReady();
        var inDispatch=new CountDownLatch(1);
        var checked=new CountDownLatch(1);
        var pool=Executors.newSingleThreadExecutor();
        try {
            supplier.beforeDispatch=()->{inDispatch.countDown();expectLatch(checked);};
            var approval=pool.submit(()->another().handoff(7,1,NO));
            expectLatch(inDispatch);
            boolean denied;
            try(var c=ds.getConnection()) {
                c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
                c.setAutoCommit(false);
                denied=!flow.cancellationRefundAllowed(c,7,1,NO);
                c.rollback();
            } finally {checked.countDown();}
            return denied && "WAREHOUSE_CONFIRMED".equals(approval.get(5,TimeUnit.SECONDS).status())
                && count(AUDIT)==1 && count(REAUDIT)==1 && count(CANCEL)==0;
        } finally {checked.countDown();pool.shutdownNow();}
    }
    boolean refundWinsApprovalRace() throws Exception {
        hold(); paidReady();
        var pool=Executors.newSingleThreadExecutor();
        try(var c=ds.getConnection()) {
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            c.setAutoCommit(false);
            if(!flow.cancellationRefundAllowed(c,7,1,NO)) return false;
            var callerStarted=new CountDownLatch(1);
            var approval=pool.submit(()->{callerStarted.countDown();return another().handoff(7,1,NO);});
            expectLatch(callerStarted);
            try {approval.get(275,TimeUnit.MILLISECONDS); return false;}
            catch(TimeoutException expected) { }
            try(var st=c.createStatement()) {st.executeUpdate("UPDATE cocoflash_purchase_order SET state='REFUND_PENDING'");}
            c.commit();
            return "PENDING".equals(approval.get(5,TimeUnit.SECONDS).status())
                && count(AUDIT)==0 && count(REAUDIT)==0 && count(CANCEL)==0 && rows("cocoflash_jky_sale_sku_guard")==1;
        } finally {pool.shutdownNow();}
    }
    boolean exactDeadlineAndNoAmbientTransaction() throws Exception {
        hold();
        LocalDateTime held=flow.times(7,1,NO).heldObservedAt();
        var initial=db.queryForObject("SELECT payment_deadline FROM cocoflash_purchase_order",LocalDateTime.class);
        db.update("UPDATE cocoflash_purchase_order SET state='LOCK_PENDING',payment_deadline=NULL");
        boolean reopened="WAIT_PAY".equals(another().reconcile(7,1,NO).status());
        var recovered=db.queryForObject("SELECT payment_deadline FROM cocoflash_purchase_order",LocalDateTime.class);
        int calls=supplier.methods.size();
        Boolean denied=tx.execute(x->{
            try {flow.reconcile(7,1,NO);return false;}
            catch(IllegalStateException e){return "NETWORK_IN_TRANSACTION".equals(e.getMessage());}
            catch(Exception e){throw new AssertionError(e);}
        });
        return held.plusMinutes(15).equals(initial) && recovered.equals(initial) && reopened && Boolean.TRUE.equals(denied)
            && supplier.methods.size()==calls && count("oms.trade.ordercreate")==1;
    }
    boolean lostReadRemainsUnknownThenRecovers() throws Exception {
        supplier.failAfterCommit="oms.trade.ordercreate";
        var first=flow.submit(7,1,NO,ISOLATION);
        if(!"PENDING".equals(first.status()) || !"RECONCILE".equals(phase()) || !"LOCK_PENDING".equals(state())) return false;
        return "WAIT_PAY".equals(another().reconcile(7,1,NO).status())
            && "WAIT_PAY".equals(flow.submit(7,1,NO,ISOLATION).status()) && count("oms.trade.ordercreate")==1;
    }
    boolean shortageReplayAfterCrash() throws Exception {
        supplier.inventory.put("CFH5NG261202A",0);
        if(!"SHORTAGE".equals(flow.submit(7,1,NO,ISOLATION).status()) || !"ABANDONED".equals(phase())) return false;
        db.update("UPDATE cocoflash_purchase_order SET state='LOCK_PENDING',shortages_json='[]'");
        var replay=another().submit(7,1,NO,ISOLATION);
        var repaired=another().reconcile(7,1,NO);
        System.out.printf("RAW shortage replay: submit=%s reconcile=%s supplierWrites=%d%n",replay.status(),repaired.status(),supplier.actions.size());
        return "SHORTAGE".equals(replay.status()) && "SHORTAGE".equals(repaired.status()) && supplier.actions.isEmpty();
    }
    boolean quotaAndWmsIdentity() throws Exception {
        hold();paidReady();
        db.update("UPDATE yshop_user SET status=1 WHERE id=1");
        if(!"PENDING".equals(another().handoff(7,1,NO).status()) || count(AUDIT)!=0) return false;
        db.update("UPDATE yshop_user SET status=0 WHERE id=1");
        supplier.wrongWms=true;
        supplier.dropAudit=true;
        supplier.dropSubmit=true;
        if(!"PENDING".equals(another().handoff(7,1,NO).status()) || !"SUBMITTED".equals(phase())
                || rows("cocoflash_jky_sale_sku_guard")!=1 || flow.times(7,1,NO).warehouseJobNo()!=null) return false;
        supplier.wrongWms=false;
        var okay=another().handoff(7,1,NO);
        var times=flow.times(7,1,NO);
        return "WAREHOUSE_CONFIRMED".equals(okay.status()) && times.warehouseJobNo().equals(supplier.byOriginal.get(NO).job())
            && !times.warehouseObservedAt().isBefore(times.heldObservedAt()) && rows("cocoflash_jky_sale_sku_guard")==0
            && count(AUDIT)==1 && count(REAUDIT)==1 && count(CANCEL)==0;
    }
    static String cancellationRefundNo() {
        return java.util.UUID.nameUUIDFromBytes(("CANCEL_FULL:"+NO).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-","");
    }
    boolean checkoutRefundIdentity(boolean exact) throws Exception {
        hold(); writePaid(); refundPending();
        String id=exact?cancellationRefundNo():"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        if(!exact && id.equals(cancellationRefundNo())) throw new AssertionError("need a distinct id");
        db.update("INSERT INTO cocoflash_mock_refund VALUES (?,?,'CANCEL_FULL',?,1200,'SUCCESS',NOW(3))",id,NO,TXN);
        var result=flow.release(7,1,NO);
        System.out.printf("RAW refund identity: exact=%s purchase=%s journal=%s refundRows=%d cancels=%d%n",
            exact,state(),phase(),rows("cocoflash_mock_refund"),count(CANCEL));
        return exact
            ? "REFUNDED".equals(result.status()) && "RELEASED".equals(phase()) && count(CANCEL)==1 && rows("cocoflash_jky_sale_sku_guard")==0
            : !"REFUNDED".equals(result.status()) && "HELD".equals(phase()) && count(CANCEL)==0 && rows("cocoflash_jky_sale_sku_guard")==1;
    }
    boolean legitimateCancelBeforeSupplierClaim() throws Exception {
        var cancelOnRead=new java.util.concurrent.atomic.AtomicBoolean(true);
        var transport=new JackyunTradeService.Transport() {
            public com.fasterxml.jackson.databind.JsonNode call(String method,com.fasterxml.jackson.databind.node.ObjectNode body) throws java.io.IOException {
                if(cancelOnRead.compareAndSet(true,false)) tx.execute(x->store.requestCancel(7,1,NO));
                return supplier.call(method,body);
            }
            public com.fasterxml.jackson.databind.JsonNode authorizedCall(String method,com.fasterxml.jackson.databind.node.ObjectNode body,String original,String trade) throws java.io.IOException {
                return supplier.authorizedCall(method,body,original,trade);
            }
        };
        var cancelFlow=new JackyunSaleFlow(ds,store,JSON,transport,DICTIONARY,"worker");
        var submitted=cancelFlow.submit(7,1,NO,ISOLATION);
        var release=cancelFlow.release(7,1,NO);
        var check=cancelFlow.reconcile(7,1,NO);
        System.out.printf("RAW cancel before claim: submit=%s release=%s reconcile=%s purchase=%s journal=%s commands=%d guards=%d%n",
            submitted.status(),release.status(),check.status(),state(),phase(),rows("cocoflash_jky_sale_command"),rows("cocoflash_jky_sale_sku_guard"));
        return "CANCELLED".equals(state()) && rows("cocoflash_jky_sale_command")==0 && rows("cocoflash_jky_sale_sku_guard")==0 && supplier.actions.isEmpty();
    }
    boolean simultaneousDuplicate() throws Exception {
        var dispatch=new CountDownLatch(1);
        var duplicateDone=new CountDownLatch(1);
        var pool=Executors.newSingleThreadExecutor();
        try {
            JackyunTradeService.Transport paused=new JackyunTradeService.Transport() {
                public com.fasterxml.jackson.databind.JsonNode call(String method,com.fasterxml.jackson.databind.node.ObjectNode body) throws java.io.IOException { return supplier.call(method,body); }
                public com.fasterxml.jackson.databind.JsonNode authorizedCall(String method,com.fasterxml.jackson.databind.node.ObjectNode body,String source,String trade) throws java.io.IOException {
                    dispatch.countDown(); expectLatch(duplicateDone); return supplier.authorizedCall(method,body,source,trade);
                }
            };
            var pausedFlow=new JackyunSaleFlow(ds,store,JSON,paused,DICTIONARY,"worker");
            var active=pool.submit(()->pausedFlow.submit(7,1,NO,ISOLATION));
            expectLatch(dispatch);
            boolean pending;
            try {
                pending="DISPATCHING".equals(phase())
                    && "PENDING".equals(another().submit(7,1,NO,ISOLATION).status())
                    && "PENDING".equals(another().reconcile(7,1,NO).status())
                    && rows("cocoflash_jky_sale_command")==1 && rows("cocoflash_jky_sale_sku_guard")==1;
            } finally {duplicateDone.countDown();}
            return pending && "WAIT_PAY".equals(active.get(30,TimeUnit.SECONDS).status())
                && count("oms.trade.ordercreate")==1 && rows("cocoflash_jky_sale_command")==1;
        } finally {duplicateDone.countDown();pool.shutdownNow();}
    }
    boolean partialEvidenceAndRestoration() throws Exception {
        var base=co.yixiang.yshop.module.order.service.cocoflash.DecisionAudit.view.snapshot();
        var line=base.lines().get(0);
        var second=new CheckoutQuoteService.QuoteLine(2,3,"Second",java.util.Map.of(),"jackyun-test-company-0002","2629054047417533953",1,300,300L,4L,true,"");
        var snap=new CheckoutQuoteService.Snapshot("RETAIL",null,"NONE",null,base.addressId(),base.address(),base.ruleVersion(),base.wholesaleMinimum(),java.util.List.of(line,second),2,0,1500,0,1500L,true,"");
        db.update("UPDATE cocoflash_checkout_quote SET snapshot_json=?",JSON.writeValueAsString(snap));
        db.update("UPDATE cocoflash_purchase_order SET snapshot_json=?",JSON.writeValueAsString(snap));
        db.update("INSERT INTO cocoflash_purchase_order_line VALUES ('1234567890abcdef1234567890abcdef',?,2,?)",NO,JSON.writeValueAsString(second));
        supplier.partial=true;
        var result=flow.submit(7,1,NO,ISOLATION);
        if(!"RELEASE_PENDING".equals(result.status()) || rows("cocoflash_jky_sale_sku_guard")!=2 || store.get(7,1,NO).canPay()) return false;
        var saved=store.get(7,1,NO).shortages();
        if(saved.size()!=1 || saved.get(0).skuId()!=2 || saved.get(0).lockedBoxes()!=0 || saved.get(0).missingBoxes()!=1) return false;
        supplier.dropCancel=true;
        return "SHORTAGE".equals(another().release(7,1,NO).status()) && rows("cocoflash_jky_sale_sku_guard")==0
            && store.get(7,1,NO).shortages().equals(saved) && count(CANCEL)==1 && "RELEASED".equals(phase());
    }
    boolean paidAtCutoff(boolean before) throws Exception {
        hold();
        db.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF',payment_deadline=NOW(3)-INTERVAL 1 SECOND");
        db.update("UPDATE cocoflash_jky_sale s JOIN cocoflash_purchase_order p ON p.order_no=s.source_no SET s.held_observed_at=DATE_SUB(p.payment_deadline,INTERVAL 15 MINUTE),s.created_at=DATE_SUB(p.payment_deadline,INTERVAL 16 MINUTE)");
        db.update("UPDATE cocoflash_jky_sale_command c JOIN cocoflash_jky_sale s ON s.source_no=c.source_no SET c.claimed_at=s.held_observed_at WHERE c.action='CREATE'");
        db.update("""
            INSERT INTO cocoflash_mock_wechat_trade
            SELECT order_no,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,
                'SUCCESS',?,payment_deadline - INTERVAL ? MICROSECOND,payment_deadline - INTERVAL 2 SECOND
            FROM cocoflash_purchase_order
            """,TXN,before?1000:0);
        db.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,NOW(3) FROM cocoflash_mock_wechat_trade");
        var result=flow.handoff(7,1,NO);
        return before
            ? "WAREHOUSE_CONFIRMED".equals(result.status()) && count(AUDIT)==1 && count(REAUDIT)==1
            : "PENDING".equals(result.status()) && "HELD".equals(phase()) && count(AUDIT)==0 && count(REAUDIT)==0;
    }
    boolean abandonWithForeignSaleEvidence() throws Exception {
        if(!legitimateCancelBeforeSupplierClaim()) throw new AssertionError("need a genuine prior abandonment");
        db.update("UPDATE cocoflash_jky_sale SET trade_no='FOREIGN-SALE',trade_id='991133',held_observed_at=NOW(3) WHERE source_no=?",NO);
        var response=another().reconcile(7,1,NO);
        System.out.printf("RAW abandoned contradiction: result=%s purchase=%s journal=%s commands=%d%n",response.status(),state(),phase(),rows("cocoflash_jky_sale_command"));
        return "PENDING".equals(response.status()) && !"CANCELLED".equals(state()) && supplier.actions.isEmpty();
    }
    boolean abandonRecoversAfterTransientConflict() throws Exception {
        if(!legitimateCancelBeforeSupplierClaim()) throw new AssertionError("need a genuine prior abandonment");
        db.update("INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,created_at) VALUES (?,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'CLOSED',NOW(3))",NO);
        var disputed=another().reconcile(7,1,NO);
        String pendingState=state();
        db.update("DELETE FROM cocoflash_mock_wechat_trade");
        var repaired=another().reconcile(7,1,NO);
        System.out.printf("RAW abandoned repaired: disputed=%s pendingState=%s repaired=%s final=%s journal=%s commands=%d%n",disputed.status(),pendingState,repaired.status(),state(),phase(),rows("cocoflash_jky_sale_command"));
        return "PENDING".equals(disputed.status()) && "CANCELLED".equals(repaired.status()) && "CANCELLED".equals(state()) && supplier.actions.isEmpty();
    }
    boolean releaseWithMissingRemoteIdentity() throws Exception {
        hold(); cancelRequested();
        if(!"CANCELLED".equals(flow.release(7,1,NO).status()) || !"RELEASED".equals(phase())) throw new AssertionError("need a proven release");
        db.update("UPDATE cocoflash_jky_sale SET trade_no=NULL,trade_id=NULL,observation_json=JSON_SET(observation_json,'$.tradeNo',NULL,'$.tradeId',NULL) WHERE source_no=?",NO);
        var response=another().reconcile(7,1,NO);
        System.out.printf("RAW lost remote identity: result=%s purchase=%s journal=%s cancels=%d%n",response.status(),state(),phase(),count(CANCEL));
        return "PENDING".equals(response.status()) && !"CANCELLED".equals(state()) && count(CANCEL)==1;
    }
    boolean legitimateClosedWithNoRefund() throws Exception {
        hold(); cancelRequested();
        db.update("INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,created_at) VALUES (?,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'CLOSED',NOW(3)-INTERVAL 1 SECOND)",NO);
        var released=flow.release(7,1,NO);
        return "CANCELLED".equals(released.status()) && "CANCELLED".equals(another().reconcile(7,1,NO).status())
            && "RELEASED".equals(phase()) && count(CANCEL)==1 && rows("cocoflash_mock_refund")==0;
    }
    boolean lateCompleteRefundCanRecover() throws Exception {
        hold(); cancelRequested();
        supplier.beforeDispatch=()->{writePaid();refundPending();};
        var pending=flow.release(7,1,NO);
        if(!"PENDING".equals(pending.status()) || !"REFUND_PENDING".equals(state()) || !"RELEASED".equals(phase())) return false;
        db.update("INSERT INTO cocoflash_mock_refund VALUES (?,?,'CANCEL_FULL',?,1200,'SUCCESS',NOW(3))",cancellationRefundNo(),NO,TXN);
        return "REFUNDED".equals(another().reconcile(7,1,NO).status()) && "REFUNDED".equals(state()) && count(CANCEL)==1;
    }
    boolean refundTimeInvalidatedAfterRelease() throws Exception {
        if(!checkoutRefundIdentity(true)) return false;
        db.update("UPDATE cocoflash_mock_refund SET completed_at=NOW(3)+INTERVAL 2 DAY");
        var pending=another().reconcile(7,1,NO);
        if(!"PENDING".equals(pending.status()) || !"REFUND_PENDING".equals(state())) return false;
        db.update("UPDATE cocoflash_mock_refund SET completed_at=NOW(3)");
        return "REFUNDED".equals(another().reconcile(7,1,NO).status()) && count(CANCEL)==1;
    }
    boolean firstPartialEvidenceRetainedAndVerified() throws Exception {
        if(!partialEvidenceAndRestoration()) return false;
        String first= db.queryForObject("SELECT partial_observation_json FROM cocoflash_jky_sale",String.class);
        if(first==null || !"PARTIAL".equals(JSON.readTree(first).path("state").asText())) return false;
        try(var c=ds.getConnection();var st=c.createStatement()) {
            var migration=java.nio.file.Files.readString(root.resolve("yshop-drink-boot3/sql/cocoflash/024_jackyun_sale_times.sql"));
            for(String p:migration.split(";")) if(!p.isBlank()) st.execute(p);
        }
        if(!first.equals(db.queryForObject("SELECT partial_observation_json FROM cocoflash_jky_sale",String.class))) return false;
        db.update("UPDATE cocoflash_jky_sale SET partial_observation_json=JSON_SET(partial_observation_json,'$.deltas[1].locked',1)");
        var result=another().reconcile(7,1,NO);
        boolean blocked="PENDING".equals(result.status()) && "RELEASE_PENDING".equals(state()) && count(CANCEL)==1;
        db.update("UPDATE cocoflash_jky_sale SET partial_observation_json=? WHERE source_no=?",first,NO);
        var repaired=another().reconcile(7,1,NO);
        return blocked && "SHORTAGE".equals(repaired.status()) && "SHORTAGE".equals(state()) && count(CANCEL)==1;
    }
    public static void main(String[] args) throws Exception {
        var audit=new FlowAudit(Path.of(args[0]));
        audit.fresh();
        String scenario=args[1];
        boolean okay=switch(scenario) {
            case "abandon-foreign-evidence" -> audit.abandonWithForeignSaleEvidence();
            case "abandon-transient-conflict" -> audit.abandonRecoversAfterTransientConflict();
            case "release-missing-identity" -> audit.releaseWithMissingRemoteIdentity();
            case "legitimate-closed" -> audit.legitimateClosedWithNoRefund();
            case "exact-late-refund" -> audit.lateCompleteRefundCanRecover();
            case "refund-time-projection" -> audit.refundTimeInvalidatedAfterRelease();
            case "partial-durable-guard" -> audit.firstPartialEvidenceRetainedAndVerified();
            case "duplicate-dispatch" -> audit.simultaneousDuplicate();
            case "partial-readback" -> audit.partialEvidenceAndRestoration();
            case "paid-at-deadline" -> audit.paidAtCutoff(false);
            case "paid-one-ms-before" -> audit.paidAtCutoff(true);
            case "real-refund-id" -> audit.checkoutRefundIdentity(true);
            case "wrong-refund-id" -> audit.checkoutRefundIdentity(false);
            case "cancel-before-claim" -> audit.legitimateCancelBeforeSupplierClaim();
            case "refund-restart" -> audit.refundFollowsUnpaidRelease();
            case "refund-in-flight" -> audit.refundConditionChangesInFlight();
            case "receipt-in-flight" -> audit.cancellationConditionChangesInFlight();
            case "approval-first" -> audit.approvalWinsReleaseGuard();
            case "refund-first" -> audit.refundWinsApprovalRace();
            case "deadline-and-boundary" -> audit.exactDeadlineAndNoAmbientTransaction();
            case "lost-read" -> audit.lostReadRemainsUnknownThenRecovers();
            case "shortage-restart" -> audit.shortageReplayAfterCrash();
            case "qualification-wms" -> audit.quotaAndWmsIdentity();
            default -> throw new IllegalArgumentException(scenario);
        };
        System.out.printf("%s %s%n",okay?"EXPECTED":"COUNTEREXAMPLE",scenario);
        if(!okay) System.exit(1);
    }
}
