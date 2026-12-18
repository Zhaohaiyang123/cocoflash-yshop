package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.concurrent.*;

/** Synthetic provider, isolated database and a paused original worker; no network. */
public final class InterruptedRecoveryAudit extends FlowAudit {
    InterruptedRecoveryAudit(Path root) { super(root); }
    private final class Gate implements JackyunTradeService.Transport {
        final String action; final CountDownLatch applied=new CountDownLatch(1), resume=new CountDownLatch(1);
        Gate(String action) { this.action=action; }
        public JsonNode call(String method,ObjectNode body) throws IOException { return supplier.call(method,body); }
        public JsonNode authorizedCall(String method,ObjectNode body,String source,String trade) throws IOException {
            var result=supplier.authorizedCall(method,body,source,trade);
            if(action.equals(method)) { applied.countDown(); try { if(!resume.await(30,TimeUnit.SECONDS)) throw new IOException("TEST_GATE_TIMEOUT"); } catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("TEST_GATE_INTERRUPTED"); } }
            return result;
        }
    }
    private JackyunSaleFlow gated(Gate gate) { return new JackyunSaleFlow(ds,store,JSON,gate,DICTIONARY,"worker"); }
    private boolean interrupted(String action) throws Exception {
        if (!"oms.trade.ordercreate".equals(action)) { hold(); if(!CANCEL.equals(action)) paidReady(); }
        if (REAUDIT.equals(action)) {
            var client=new JackyunTradeService(new JackyunOrderLedger(ds),supplier,DICTIONARY,"worker",new JackyunPurchaseAuthorizer(7,1,"worker",JSON));
            if(client.act(NO,JackyunSaleClient.Action.AUDIT).outcome()!=JackyunTradeService.Outcome.RECONCILED) throw new AssertionError("audit setup");
        }
        if(CANCEL.equals(action)) cancelRequested();
        Gate gate=new Gate(action); var original=gated(gate); var pool=Executors.newSingleThreadExecutor();
        try {
            Future<JackyunSaleFlow.Result> worker=pool.submit(() -> switch(action) {
                case "oms.trade.ordercreate" -> original.submit(7,1,NO,ISOLATION);
                case CANCEL -> original.release(7,1,NO);
                default -> original.handoff(7,1,NO);
            });
            if(!gate.applied.await(20,TimeUnit.SECONDS) || !"DISPATCHING".equals(phase())) return false;
            Timestamp claim=db.queryForObject("SELECT claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action=?",Timestamp.class,NO,switch(action){case "oms.trade.ordercreate"->"CREATE"; case CANCEL->"CANCEL";case AUDIT->"AUDIT";default->"REAUDIT";});
            var recovered=another().reconcile(7,1,NO); String seen=phase();
            String expected=switch(action){case "oms.trade.ordercreate"->"HELD";case CANCEL->"RELEASED";case AUDIT->"REVIEWED";default->"SUBMITTED";};
            boolean one=count(action)==1 && expected.equals(seen);
            if("oms.trade.ordercreate".equals(action)) one &= "WAIT_PAY".equals(recovered.status()) && claim.toLocalDateTime().plusMinutes(15).equals(db.queryForObject("SELECT payment_deadline FROM cocoflash_purchase_order WHERE order_no=?",Timestamp.class,NO).toLocalDateTime());
            gate.resume.countDown(); worker.get(20,TimeUnit.SECONDS);
            boolean staleCannotAdvance=count(action)==1 && expected.equals(phase());
            if(AUDIT.equals(action) || REAUDIT.equals(action)) {
                var finalResult=another().handoff(7,1,NO);
                staleCannotAdvance &= "WAREHOUSE_CONFIRMED".equals(finalResult.status()) && count(AUDIT)==1 && count(REAUDIT)==1;
            }
            System.out.printf("RAW action=%s recovered=%s phase=%s writes=%d fenced=%s%n",action,recovered.status(),seen,count(action),staleCannotAdvance);
            return one && staleCannotAdvance;
        } finally { gate.resume.countDown(); pool.shutdownNow(); }
    }
    private boolean corruptClaim() throws Exception {
        Gate gate=new Gate("oms.trade.ordercreate"); var pool=Executors.newSingleThreadExecutor();
        try {
            var worker=pool.submit(()->gated(gate).submit(7,1,NO,ISOLATION));
            if(!gate.applied.await(20,TimeUnit.SECONDS)) return false;
            String owner=db.queryForObject("SELECT owner_token FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",String.class,NO);
            int before=supplier.methods.size(); db.update("UPDATE cocoflash_jky_sale_command SET actor_id='foreign' WHERE source_no=? AND action='CREATE'",NO);
            var bad=another().reconcile(7,1,NO); boolean refused="PENDING".equals(bad.status()) && "DISPATCHING".equals(phase()) && supplier.methods.size()==before;
            db.update("UPDATE cocoflash_jky_sale_command SET actor_id='worker',owner_token=REPEAT('a',32) WHERE source_no=? AND action='CREATE'",NO);
            db.update("UPDATE cocoflash_jky_sale_command SET owner_token=? WHERE source_no=? AND action='CREATE'",owner,NO);
            var repaired=another().reconcile(7,1,NO); gate.resume.countDown(); worker.get(20,TimeUnit.SECONDS);
            System.out.printf("RAW damaged=%s repaired=%s writes=%d%n",bad.status(),repaired.status(),count("oms.trade.ordercreate"));
            return refused && "WAIT_PAY".equals(repaired.status()) && count("oms.trade.ordercreate")==1;
        } finally { gate.resume.countDown(); pool.shutdownNow(); }
    }
    private boolean changedEvidenceDuringRead(boolean preflight) throws Exception {
        Gate gate=new Gate("oms.trade.ordercreate"); var pool=Executors.newFixedThreadPool(2);
        var readStarted=new CountDownLatch(1); var finishRead=new CountDownLatch(1);
        try {
            var worker=pool.submit(()->gated(gate).submit(7,1,NO,ISOLATION));
            if(!gate.applied.await(30,TimeUnit.SECONDS)) return false;
            String token=preflight ? db.queryForObject("SELECT preflight_owner FROM cocoflash_jky_sale WHERE source_no=?",String.class,NO) : db.queryForObject("SELECT owner_token FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",String.class,NO);
            JackyunTradeService.Transport readGate=new JackyunTradeService.Transport() {
                boolean blocked;
                public JsonNode call(String method,ObjectNode body) throws IOException {
                    var result=supplier.call(method,body);
                    if(!blocked && "oms.trade.fullinfoget".equals(method)) { blocked=true; readStarted.countDown(); try { if(!finishRead.await(30,TimeUnit.SECONDS)) throw new IOException("TEST_READ_TIMEOUT"); } catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);} }
                    return result;
                }
                public JsonNode authorizedCall(String method,ObjectNode body,String source,String trade) throws IOException { throw new AssertionError("read recovery must not write"); }
            };
            var reader=new JackyunSaleFlow(ds,store,JSON,readGate,DICTIONARY,"worker");
            var recovery=pool.submit(()->reader.reconcile(7,1,NO));
            if(!readStarted.await(30,TimeUnit.SECONDS)) return false;
            String other="a".repeat(32).equals(token)?"b".repeat(32):"a".repeat(32);
            if(preflight) db.update("UPDATE cocoflash_jky_sale SET preflight_owner=? WHERE source_no=?",other,NO);
            else db.update("UPDATE cocoflash_jky_sale_command SET owner_token=? WHERE source_no=? AND action='CREATE'",other,NO);
            finishRead.countDown(); var blocked=recovery.get(30,TimeUnit.SECONDS); boolean stillPending="PENDING".equals(blocked.status()) && "DISPATCHING".equals(phase());
            if(preflight) db.update("UPDATE cocoflash_jky_sale SET preflight_owner=? WHERE source_no=?",token,NO);
            else db.update("UPDATE cocoflash_jky_sale_command SET owner_token=? WHERE source_no=? AND action='CREATE'",token,NO);
            var repaired=another().reconcile(7,1,NO); gate.resume.countDown(); worker.get(30,TimeUnit.SECONDS);
            System.out.printf("RAW changedDuringRead=%s phaseHeld=%s repaired=%s createCount=%d%n",blocked.status(),stillPending,repaired.status(),count("oms.trade.ordercreate"));
            return stillPending && "WAIT_PAY".equals(repaired.status()) && count("oms.trade.ordercreate")==1;
        } finally {finishRead.countDown();gate.resume.countDown();pool.shutdownNow();}
    }
    private boolean expiredClaim() throws Exception {
        Gate gate=new Gate("oms.trade.ordercreate"); var pool=Executors.newSingleThreadExecutor();
        try {
            var worker=pool.submit(()->gated(gate).submit(7,1,NO,ISOLATION));
            if(!gate.applied.await(30,TimeUnit.SECONDS)) return false;
            db.update("UPDATE cocoflash_jky_sale SET created_at=NOW(3)-INTERVAL 20 MINUTE WHERE source_no=?",NO);
            db.update("UPDATE cocoflash_jky_sale_command SET claimed_at=NOW(3)-INTERVAL 16 MINUTE WHERE source_no=? AND action='CREATE'",NO);
            Timestamp claim=db.queryForObject("SELECT claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",Timestamp.class,NO);
            var recovered=another().reconcile(7,1,NO); var view=store.get(7,1,NO);
            gate.resume.countDown(); worker.get(30,TimeUnit.SECONDS);
            System.out.printf("RAW expired result=%s canPay=%s deadline=%s createCount=%d%n",recovered.status(),view.canPay(),view.paymentDeadline(),count("oms.trade.ordercreate"));
            return "WAIT_PAY".equals(recovered.status()) && !view.canPay() && claim.toLocalDateTime().plusMinutes(15).equals(view.paymentDeadline()) && count("oms.trade.ordercreate")==1;
        } finally {gate.resume.countDown();pool.shutdownNow();}
    }
    private boolean normalFirstObservation() throws Exception {
        Gate gate=new Gate("oms.trade.ordercreate"); var pool=Executors.newSingleThreadExecutor();
        try {
            var worker=pool.submit(()->gated(gate).submit(7,1,NO,ISOLATION));
            if(!gate.applied.await(30,TimeUnit.SECONDS)) return false;
            Timestamp claim=db.queryForObject("SELECT claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",Timestamp.class,NO);
            Thread.sleep(50); gate.resume.countDown(); var result=worker.get(30,TimeUnit.SECONDS);
            var times=flow.times(7,1,NO);
            System.out.printf("RAW normal result=%s claimed=%s observed=%s%n",result.status(),claim,times.heldObservedAt());
            return "WAIT_PAY".equals(result.status()) && times.heldObservedAt().isAfter(claim.toLocalDateTime()) && times.heldObservedAt().plusMinutes(15).equals(store.get(7,1,NO).paymentDeadline());
        } finally {gate.resume.countDown();pool.shutdownNow();}
    }
    private boolean badRecoveryEvidence(String kind) throws Exception {
        Gate gate=new Gate("oms.trade.ordercreate"); var pool=Executors.newSingleThreadExecutor();
        try {
            var worker=pool.submit(()->gated(gate).submit(7,1,NO,ISOLATION));
            if(!gate.applied.await(30,TimeUnit.SECONDS)) return false;
            var command=db.queryForMap("SELECT actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",NO);
            String baseline=db.queryForObject("SELECT baseline_json FROM cocoflash_jky_sale WHERE source_no=?",String.class,NO);
            int before=supplier.methods.size();
            if("missing-command".equals(kind)) db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",NO);
            else if("wrong-baseline".equals(kind)) db.update("UPDATE cocoflash_jky_sale SET baseline_json=JSON_SET(baseline_json,'$[0].skuId','2629054047417533953') WHERE source_no=?",NO);
            else supplier.failRead=true;
            var uncertain=another().reconcile(7,1,NO);
            boolean blocked="PENDING".equals(uncertain.status()) && "DISPATCHING".equals(phase()) && ("dropped-read".equals(kind) || supplier.methods.size()==before);
            if("missing-command".equals(kind)) db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) VALUES (?,'CREATE',?,?,?)",NO,command.get("actor_id"),command.get("owner_token"),command.get("claimed_at"));
            else if("wrong-baseline".equals(kind)) db.update("UPDATE cocoflash_jky_sale SET baseline_json=? WHERE source_no=?",baseline,NO);
            else supplier.failRead=false;
            var repaired=another().submit(7,1,NO,ISOLATION); gate.resume.countDown(); worker.get(30,TimeUnit.SECONDS);
            System.out.printf("RAW %s blocked=%s repaired=%s creates=%d%n",kind,blocked,repaired.status(),count("oms.trade.ordercreate"));
            return blocked && "WAIT_PAY".equals(repaired.status()) && count("oms.trade.ordercreate")==1;
        } finally {gate.resume.countDown();pool.shutdownNow();}
    }
    public static void main(String[] args) throws Exception {
        var t=new InterruptedRecoveryAudit(Path.of(args[0])); t.fresh();
        boolean okay=switch(args[1]) { case "create" -> t.interrupted("oms.trade.ordercreate"); case "cancel" -> t.interrupted(CANCEL); case "audit" -> t.interrupted(AUDIT); case "reaudit" -> t.interrupted(REAUDIT); case "corrupt-claim" -> t.corruptClaim(); case "token-changed-during-read" -> t.changedEvidenceDuringRead(false); case "preflight-changed-during-read" -> t.changedEvidenceDuringRead(true); case "expired-claim" -> t.expiredClaim(); case "normal-observation" -> t.normalFirstObservation(); case "missing-command", "wrong-baseline", "dropped-read" -> t.badRecoveryEvidence(args[1]); default -> throw new IllegalArgumentException(args[1]); };
        System.out.printf("%s %s%n",okay?"EXPECTED":"COUNTEREXAMPLE",args[1]); if(!okay) System.exit(1);
    }
}
