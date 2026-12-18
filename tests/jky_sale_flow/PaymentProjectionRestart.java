package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import java.nio.file.Path;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

public final class PaymentProjectionRestart extends ApplicationAudit {
    PaymentProjectionRestart(Path root) { super(root); }

    LocalPaymentService restartedPaymentService() {
        co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi buyer=
            (tenant,member)->new co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi.Buyer("RETAIL",null,"ACTIVE",null);
        var purchases=new PurchaseOrderStore(db,null,JSON,buyer,port);
        var merchant=new LocalWechatLedger(db,purchases,buyer);
        var recovered=another();
        merchant.setNativeFlow(recovered);
        var payment=new LocalPaymentService(db,purchases,port,buyer,merchant,new DataSourceTransactionManager(ds),"");
        payment.setNativeFlow(recovered);
        return payment;
    }

    void paidSetup() throws Exception {
        fresh(); hold(); paidReady();
        require("PAID_PENDING_HANDOFF".equals(state()) && "HELD".equals(phase()),"positive paid original before warehouse path");
    }

    void require(boolean fact,String context) {
        if(!fact) throw new AssertionError(context);
    }

    boolean check(boolean leaveCommitGap) throws Exception {
        paidSetup();
        String job=null;
        if(leaveCommitGap) {
            var committed=flow.handoff(7,1,NO);
            require("WAREHOUSE_CONFIRMED".equals(committed.status()),"real service commits synthetic WMS witness");
            require("WAREHOUSE_CONFIRMED".equals(phase()) && "PAID_WAIT_WAREHOUSE".equals(state()),"warehouse and purchase commit atomically");
            db.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",NO);
            require(rows("cocoflash_jky_wms_receipt")==1 && rows("cocoflash_jky_sale_sku_guard")==0,"durable handoff witness and guard transition complete");
            job=flow.times(7,1,NO).warehouseJobNo();
            require(job!=null,"positive witness before restart");
        }
        if (leaveCommitGap) {
            db.execute("CREATE TABLE saved_wms_witness AS SELECT * FROM cocoflash_jky_wms_receipt");
            db.update("DELETE FROM cocoflash_jky_wms_receipt WHERE source_no=?",NO);
            var withheld=restartedPaymentService().refresh(7,1,NO);
            require(withheld.handoffNo()==null && !"PAID_WAIT_WAREHOUSE".equals(withheld.state()),"missing witness cannot recover warehouse");
            require(count(AUDIT)==1 && count(REAUDIT)==1,"missing witness never repeats provider commands");
            db.execute("INSERT INTO cocoflash_jky_wms_receipt SELECT * FROM saved_wms_witness");
            db.execute("DROP TABLE saved_wms_witness");
        }
        String startPhase=phase(), startPurchase=state();
        var service=restartedPaymentService();
        var first=service.refresh(7,1,NO);
        var second=restartedPaymentService().refresh(7,1,NO);
        System.out.printf("RAW gap=%s start=%s/%s expectedJob=%s first=%s/%s second=%s/%s stored=%s witness=%d merchant=%d audit=%d reaudit=%d%n",
            leaveCommitGap,startPhase,startPurchase,job,first.state(),first.handoffNo(),second.state(),second.handoffNo(),
            state(),rows("cocoflash_jky_wms_receipt"),rows("cocoflash_payment_receipt"),count(AUDIT),count(REAUDIT));
        return "PAID_WAIT_WAREHOUSE".equals(first.state()) && "PAID_WAIT_WAREHOUSE".equals(second.state()) &&
            "PAID_WAIT_WAREHOUSE".equals(state()) && first.handoffNo()!=null && first.handoffNo().equals(second.handoffNo()) &&
            (!leaveCommitGap || job.equals(second.handoffNo())) && rows("cocoflash_jky_wms_receipt")==1 && count(AUDIT)==1 && count(REAUDIT)==1;
    }

    boolean missingAndLatePaymentReceipt() throws Exception {
        paidSetup(); require("WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,NO).status()),"warehouse setup");
        db.execute("CREATE TABLE saved_payment_receipt AS SELECT * FROM cocoflash_payment_receipt");
        db.update("DELETE FROM cocoflash_payment_receipt WHERE order_no=?",NO);
        var a=restartedPaymentService().refresh(7,1,NO); var b=restartedPaymentService().refresh(7,1,NO);
        boolean missing="PAYMENT_CHECK_PENDING".equals(a.state()) && "PAYMENT_CHECK_PENDING".equals(b.state()) && rows("cocoflash_payment_receipt")==0 && a.handoffNo()==null && b.handoffNo()==null;
        require(missing,"missing historic payment receipt must not be recreated or promote");
        db.execute("INSERT INTO cocoflash_payment_receipt SELECT * FROM saved_payment_receipt");
        db.update("UPDATE cocoflash_payment_receipt SET observed_at=(SELECT claimed_at + INTERVAL 1000 MICROSECOND FROM cocoflash_jky_sale_command WHERE source_no=? AND action='AUDIT') WHERE order_no=?",NO,NO);
        var c=restartedPaymentService().refresh(7,1,NO); var d=restartedPaymentService().refresh(7,1,NO);
        boolean late="PAYMENT_CHECK_PENDING".equals(c.state()) && "PAYMENT_CHECK_PENDING".equals(d.state()) && c.handoffNo()==null && d.handoffNo()==null;
        db.update("DELETE FROM cocoflash_payment_receipt WHERE order_no=?",NO);
        db.execute("INSERT INTO cocoflash_payment_receipt SELECT * FROM saved_payment_receipt"); db.execute("DROP TABLE saved_payment_receipt");
        var recovered=restartedPaymentService().refresh(7,1,NO);
        System.out.printf("RAW missing=%s late=%s restored=%s state=%s audit=%d reaudit=%d%n",missing,late,recovered.state(),state(),count(AUDIT),count(REAUDIT));
        return missing && late && "PAID_WAIT_WAREHOUSE".equals(recovered.state()) && recovered.handoffNo()!=null && count(AUDIT)==1 && count(REAUDIT)==1;
    }
    boolean timerRecovery() throws Exception {
        paidSetup(); require("WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,NO).status()),"timer warehouse setup");
        for(String name:java.util.List.of("011_ordinary_after_sales.sql","016_transaction_desk.sql")) {
            String sql=java.nio.file.Files.readString(root.resolve("yshop-drink-boot3/sql/cocoflash").resolve(name));
            for(String part:sql.split(";")) if(part.contains("CREATE TABLE")) db.execute(part);
        }
        db.update("UPDATE cocoflash_purchase_order SET state='PAYMENT_CHECK_PENDING' WHERE order_no=?",NO);
        var job=new co.yixiang.yshop.module.order.service.cocoflash.OriginalRecoveryJob(db,store,service(),restartedPaymentService(),null,7,true);
        job.timer();
        System.out.printf("RAW timer state=%s audit=%d reaudit=%d witness=%d%n",state(),count(AUDIT),count(REAUDIT),rows("cocoflash_jky_wms_receipt"));
        return "PAID_WAIT_WAREHOUSE".equals(state()) && count(AUDIT)==1 && count(REAUDIT)==1 && rows("cocoflash_jky_wms_receipt")==1;
    }
    public static void main(String[] args) throws Exception {
        var audit=new PaymentProjectionRestart(Path.of(args[0]));
        boolean ordinary=audit.check(false), gap=audit.check(true), chronology=audit.missingAndLatePaymentReceipt(), timer=audit.timerRecovery();
        System.out.printf("%s ordinary-paid-refresh%n%s refresh-after-warehouse-commit-before-purchase-projection%n",
            ordinary?"EXPECTED":"COUNTEREXAMPLE",gap?"EXPECTED":"COUNTEREXAMPLE");
        System.out.println(chronology?"EXPECTED missing-late-payment-receipt":"COUNTEREXAMPLE missing-late-payment-receipt");
        System.out.println(timer?"EXPECTED scheduled-recovery":"COUNTEREXAMPLE scheduled-recovery");
        if(!ordinary || !gap || !chronology || !timer) System.exit(1);
    }
}
