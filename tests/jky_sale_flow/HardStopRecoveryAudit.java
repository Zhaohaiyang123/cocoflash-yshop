package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Restarts an actual Java child after the isolated provider effect, before its reply. */
public final class HardStopRecoveryAudit extends FlowAudit {
    HardStopRecoveryAudit(Path root) { super(root); }
    private static void save(FixtureSupplier supplier,Path file) throws IOException {
        var j=supplier.J; var snapshot=j.createObjectNode(); var rows=snapshot.putArray("rows");
        for(var row:supplier.byOriginal.values()) { var x=rows.addObject(); x.set("data",row.data()); x.put("source",row.source()).put("sale",row.sale()).put("tradeId",row.tradeId()).put("job",row.job()); }
        snapshot.set("held",j.valueToTree(supplier.held)); snapshot.set("inventory",j.valueToTree(supplier.inventory)); snapshot.set("actions",j.valueToTree(supplier.actions));
        Path temp=file.resolveSibling(file.getFileName()+".new"); Files.writeString(temp,j.writeValueAsString(snapshot)); Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
    }
    private static FixtureSupplier load(Path root,Path file) throws IOException {
        var supplier=new FixtureSupplier(root.resolve("tests/jky_checkout/fixtures")); var j=supplier.J; var snapshot=j.readTree(file.toFile());
        for(var x:snapshot.path("rows")) { var row=new FixtureSupplier.Row((ObjectNode)x.path("data"),x.path("source").asText(),x.path("sale").asText(),x.path("tradeId").asText(),x.path("job").asText()); supplier.byOriginal.put(row.source(),row); supplier.bySale.put(row.sale(),row); }
        supplier.held.putAll(j.convertValue(snapshot.path("held"),new TypeReference<Map<String,Integer>>(){}));
        supplier.inventory.putAll(j.convertValue(snapshot.path("inventory"),new TypeReference<Map<String,Integer>>(){}));
        supplier.actions.putAll(j.convertValue(snapshot.path("actions"),new TypeReference<Map<String,Map<String,Integer>>>(){}));
        return supplier;
    }
    private void child(String target,Path file) throws Exception {
        supplier=load(root,file);
        JackyunTradeService.Transport stopping=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws IOException { return supplier.call(method,body); }
            public JsonNode authorizedCall(String method,ObjectNode body,String source,String trade) throws IOException {
                var reply=supplier.authorizedCall(method,body,source,trade);
                if(target.equals(method)) { save(supplier,file); System.out.println("RAW child provider effect persisted before reply"); System.out.flush(); Runtime.getRuntime().halt(77); }
                return reply;
            }
        };
        var operation=new JackyunSaleFlow(ds,store,JSON,stopping,DICTIONARY,"worker");
        if("oms.trade.ordercreate".equals(target)) operation.submit(7,1,NO,ISOLATION);
        else if(CANCEL.equals(target)) operation.release(7,1,NO);
        else operation.handoff(7,1,NO);
        throw new AssertionError("expected hard stop after provider effect");
    }
    private boolean hardStop(String target) throws Exception {
        if(!"oms.trade.ordercreate".equals(target)) { hold(); if(!CANCEL.equals(target)) paidReady(); }
        if(CANCEL.equals(target)) cancelRequested();
        if(REAUDIT.equals(target)) {
            var client=new JackyunTradeService(new JackyunOrderLedger(ds),supplier,DICTIONARY,"worker",new JackyunPurchaseAuthorizer(7,1,"worker",JSON));
            if(client.act(NO,JackyunSaleClient.Action.AUDIT).outcome()!=JackyunTradeService.Outcome.RECONCILED) return false;
        }
        Path file=Files.createTempFile("cfy-synthetic-provider-",".json");
        try {
            save(supplier,file);
            String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var process=new ProcessBuilder(java,"-XX:ActiveProcessorCount=2","-XX:TieredStopAtLevel=1","-cp",System.getProperty("java.class.path"),HardStopRecoveryAudit.class.getName(),root.toString(),"child",target,file.toString()).inheritIO().start();
            if(!process.waitFor(90,TimeUnit.SECONDS)) { process.destroyForcibly(); throw new AssertionError("child hard-stop timeout"); }
            if(process.exitValue()!=77 || !"DISPATCHING".equals(phase())) return false;
            supplier=load(root,file); flow=new JackyunSaleFlow(ds,store,JSON,supplier,DICTIONARY,"worker");
            var recovered=flow.reconcile(7,1,NO); String actual=phase();
            String expected=switch(target){case "oms.trade.ordercreate"->"HELD";case CANCEL->"RELEASED";case AUDIT->"REVIEWED";default->"SUBMITTED";};
            boolean okay=expected.equals(actual) && count(target)==1;
            if("oms.trade.ordercreate".equals(target)) {
                var claim=db.queryForObject("SELECT claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",java.sql.Timestamp.class,NO);
                okay &= "WAIT_PAY".equals(recovered.status()) && claim.toLocalDateTime().plusMinutes(15).equals(store.get(7,1,NO).paymentDeadline());
            }
            if(AUDIT.equals(target) || REAUDIT.equals(target)) okay &= "WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,NO).status()) && count(AUDIT)==1 && count(REAUDIT)==1;
            System.out.printf("RAW hard-stop action=%s exit=%d recovery=%s phase=%s actions=%d%n",target,process.exitValue(),recovered.status(),actual,count(target));
            return okay;
        } finally { Files.deleteIfExists(file); Files.deleteIfExists(file.resolveSibling(file.getFileName()+".new")); }
    }
    public static void main(String[] args) throws Exception {
        var t=new HardStopRecoveryAudit(Path.of(args[0]));
        if("child".equals(args[1])) { t.child(args[2],Path.of(args[3])); return; }
        t.fresh(); String target=switch(args[1]) { case "create"->"oms.trade.ordercreate"; case "cancel"->CANCEL; case "audit"->AUDIT; case "reaudit"->REAUDIT; default->throw new IllegalArgumentException(args[1]); };
        boolean okay=t.hardStop(target); System.out.printf("%s hard-stop-%s%n",okay?"EXPECTED":"COUNTEREXAMPLE",args[1]); if(!okay) System.exit(1);
    }
}
