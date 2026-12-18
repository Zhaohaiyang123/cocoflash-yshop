package co.yixiang.yshop.module.order.service.cocoflash.jackyun;
import co.yixiang.yshop.module.order.service.cocoflash.DecisionAudit;
import co.yixiang.yshop.module.order.service.cocoflash.JackyunPurchaseAuthorizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;

public class DecisionWireAudit {
    public static void main(String[] args) throws Exception {
        var ds=new JackyunLedgerTest.DS();
        try(var c=DecisionAudit.connection()) {
            DecisionAudit.setup(c,Path.of(args[0]));
            try(var s=c.createStatement()) { s.executeUpdate("DELETE FROM cocoflash_jky_sale"); }
        }
        var order=DecisionAudit.sale;
        var wire=new JackyunPurchaseLedgerTest.Wire(order);
        var ledger=new JackyunOrderLedger(ds);
        var service=new JackyunTradeService(ledger, wire, new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),
            "worker",new JackyunPurchaseAuthorizer(7,1,"worker",new ObjectMapper()));
        var initial=service.create(order,"synthetic-isolated");
        if(initial.outcome()!=JackyunTradeService.Outcome.RECONCILED || wire.writes!=1 || !"HELD".equals(ledger.find(order.source()).phase()))
            throw new AssertionError("failed positive synthetic setup");
        try(var c=DecisionAudit.connection(); var s=c.createStatement()) {
            s.executeUpdate("UPDATE cocoflash_purchase_order SET state='REFUND_PENDING'");
        }
        var result=service.act(order.source(),JackyunSaleClient.Action.CANCEL);
        var phase=ledger.find(order.source()).phase();
        boolean safe=result.outcome()==JackyunTradeService.Outcome.PRECONDITION_FAILED && wire.writes==1 && "HELD".equals(phase);
        System.out.println((safe?"EXPECTED":"COUNTEREXAMPLE")+" refund-pending trade and receipt absent, mock transport attempted CANCEL="+(wire.writes==2)+" ledgerPhase="+phase+" outcome="+result.outcome());
        if(!safe) System.exit(1);
    }
}
