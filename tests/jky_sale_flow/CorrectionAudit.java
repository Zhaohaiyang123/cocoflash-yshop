package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import java.nio.file.Path;

public class CorrectionAudit extends ApplicationAudit {
    CorrectionAudit(Path root) { super(root); }
    boolean missingShortages() throws Exception {
        orderCount(2); supplier.inventory.put("CFH5NG261202A",1);
        if (!"SHORTAGE".equals(flow.submit(7,1,NO,ISOLATION).status())) return false;
        var clean=service().detail(7,1,NO);
        var saved=db.queryForObject("SELECT shortages_json FROM cocoflash_purchase_order WHERE order_no=?",String.class,NO);
        db.update("UPDATE cocoflash_purchase_order SET shortages_json=JSON_ARRAY() WHERE order_no=?",NO);
        var bad=service().detail(7,1,NO);
        var list=service().list(7,1,1,10).get(0);
        var guarded=flow.reconcile(7,1,NO);
        db.update("UPDATE cocoflash_purchase_order SET shortages_json=? WHERE order_no=?",saved,NO);
        var repaired=service().detail(7,1,NO);
        System.out.printf("RAW good=%s/%s missing=%s/%s list=%s guarded=%s repaired=%s/%s providerWrites=%d%n",
                clean.state(),clean.shortages(),bad.state(),bad.shortages(),list.state(),guarded.status(),repaired.state(),repaired.shortages(),supplier.actions.size());
        return clean.shortages().size()==1
                && (!"SHORTAGE".equals(bad.state()) || bad.shortages().equals(clean.shortages()))
                && (!"SHORTAGE".equals(list.state()) || list.shortages().equals(clean.shortages()))
                && "SHORTAGE".equals(repaired.state()) && repaired.shortages().size()==1 && supplier.actions.isEmpty();
    }
    boolean releaseWithoutIntent() throws Exception {
        if (!legitimateClosedWithNoRefund()) return false;
        var clean=service().detail(7,1,NO);
        db.update("UPDATE cocoflash_purchase_order SET cancel_requested=0 WHERE order_no=?",NO);
        var bad=service().detail(7,1,NO);
        var list=service().list(7,1,1,10).get(0);
        var guarded=flow.reconcile(7,1,NO);
        db.update("UPDATE cocoflash_purchase_order SET cancel_requested=1 WHERE order_no=?",NO);
        var repaired=flow.reconcile(7,1,NO);
        System.out.printf("RAW good=%s withIntent=%s unexpired=%s missingIntent=%s list=%s guarded=%s repaired=%s cancels=%d%n",
                clean.state(),clean.cancelRequested(),clean.paymentDeadline().isAfter(java.time.LocalDateTime.now()),bad.state(),list.state(),guarded.status(),repaired.status(),count(CANCEL));
        return clean.cancelRequested() && clean.paymentDeadline().isAfter(java.time.LocalDateTime.now()) && !"CANCELLED".equals(bad.state())
                && !"CANCELLED".equals(list.state()) && "PENDING".equals(guarded.status()) && "CANCELLED".equals(repaired.status()) && count(CANCEL)==1;
    }
    boolean falseWarehouseJob() throws Exception {
        hold();
        db.update("INSERT INTO cocoflash_mock_wechat_trade SELECT order_no,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS',?,NOW(3),NOW(3) FROM cocoflash_purchase_order",TXN);
        db.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,NOW(3) FROM cocoflash_mock_wechat_trade");
        db.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",NO);
        if(!"WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,NO).status())) throw new AssertionError("actual warehouse fixture");
        db.update("UPDATE cocoflash_purchase_order SET state='PAID_WAIT_WAREHOUSE' WHERE order_no=?",NO);
        var clean=service().detail(7,1,NO);
        if(clean.handoffNo()==null || clean.warehouseAcceptedAt()==null) throw new AssertionError("writer-produced accepted job not visible");
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no='GHOST-JOB-404' WHERE source_no=?",NO);
        var bad=service().detail(7,1,NO);
        var list=service().list(7,1,1,10).get(0);
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no=? WHERE source_no=?",clean.handoffNo(),NO);
        var repaired=service().detail(7,1,NO);
        System.out.printf("RAW creator job=%s observedAt=%s corrupted projection=%s/%s list=%s/%s repaired=%s/%s audits=%d reaudits=%d%n",
                clean.handoffNo(),clean.warehouseAcceptedAt(),bad.state(),bad.handoffNo(),list.state(),list.handoffNo(),repaired.state(),repaired.handoffNo(),count(AUDIT),count(REAUDIT));
        return !"GHOST-JOB-404".equals(bad.handoffNo()) && !"GHOST-JOB-404".equals(list.handoffNo())
                && clean.handoffNo().equals(repaired.handoffNo()) && count(AUDIT)==1 && count(REAUDIT)==1;
    }
    boolean warehouseWitnessMissing() throws Exception {
        if(!falseWarehouseJob()) return false;
        var clean=service().detail(7,1,NO);
        var witness=db.queryForMap("SELECT trade_no,trade_id,job_no,observed_at FROM cocoflash_jky_wms_receipt WHERE source_no=?",NO);
        db.update("DELETE FROM cocoflash_jky_wms_receipt WHERE source_no=?",NO);
        var missing=service().detail(7,1,NO);
        var blockedHandoff=flow.handoff(7,1,NO); var blockedTimes=flow.times(7,1,NO);
        db.update("INSERT INTO cocoflash_jky_wms_receipt(source_no,trade_no,trade_id,job_no,observed_at) VALUES (?,?,?,?,?)",NO,witness.get("trade_no"),witness.get("trade_id"),witness.get("job_no"),witness.get("observed_at"));
        db.update("UPDATE cocoflash_jky_wms_receipt SET observed_at=DATE_ADD(observed_at,INTERVAL 1 SECOND) WHERE source_no=?",NO);
        var changed=service().detail(7,1,NO);
        db.update("UPDATE cocoflash_jky_wms_receipt SET observed_at=? WHERE source_no=?",witness.get("observed_at"),NO);
        var repaired=service().detail(7,1,NO);
        System.out.printf("RAW witness missing=%s/%s changedTime=%s/%s repaired=%s/%s%n",missing.state(),missing.handoffNo(),changed.state(),changed.handoffNo(),repaired.state(),repaired.handoffNo());
        return missing.handoffNo()==null && "PENDING".equals(blockedHandoff.status()) && blockedTimes.warehouseJobNo()==null && changed.handoffNo()==null && clean.handoffNo().equals(repaired.handoffNo()) && count(AUDIT)==1 && count(REAUDIT)==1;
    }
    public static void main(String[] args) throws Exception {
        var test=new CorrectionAudit(Path.of(args[0])); test.fresh();
        boolean good=switch(args[1]) {
            case "shortage-empty" -> test.missingShortages();
            case "released-lost-cancel-intent" -> test.releaseWithoutIntent();
            case "warehouse-replaced-job" -> test.falseWarehouseJob();
            case "warehouse-witness-missing" -> test.warehouseWitnessMissing();
            default -> throw new IllegalArgumentException(args[1]);
        };
        System.out.printf("%s %s%n",good?"EXPECTED":"COUNTEREXAMPLE",args[1]);
        if(!good) System.exit(1);
    }
}
