import co.yixiang.yshop.module.order.service.cocoflash.OrdinaryAfterSaleDecisionPolicy;
import java.util.List;

public class DecisionPolicyExercise {
    public static void main(String[] args) {
        Object[][] cases = {
            {"WAIT_STAFF",false,false,false,null,true,false,false,false,"PENDING_REVIEW",List.of("CHECK","REVIEW_DECLINE","REVIEW_RETURN","REVIEW_REFUND")},
            {"READY_REFUND",false,false,false,null,true,false,false,false,"READY",List.of("CHECK")},
            {"READY_REFUND",false,false,false,null,false,true,false,false,"READY",List.of("CHECK","REFUND")},
            {"READY_REFUND",true,false,false,"SUCCESS",true,true,true,false,"VERIFY",List.of("CHECK","REVIEW_DECLINE")},
            {"WAIT_RETURN",false,false,false,null,true,false,false,true,"AWAIT_RETURN",List.of("CHECK","RESOLVE")},
            {"WAIT_RETURN",false,true,false,null,true,true,false,true,"VERIFY",List.of("CHECK")},
            {"READY_REFUND",false,false,true,null,true,true,false,false,"VERIFY",List.of("CHECK")},
            {"UNKNOWN",false,false,false,null,true,true,false,false,"VERIFY",List.of("CHECK")},
            {"REFUND_PENDING",false,false,false,"FAILED",true,true,false,false,"FAILED",List.of("CHECK")},
            {"READY_REFUND",false,false,true,"SUCCESS",false,false,false,false,"SUCCESS",List.of("CHECK")},
        };
        for (int i=0;i<cases.length;i++) {
            var c=cases[i];
            String status=OrdinaryAfterSaleDecisionPolicy.status((String)c[0],(boolean)c[1],(boolean)c[2],(boolean)c[3],(String)c[4]);
            var actions=OrdinaryAfterSaleDecisionPolicy.actions(status,(boolean)c[5],(boolean)c[6],(boolean)c[7],(boolean)c[8]);
            if (!status.equals(c[9]) || !actions.equals(c[10])) throw new AssertionError("case "+i+" expected "+c[9]+" "+c[10]+" got "+status+" "+actions);
        }
        System.out.println("Decision policy: "+cases.length+" cases passed; pure selection only, no evidence or service checks");
    }
}
