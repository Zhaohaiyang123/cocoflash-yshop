package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

public final class WitnessBoundary extends ApplicationAudit {
    WitnessBoundary(Path root) { super(root); }
    void migrationReplay() throws Exception {
        var dir=root.resolve("yshop-drink-boot3/sql/cocoflash");
        try(var c=ds.getConnection(); var st=c.createStatement()) {
            for(var file:List.of("024_jackyun_sale_times.sql","026_jackyun_wms_receipt.sql"))
                for(var statement:Files.readString(dir.resolve(file)).split(";"))
                    if(!statement.isBlank()) st.execute(statement);
        }
    }
    void submitted() throws Exception {
        fresh(); hold(); paidReady();
        supplier.wrongWms=true;
        var pending=flow.handoff(7,1,NO);
        supplier.wrongWms=false;
        require("PENDING".equals(pending.status()) && "SUBMITTED".equals(phase()),"same original submitted and foreign WMS excluded");
        require(rows("cocoflash_jky_wms_receipt")==0 && rows("cocoflash_jky_sale_sku_guard")==1,"no receipt and guard retained before warehouse proof");
    }
    static void require(boolean value,String label) {
        if(!value) throw new AssertionError(label);
    }
    boolean receiptIntegrity() throws Exception {
        submitted();
        db.execute("CREATE TRIGGER reject_warehouse_promotion BEFORE UPDATE ON cocoflash_purchase_order FOR EACH ROW BEGIN IF NEW.state='PAID_WAIT_WAREHOUSE' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='planted promotion failure'; END IF; END");
        var failed=flow.handoff(7,1,NO);
        int afterFailure=rows("cocoflash_jky_wms_receipt");
        require("PENDING".equals(failed.status()) && "SUBMITTED".equals(phase()) && afterFailure==0 &&
                rows("cocoflash_jky_sale_sku_guard")==1 && "PAID_PENDING_HANDOFF".equals(state()),"post-insert failure rolls back receipt, purchase and guard");
        db.execute("DROP TRIGGER reject_warehouse_promotion");
        var recovered=flow.handoff(7,1,NO);
        require("WAREHOUSE_CONFIRMED".equals(recovered.status()) && "PAID_WAIT_WAREHOUSE".equals(state()),"same order confirms and promotes atomically after clearing conflict");
        var row=db.queryForMap("SELECT * FROM cocoflash_jky_wms_receipt WHERE source_no=?",NO);
        String sale=(String) row.get("trade_no"), id=(String) row.get("trade_id"), job=(String) row.get("job_no");
        Timestamp observed=db.queryForObject("SELECT observed_at FROM cocoflash_jky_wms_receipt WHERE source_no=?",Timestamp.class,NO);
        migrationReplay();
        boolean actual, mismatched;
        try(var c=ds.getConnection()) {
            actual=JackyunWarehouseReceipt.matches(c,NO,sale,id,job,observed);
            mismatched=JackyunWarehouseReceipt.matches(c,NO,sale,id+"x",job,observed);
        }
        db.execute("RENAME TABLE cocoflash_jky_wms_receipt TO probe_hidden_wms_receipt");
        boolean exception=false;
        try(var c=ds.getConnection()) { JackyunWarehouseReceipt.matches(c,NO,sale,id,job,observed); }
        catch(java.sql.SQLException e) { exception=true; }
        var hidden=service().detail(7,1,NO);
        db.execute("RENAME TABLE probe_hidden_wms_receipt TO cocoflash_jky_wms_receipt");
        var clean=service().detail(7,1,NO);
        System.out.printf("RAW atomic case before repair phase=SUBMITTED pending=%s witnessRows=%d afterRepair job=%s witnessRows=%d exact=%s mismatch=%s readFailure=%s withheld=%s restored=%s writes=%d/%d%n",
            failed.status(),afterFailure,job,rows("cocoflash_jky_wms_receipt"),actual,mismatched,exception,
            hidden.handoffNo()==null,job.equals(clean.handoffNo()),count(AUDIT),count(REAUDIT));
        return actual && !mismatched && exception && hidden.handoffNo()==null && job.equals(clean.handoffNo()) &&
            count(AUDIT)==1 && count(REAUDIT)==1 && rows("cocoflash_jky_sale_sku_guard")==0;
    }
    boolean missingHeldCommand() throws Exception {
        fresh(); hold();
        var buyer=new co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi() {
            public Buyer effectiveBuyer(long tenant,long member) { return new Buyer("RETAIL",null,"ACTIVE",null); }
        };
        var retailStore=new PurchaseOrderStore(db,null,JSON,buyer,port);
        var retailService=new PurchaseOrderService(retailStore,port);
        retailService.setNativeFlow(flow);
        require(retailService.detail(7,1,NO).canPay(),"clean held original is payable");
        var saved=db.queryForMap("SELECT actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",NO);
        db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=? AND action='CREATE'",NO);
        var current=retailService.detail(7,1,NO);
        var listed=retailService.list(7,1,1,10).get(0);
        var payments=new LocalPaymentService(db,retailStore,port,buyer,null,new DataSourceTransactionManager(ds),"");
        payments.setNativeFlow(flow);
        boolean prepared=Boolean.TRUE.equals(tx.execute(status->{
            try { return payments.prepare(7,1,NO)!=null; }
            catch(IllegalArgumentException e) { return false; }
        }));
        int merchant=rows("cocoflash_mock_wechat_trade");
        System.out.printf("RAW missing CREATE phase=%s detail=%s/%s list=%s/%s paymentPrepared=%s merchantRows=%d providerCreates=%d%n",
            phase(),current.state(),current.canPay(),listed.state(),listed.canPay(),prepared,merchant,count("oms.trade.ordercreate"));
        db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) VALUES (?,'CREATE',?,?,?)",NO,saved.get("actor_id"),saved.get("owner_token"),saved.get("claimed_at"));
        boolean restored=retailService.detail(7,1,NO).canPay();
        return !current.canPay() && !listed.canPay() && !prepared && merchant==0 && restored && count("oms.trade.ordercreate")==1;
    }
    boolean commandGoneDuringWarehouseRead() throws Exception {
        submitted();
        var saved=db.queryForMap("SELECT actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? AND action='REAUDIT'",NO);
        var transport=new JackyunTradeService.Transport(){
            public JsonNode call(String method,ObjectNode body) throws IOException {
                var returned=supplier.call(method,body);
                if("wms.order.query-info".equals(method)) db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=? AND action='REAUDIT'",NO);
                return returned;
            }
            public JsonNode authorizedCall(String method,ObjectNode body,String source,String trade) { throw new AssertionError("warehouse read may never send supplier action"); }
        };
        var recovering=new JackyunSaleFlow(ds,store,JSON,transport,DICTIONARY,"worker");
        var result=recovering.handoff(7,1,NO);
        var view=service().detail(7,1,NO);
        int witnessRows=rows("cocoflash_jky_wms_receipt"), guardRows=rows("cocoflash_jky_sale_sku_guard");
        System.out.printf("RAW lost REAUDIT during WMS confirmation result=%s phase=%s receiptRows=%d guardRows=%d presentedJob=%s writes=%d/%d%n",
            result.status(),phase(),witnessRows,guardRows,view.handoffNo(),count(AUDIT),count(REAUDIT));
        boolean blocked="PENDING".equals(result.status()) && "SUBMITTED".equals(phase()) && witnessRows==0 && guardRows==1 && view.handoffNo()==null;
        db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) VALUES (?,'REAUDIT',?,?,?)",NO,saved.get("actor_id"),saved.get("owner_token"),saved.get("claimed_at"));
        var repaired=flow.handoff(7,1,NO);
        return blocked && "WAREHOUSE_CONFIRMED".equals(repaired.status()) && count(AUDIT)==1 && count(REAUDIT)==1;
    }
    boolean lostWarehouseAuthorization() throws Exception {
        submitted();
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws IOException {
                var returned=supplier.call(method,body);
                if("wms.order.query-info".equals(method)) db.update("UPDATE yshop_user SET status=1 WHERE id=1 AND tenant_id=7");
                return returned;
            }
            public JsonNode authorizedCall(String method,ObjectNode body,String source,String trade) { throw new AssertionError("unexpected provider mutation"); }
        };
        var pending=new JackyunSaleFlow(ds,store,JSON,transport,DICTIONARY,"worker").handoff(7,1,NO);
        boolean blocked="PENDING".equals(pending.status()) && "SUBMITTED".equals(phase()) && rows("cocoflash_jky_wms_receipt")==0 && rows("cocoflash_jky_sale_sku_guard")==1 && "PAID_PENDING_HANDOFF".equals(state());
        db.update("UPDATE yshop_user SET status=0 WHERE id=1 AND tenant_id=7");
        var repaired=flow.handoff(7,1,NO);
        return blocked && "WAREHOUSE_CONFIRMED".equals(repaired.status()) && "PAID_WAIT_WAREHOUSE".equals(state()) && count(AUDIT)==1 && count(REAUDIT)==1;
    }
    boolean lateReceiptDuringWarehouseRead() throws Exception {
        submitted();
        var saved=db.queryForObject("SELECT observed_at FROM cocoflash_payment_receipt WHERE order_no=?",java.sql.Timestamp.class,NO);
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws IOException {
                var returned=supplier.call(method,body);
                if("wms.order.query-info".equals(method)) {
                    db.update("UPDATE cocoflash_payment_receipt SET observed_at=(SELECT claimed_at + INTERVAL 1000 MICROSECOND FROM cocoflash_jky_sale_command WHERE source_no=? AND action='AUDIT') WHERE order_no=?",NO,NO);
                }
                return returned;
            }
            public JsonNode authorizedCall(String method,ObjectNode body,String source,String trade) { throw new AssertionError("unexpected supplier mutation"); }
        };
        var pending=new JackyunSaleFlow(ds,store,JSON,transport,DICTIONARY,"worker").handoff(7,1,NO);
        boolean blocked="PENDING".equals(pending.status()) && "SUBMITTED".equals(phase()) && rows("cocoflash_jky_wms_receipt")==0 && rows("cocoflash_jky_sale_sku_guard")==1 && "PAID_PENDING_HANDOFF".equals(state());
        db.update("UPDATE cocoflash_payment_receipt SET observed_at=? WHERE order_no=?",saved,NO);
        var recovered=flow.handoff(7,1,NO);
        return blocked && "WAREHOUSE_CONFIRMED".equals(recovered.status()) && "PAID_WAIT_WAREHOUSE".equals(state()) && count(AUDIT)==1 && count(REAUDIT)==1;
    }
    boolean missingHeldGuardAndPayment() throws Exception {
        fresh(); hold();
        var buyer=new co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi() {
            public Buyer effectiveBuyer(long tenant,long member) { return new Buyer("RETAIL",null,"ACTIVE",null); }
        };
        var retailStore=new PurchaseOrderStore(db,null,JSON,buyer,port);
        var retailService=new PurchaseOrderService(retailStore,port); retailService.setNativeFlow(flow);
        var payments=new LocalPaymentService(db,retailStore,port,buyer,null,new DataSourceTransactionManager(ds),""); payments.setNativeFlow(flow);
        var prepared=tx.execute(status -> payments.prepare(7,1,NO));
        String sku=db.queryForObject("SELECT sku_id FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",String.class,NO);
        db.update("DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",NO);
        var detail=retailService.detail(7,1,NO); var listed=retailService.list(7,1,1,10).get(0);
        var merchant=new LocalWechatLedger(db,retailStore,buyer); merchant.setNativeFlow(flow);
        boolean denied=Boolean.TRUE.equals(tx.execute(status -> { try { merchant.confirm(7,1,NO,prepared.requestId()); return false; } catch(IllegalArgumentException e) { return true; } }));
        String unpaid=db.queryForObject("SELECT state FROM cocoflash_mock_wechat_trade WHERE order_no=?",String.class,NO);
        db.update("INSERT INTO cocoflash_jky_sale_sku_guard(sku_id,owner_source) VALUES (?,?)",sku,NO);
        boolean repaired=retailService.detail(7,1,NO).canPay();
        System.out.printf("RAW missing guard detail=%s list=%s denied=%s merchant=%s repaired=%s%n",detail.canPay(),listed.canPay(),denied,unpaid,repaired);
        return !detail.canPay() && !listed.canPay() && denied && "UNPAID".equals(unpaid) && repaired && count("oms.trade.ordercreate")==1;
    }
    public static void main(String[] args) throws Exception {
        var audit=new WitnessBoundary(Path.of(args[0]));
        int passed=0;
        if(audit.lateReceiptDuringWarehouseRead()) { passed++; System.out.println("EXPECTED warehouse-late-receipt"); }
        if(audit.lostWarehouseAuthorization()) { passed++; System.out.println("EXPECTED warehouse-lost-authorization"); }
        if(audit.receiptIntegrity()) { passed++; System.out.println("EXPECTED receipt-atomic-and-database-failure"); }
        if(audit.missingHeldCommand()) { passed++; System.out.println("EXPECTED held-missing-command"); }
        else System.out.println("COUNTEREXAMPLE held-missing-command");
        if(audit.commandGoneDuringWarehouseRead()) { passed++; System.out.println("EXPECTED warehouse-command-race"); }
        else System.out.println("COUNTEREXAMPLE warehouse-command-race");
        if(audit.missingHeldGuardAndPayment()) { passed++; System.out.println("EXPECTED held-missing-guard-payment"); }
        else System.out.println("COUNTEREXAMPLE held-missing-guard-payment");
        System.out.printf("RESULT %d/6%n",passed);
        if(passed!=6) System.exit(1);
    }
}
