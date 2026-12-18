package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

public class ApplicationAudit extends FlowAudit {
    final NativeReadOnlySupplier port = new NativeReadOnlySupplier();
    final varHolder member = new varHolder();
    static class varHolder {
        final co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi buyer = (t,m) ->
            new co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi.Buyer("RETAIL",null,"ACTIVE",null);
    }
    ApplicationAudit(Path root) { super(root); }
    PurchaseOrderService service() {
        var service=new PurchaseOrderService(store,port);
        service.setNativeFlow(flow);
        return service;
    }
    void orderCount(int boxes) {
        String update=" SET snapshot_json=JSON_SET(snapshot_json,'$.boxes',?,'$.goodsFen',?,'$.totalFen',?,'$.lines[0].boxes',?,'$.lines[0].lineFen',?)";
        for(String table:List.of("cocoflash_purchase_order","cocoflash_checkout_quote"))
            db.update("UPDATE "+table+update,boxes,1200*boxes,1200*boxes,boxes,1200*boxes);
        db.update("UPDATE cocoflash_purchase_order_line SET line_json=JSON_SET(line_json,'$.boxes',?,'$.lineFen',?)",boxes,1200*boxes);
    }
    boolean baseline(int available) throws Exception {
        orderCount(2);
        supplier.inventory.put("CFH5NG261202A",available);
        var write=flow.submit(7,1,NO,ISOLATION);
        var detail=service().detail(7,1,NO);
        var list=service().list(7,1,1,10).get(0);
        System.out.printf("RAW request=%s baseline=%d persisted=%s shortage=%s memberDetail=%s memberList=%s creates=%d%n",
                write.status(),available,state(),db.queryForObject("SELECT shortages_json FROM cocoflash_purchase_order",String.class),
                detail.state(),list.state(),supplier.actions.size());
        if (available==2) return "WAIT_PAY".equals(write.status()) && "WAIT_PAY".equals(detail.state()) && "WAIT_PAY".equals(list.state()) && count("oms.trade.ordercreate")==1;
        var repeated=flow.submit(7,1,NO,ISOLATION);
        return "SHORTAGE".equals(write.status()) && "SHORTAGE".equals(repeated.status()) && "SHORTAGE".equals(detail.state())
                && "SHORTAGE".equals(list.state()) && detail.shortages().get(0).requestedBoxes()==2 && detail.shortages().get(0).lockedBoxes()==0 && detail.shortages().get(0).missingBoxes()==2-available && supplier.actions.isEmpty();
    }
    boolean abandonmentWithTimestamp() throws Exception {
        if(!legitimateCancelBeforeSupplierClaim()) throw new AssertionError("abandon control");
        var clean=service().detail(7,1,NO);
        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=NOW(3)-INTERVAL 1 SECOND WHERE source_no=?",NO);
        var detail=service().detail(7,1,NO);
        var list=service().list(7,1,1,10).get(0);
        var guardian=flow.reconcile(7,1,NO);
        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=NULL WHERE source_no=?",NO);
        var repaired=flow.reconcile(7,1,NO);
        System.out.printf("RAW clean=%s detail=%s list=%s guardian=%s persistedAfterGuard=%s commands=%d%n",
            clean.state(),detail.state(),list.state(),guardian.status(),state(),rows("cocoflash_jky_sale_command"));
        return "CANCELLED".equals(clean.state()) && !"CANCELLED".equals(detail.state())
            && !"CANCELLED".equals(list.state()) && "PENDING".equals(guardian.status()) && "CANCELLED".equals(repaired.status()) && rows("cocoflash_jky_sale_command")==0;
    }
    boolean releasedWithoutCancellationCommand() throws Exception {
        if(!legitimateClosedWithNoRefund()) throw new AssertionError("release control");
        var clean=service().detail(7,1,NO);
        var command=db.queryForMap("SELECT actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CANCEL'",NO);
        db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CANCEL'",NO);
        var detail=service().detail(7,1,NO);
        var list=service().list(7,1,1,10).get(0);
        var guardian=flow.reconcile(7,1,NO);
        db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) VALUES (?,'CANCEL',?,?,?)",NO,command.get("actor_id"),command.get("owner_token"),command.get("claimed_at"));
        var repaired=flow.reconcile(7,1,NO);
        System.out.printf("RAW clean=%s detail=%s list=%s exposedRelease=%s guardian=%s persistedAfterGuard=%s supplierCancels=%d%n",
            clean.state(),detail.state(),list.state(),detail.inventoryReleaseState(),guardian.status(),state(),count(CANCEL));
        return "CANCELLED".equals(clean.state()) && !"CANCELLED".equals(detail.state())
            && !"CANCELLED".equals(list.state()) && !"RELEASED".equals(detail.inventoryReleaseState())
            && "PENDING".equals(guardian.status()) && "CANCELLED".equals(repaired.status()) && count(CANCEL)==1;
    }
    boolean multipleShortages() throws Exception {
        var a=new CheckoutQuoteService.QuoteLine(1,2,"A",java.util.Map.of(),"jackyun-test-company-0002","2625770019728360448",2,1200,2400L,4L,true,"");
        var b=new CheckoutQuoteService.QuoteLine(2,3,"B",java.util.Map.of(),"jackyun-test-company-0002","2629054047417533953",3,300,900L,4L,true,"");
        var snap=new CheckoutQuoteService.Snapshot("RETAIL",null,"NONE",null,9,java.util.Map.of(),1L,2,List.of(a,b),5,0,3300,0,3300L,true,"");
        String encoded=JSON.writeValueAsString(snap);
        db.update("UPDATE cocoflash_checkout_quote SET snapshot_json=?",encoded); db.update("UPDATE cocoflash_purchase_order SET snapshot_json=?",encoded);
        db.update("UPDATE cocoflash_purchase_order_line SET line_json=? WHERE sku_id=1",JSON.writeValueAsString(a));
        db.update("INSERT INTO cocoflash_purchase_order_line(line_id,order_no,sku_id,line_json) VALUES ('1234567890abcdef1234567890abcdef',?,2,?)",NO,JSON.writeValueAsString(b));
        supplier.inventory.put("CFH5NG261202A",1); supplier.inventory.put("CFMT261207A",0);
        var result=flow.submit(7,1,NO,ISOLATION); var detail=service().detail(7,1,NO);
        System.out.printf("RAW multi result=%s state=%s shortages=%s actions=%d%n",result.status(),detail.state(),detail.shortages(),supplier.actions.size());
        return "SHORTAGE".equals(result.status()) && "SHORTAGE".equals(detail.state()) && detail.shortages().size()==2 && detail.shortages().stream().anyMatch(x->x.skuId()==1 && x.lockedBoxes()==0 && x.missingBoxes()==1) && detail.shortages().stream().anyMatch(x->x.skuId()==2 && x.lockedBoxes()==0 && x.missingBoxes()==3) && supplier.actions.isEmpty();
    }
    boolean shortageRepair() throws Exception {
        orderCount(2); supplier.inventory.put("CFH5NG261202A",1);
        if (!"SHORTAGE".equals(flow.submit(7,1,NO,ISOLATION).status())) return false;
        String saved=db.queryForObject("SELECT shortages_json FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO);
        String baseline=db.queryForObject("SELECT baseline_json FROM cocoflash_jky_sale WHERE source_no=?",String.class,NO);
        db.update("UPDATE cocoflash_purchase_order SET shortages_json=JSON_SET(shortages_json,'$[0].missingBoxes',2) WHERE order_no=?",NO);
        boolean bad="HISTORIC_REVIEW".equals(service().detail(7,1,NO).state());
        db.update("UPDATE cocoflash_purchase_order SET shortages_json=? WHERE order_no=?",saved,NO);
        db.update("UPDATE cocoflash_jky_sale SET baseline_json=JSON_SET(baseline_json,'$[0].skuId','2629054047417533953') WHERE source_no=?",NO);
        boolean wrong="HISTORIC_REVIEW".equals(service().detail(7,1,NO).state());
        db.update("UPDATE cocoflash_jky_sale SET baseline_json=? WHERE source_no=?",baseline,NO);
        var repaired=service().detail(7,1,NO);
        System.out.printf("RAW shortage damaged=%s baselineMismatch=%s repaired=%s creates=%d%n",bad,wrong,repaired.state(),supplier.actions.size());
        return bad && wrong && "SHORTAGE".equals(repaired.state()) && repaired.shortages().get(0).missingBoxes()==1 && supplier.actions.isEmpty();
    }
    boolean commandIntegrity() throws Exception {
        if(!legitimateClosedWithNoRefund()) return false;
        var command=db.queryForMap("SELECT actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",NO);
        db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",NO);
        boolean missing=!"CANCELLED".equals(store.get(7,1,NO).state());
        db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) VALUES (?,'CREATE',?,?,?)",NO,command.get("actor_id"),command.get("owner_token"),command.get("claimed_at"));
        db.update("UPDATE cocoflash_jky_sale_command SET actor_id='foreign' WHERE source_no=? AND action='CANCEL'",NO);
        boolean actor=!"CANCELLED".equals(store.get(7,1,NO).state());
        db.update("UPDATE cocoflash_jky_sale_command SET actor_id='worker',claimed_at=NOW(3)+INTERVAL 1 DAY WHERE source_no=? AND action='CANCEL'",NO);
        boolean future=!"CANCELLED".equals(store.get(7,1,NO).state());
        db.update("UPDATE cocoflash_jky_sale_command SET claimed_at=NOW(3) WHERE source_no=? AND action='CANCEL'",NO);
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no='FOREIGN-JOB' WHERE source_no=?",NO);
        boolean job=!"CANCELLED".equals(store.get(7,1,NO).state());
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no=NULL WHERE source_no=?",NO);
        boolean repaired="CANCELLED".equals(flow.reconcile(7,1,NO).status());
        System.out.printf("RAW command missing=%s actor=%s future=%s job=%s repaired=%s supplierCancels=%d%n",missing,actor,future,job,repaired,count(CANCEL));
        return missing && actor && future && job && repaired && count(CANCEL)==1;
    }
    public static void main(String[] args) throws Exception {
        var test=new ApplicationAudit(Path.of(args[0]));
        test.fresh();
        String check=args[1];
        boolean good=switch(check) {
            case "zero-stock" -> test.baseline(0);
            case "one-less-than-requested" -> test.baseline(1);
            case "enough-stock" -> test.baseline(2);
            case "multiple-shortages" -> test.multipleShortages();
            case "shortage-repair" -> test.shortageRepair();
            case "command-integrity" -> test.commandIntegrity();
            case "abandon-with-held-timestamp" -> test.abandonmentWithTimestamp();
            case "release-no-cancel-command" -> test.releasedWithoutCancellationCommand();
            default -> throw new IllegalArgumentException(check);
        };
        System.out.printf("%s %s%n",good?"EXPECTED":"COUNTEREXAMPLE",check);
        if(!good) System.exit(1);
    }
}
