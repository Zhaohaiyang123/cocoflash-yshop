package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.datasource.AbstractDataSource;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Set;
import static co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunParcelNormalizer.*;

/** Synthetic paid original with the same warehouse authority used by the native order view. */
public final class NativeIntakeTest extends FlowAudit {
    NativeIntakeTest(Path root) { super(root); }

    static void check(boolean ok,String label) { if (!ok) throw new AssertionError(label); }

    NativeShipmentBridge bridge(long tenant) {
        var noSecondConnection=new AbstractDataSource() {
            public Connection getConnection() { throw new AssertionError("feed opened a second connection"); }
            public Connection getConnection(String user,String password) { return getConnection(); }
        };
        var offline=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) { throw new AssertionError("supplier read"); }
            public JsonNode authorizedCall(String method,ObjectNode body,String order,String trade) { throw new AssertionError("supplier write"); }
        };
        return new NativeShipmentBridge(noSecondConnection,db,JSON,offline,tenant);
    }

    static void denied(Runnable action,String label) {
        try { action.run(); throw new AssertionError(label); }
        catch (IllegalArgumentException | org.springframework.security.access.AccessDeniedException expected) { }
    }

    void run() throws Exception {
        check(System.getenv("JKY_TEST_URL").equals(System.getenv("LEDGER_TEST_URL")), "fixture connection mismatch");
        fresh();
        for(String ddl:Files.readString(root.resolve("yshop-drink-boot3/sql/cocoflash/023_jackyun_shipment_book.sql")).split(";"))
            if(!ddl.isBlank()) db.execute(ddl);
        String subject="33333333333333333333333333333333";
        for(String table:List.of("cocoflash_checkout_quote","cocoflash_purchase_order"))
            db.update("UPDATE "+table+" SET snapshot_json=JSON_SET(snapshot_json,'$.role','STORE','$.subjectId',?,'$.qualificationState','APPROVED')",subject);
        db.update("INSERT INTO cocoflash_buyer_subject(id,tenant_id,member_id,business_key,business_name,business_name_key,buyer_role,state,valid_until,created_at,updated_at) "+
                "VALUES (?,7,1,'test','Test','test','STORE','ACTIVE',CURRENT_DATE+INTERVAL 2 DAY,NOW(3),NOW(3))",subject);
        db.update("INSERT INTO cocoflash_buyer_application(id,tenant_id,member_id,version,buyer_role,business_key,business_name,contact_name,contact_phone,business_scope,state,reason,subject_id,created_at,updated_at) "+
                "VALUES (?,7,1,1,'STORE','test','Test','Test','000','','APPROVED','',?,NOW(3),NOW(3))","4".repeat(32),subject);
        hold();
        paidReady();
        check("WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,NO).status()),"warehouse setup");

        var readback=new ShipmentReadback(db,store,JSON,new NativeReadOnlySupplier());
        check("UNKNOWN".equals(readback.memberReadOnly(7,1,NO).state()),"optional bridge absent");
        readback.setNativeShipments(bridge(8));
        denied(()->readback.memberReadOnly(7,1,NO),"bridge accepted foreign tenant");
        readback.setNativeShipments(bridge(7));
        denied(()->readback.memberReadOnly(7,2,NO),"foreign member");
        denied(()->readback.memberReadOnly(8,1,NO),"foreign tenant");
        var before=tx.execute(status->readback.memberReadOnly(7,1,NO));
        check("UNKNOWN".equals(before.state()) && before.packages().isEmpty(),"no evidence yet");

        var scope=new JackyunShipmentLedgerScope("2026-01-01 00:00:00","2026-01-02 00:00:00",JackyunWarehouseReceipt::matches);
        var book=new JackyunShipmentBook(ds,scope);
        var ticket=book.begin(7,1,NO);
        var sku=ticket.scope().boxesBySku().entrySet().iterator().next();
        var item=new Line(sku.getKey(),sku.getValue().unit(),BigDecimal.ONE,"LOT1");
        var parcel=new Parcel("P1","carrier","T1",Dispatch.DISPATCHED,System.currentTimeMillis(),
                List.of("T1"),CarrierMilestone.UNKNOWN,CarrierMilestone.UNKNOWN,List.of(item));
        check(book.finish(ticket,new Result(Status.COMPLETE,Shipment.SHIPPED,List.of(),List.of(parcel),Set.of("P1"))),"cache setup");
        tx.executeWithoutResult(status->{
            db.update("UPDATE cocoflash_jky_shipment_book SET member_id=2 WHERE order_no=?",NO);
            check(readback.memberReadOnly(7,1,NO).packages().isEmpty(),"foreign cache");
            status.setRollbackOnly();
        });
        tx.executeWithoutResult(status->{
            db.update("UPDATE cocoflash_purchase_order SET reason='caller-marker' WHERE order_no=?",NO);
            var result=readback.memberReadOnly(7,1,NO);
            System.out.println("RAW synthetic "+result);
            check("SHIPPED".equals(result.state()) && result.incompleteReason()==null && result.packages().size()==1,"original cache unavailable");
            var p=result.packages().get(0);
            check("P1".equals(p.parcelId()) && "T1".equals(p.trackingNo()) && p.dispatchedAt().equals(parcel.dispatchTime())
                    && p.signedAt()==null && p.pickedUpAt()==null && p.lines().size()==1
                    && p.lines().get(0).lineId().equals(DecisionAudit.sale.lines().get(0).sourceLine())
                    && p.lines().get(0).boxes()==1 && "LOT1".equals(p.lines().get(0).lot()),"wrong parcel, line, quantity or signature");
            db.update("UPDATE cocoflash_jky_wms_receipt SET job_no='OTHER' WHERE source_no=?",NO);
            check("UNKNOWN".equals(readback.memberReadOnly(7,1,NO).state()),"uncommitted foreign job accepted");
            check("caller-marker".equals(db.queryForObject("SELECT reason FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO)),"caller rolled back");
            status.setRollbackOnly();
        });
        check(!"caller-marker".equals(db.queryForObject("SELECT reason FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO)),"caller committed");
        check(tx.execute(status->readback.memberReadOnly(7,1,NO)).packages().size()==1,"rollback recovery");
        check(book.finish(book.begin(7,1,NO),JackyunParcelNormalizer.contradictory("contradiction")),"conflict setup");
        var conflict=tx.execute(status->readback.memberReadOnly(7,1,NO));
        check(conflict.incompleteReason()!=null && conflict.packages().size()==1,"conflict promoted earlier evidence");
        System.out.println("PASS native intake cache, caller transaction, identity, contradiction and offline controls");
    }
    public static void main(String[] args) throws Exception { new NativeIntakeTest(Path.of(".")).run(); }
}
