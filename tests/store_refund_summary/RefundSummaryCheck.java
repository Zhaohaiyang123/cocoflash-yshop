package co.yixiang.yshop.module.order.service.cocoflash;
import java.util.*;
public class RefundSummaryCheck {
    static int count;
    static void check(String name, boolean ok) { count++; if (!ok) throw new AssertionError(name); }
    static Map<String,Object> item() {
        var a=new HashMap<String,Object>();
        a.put("orderNo","O1"); a.put("afterSaleNo","A1"); a.put("refundNo","R1");
        a.put("state","REFUNDED"); a.put("approvedFen",1800L); a.put("simulated",true);
        a.put("refund",Map.of("state","SUCCESS","amountFen",1800L,"simulated",true));
        a.put("details","PRIVATE"); return a;
    }
    public static void main(String[] args) {
        var a=item(); var r=OrdinaryRefundSummary.project("O1",a);
        check("verified same original",r!=null && r.get("amountFen").equals(1800L));
        check("no case data spill",r.size()==5 && !r.containsKey("details"));
        check("wrong original",OrdinaryRefundSummary.project("O2",a)==null);
        a.put("approvedFen",1799L); check("wrong amount",OrdinaryRefundSummary.project("O1",a)==null);
        a=item(); a.put("refund",null); check("missing evidence",OrdinaryRefundSummary.project("O1",a)==null);
        a=item(); a.put("state","REFUND_PENDING"); check("conflicting state",OrdinaryRefundSummary.project("O1",a)==null);
        a=item(); a.put("simulated",false); check("missing simulation authority",OrdinaryRefundSummary.project("O1",a)==null);
        a=item(); a.put("refundNo",""); check("missing identity",OrdinaryRefundSummary.project("O1",a)==null);
        a=item(); a.put("approvedFen",1.5); check("fractional amount",OrdinaryRefundSummary.project("O1",a)==null);
        System.out.println("PASS "+count+"/"+count+" projection checks");
    }
}
