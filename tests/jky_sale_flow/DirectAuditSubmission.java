package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.JackyunSaleFlow;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;

public final class DirectAuditSubmission extends ApplicationAudit {
    DirectAuditSubmission(Path root) { super(root); }
    JackyunSaleFlow direct(boolean lost) {
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws IOException { return supplier.call(method,body); }
            public JsonNode authorizedCall(String method,ObjectNode body,String source,String trade) throws IOException {
                try { return supplier.authorizedCall(method,body,source,trade); }
                finally { if(AUDIT.equals(method)) { supplier.byOriginal.get(source).data().put("tradeStatus",4112); if(lost) supplier.oneReadLost=true; } }
            }
        };
        return new JackyunSaleFlow(ds,store,JSON,transport,DICTIONARY,"worker");
    }
    void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    void run(boolean lost) throws Exception {
        fresh(); hold(); paidReady(); supplier.noWms=true;
        var initial=direct(lost).handoff(7,1,NO);
        if(lost) { check("RECONCILE".equals(phase()),"lost audit remains pending"); initial=direct(false).handoff(7,1,NO); }
        check("PENDING".equals(initial.status()) && "SUBMITTED".equals(phase()),"submitted held pending exact job");
        check(count(AUDIT)==1 && count(REAUDIT)==0 && rows("cocoflash_jky_wms_receipt")==0,"one audit, no second command or receipt");
        check(service().detail(7,1,NO).shortages().isEmpty(),"submitted route has no false shortage");
        String marker=db.queryForObject("SELECT observation_json FROM cocoflash_jky_sale WHERE source_no=?",String.class,NO);
        db.update("UPDATE cocoflash_jky_sale SET observation_json=JSON_SET(observation_json, '$.diagnostic', 'MARKER_REMOVED') WHERE source_no=?",NO);
        supplier.noWms=false;
        check("PENDING".equals(direct(false).handoff(7,1,NO).status()) && rows("cocoflash_jky_wms_receipt")==0,"missing direct marker blocks promotion");
        db.update("UPDATE cocoflash_jky_sale SET observation_json=? WHERE source_no=?",marker,NO);
        db.update("UPDATE cocoflash_jky_sale SET active_action='REAUDIT' WHERE source_no=?",NO);
        check("PENDING".equals(direct(false).handoff(7,1,NO).status()),"wrong active action blocks promotion");
        db.update("UPDATE cocoflash_jky_sale SET active_action='AUDIT' WHERE source_no=?",NO);
        supplier.wrongWms=true;
        check("PENDING".equals(direct(false).handoff(7,1,NO).status()),"wrong warehouse blocks promotion");
        supplier.wrongWms=false;
        var receipt=db.queryForObject("SELECT observed_at FROM cocoflash_payment_receipt WHERE order_no=?",java.sql.Timestamp.class,NO);
        db.update("UPDATE cocoflash_payment_receipt SET observed_at=(SELECT claimed_at + INTERVAL 1000 MICROSECOND FROM cocoflash_jky_sale_command WHERE source_no=? AND action='AUDIT') WHERE order_no=?",NO,NO);
        check("PENDING".equals(direct(false).handoff(7,1,NO).status()) && rows("cocoflash_jky_wms_receipt")==0,"late payment receipt blocks promotion");
        db.update("UPDATE cocoflash_payment_receipt SET observed_at=? WHERE order_no=?",receipt,NO);
        var finalResult=direct(false).handoff(7,1,NO); System.out.println("RAW final="+finalResult+" phase="+phase()+" marker="+marker);
        check("WAREHOUSE_CONFIRMED".equals(finalResult.status()),"same original exact job confirms");
        check(rows("cocoflash_jky_wms_receipt")==1 && count(AUDIT)==1 && count(REAUDIT)==0,"one receipt and no additional commands");
        var view=service().detail(7,1,NO);
        check(view.handoffNo()!=null && view.shortages().isEmpty(),"terminal proof projects job without false shortage");
        db.update("UPDATE cocoflash_jky_sale SET active_action='REAUDIT' WHERE source_no=?",NO);
        check(service().detail(7,1,NO).handoffNo()==null,"wrong terminal action hides job");
        db.update("UPDATE cocoflash_jky_sale SET active_action='AUDIT' WHERE source_no=?",NO);
        db.update("UPDATE cocoflash_jky_sale SET observation_json=JSON_SET(observation_json, '$.diagnostic', 'MARKER_REMOVED') WHERE source_no=?",NO);
        check(service().detail(7,1,NO).handoffNo()==null,"missing terminal marker hides job");
        System.out.println("RAW direct audit lost="+lost+" receipt=1 audit=1 reaudit=0 marker and wrong job controls caught");
    }
    void ordinaryMissingReaudit() throws Exception {
        fresh(); hold(); paidReady(); supplier.noWms=true;
        check("PENDING".equals(flow.handoff(7,1,NO).status()) && "SUBMITTED".equals(phase()),"ordinary submitted setup");
        db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=? AND action='REAUDIT'",NO);
        supplier.noWms=false;
        check("PENDING".equals(another().handoff(7,1,NO).status()) && rows("cocoflash_jky_wms_receipt")==0 && count(REAUDIT)==1,"lost ordinary REAUDIT cannot become direct");
        System.out.println("RAW ordinary missing REAUDIT stayed pending");
    }
    public static void main(String[] args) throws Exception { var t=new DirectAuditSubmission(Path.of(args[0])); t.run(false); t.run(true); t.ordinaryMissingReaudit(); }
}
