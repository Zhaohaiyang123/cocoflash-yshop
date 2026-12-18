package co.yixiang.yshop.module.order.service.cocoflash;

import java.util.ArrayList;
import java.util.List;

/** Pure selection only; the service verifies evidence, permissions and locks. */
public final class OrdinaryAfterSaleDecisionPolicy {
    private OrdinaryAfterSaleDecisionPolicy() {}
    public static String status(String state, boolean instructionConflict, boolean historyConflict, boolean conflict, String refundState) {
        if (instructionConflict || historyConflict) return "VERIFY";
        if ("SUCCESS".equals(refundState)) return "SUCCESS";
        if ("FAILED".equals(refundState)) return "FAILED";
        if (conflict) return "VERIFY";
        return switch (state) {
            case "WAIT_STAFF", "WAIT_ERP" -> "PENDING_REVIEW";
            case "DECLINED" -> "DECLINED";
            case "WAIT_RETURN" -> "AWAIT_RETURN";
            case "READY_REFUND" -> "READY";
            case "REFUND_PENDING", "AUTO_STOP_PENDING" -> "PROCESSING";
            default -> "VERIFY";
        };
    }
    public static List<String> actions(String status, boolean review, boolean issue, boolean declineOnly, boolean resolveReceipt) {
        var actions=new ArrayList<String>(); actions.add("CHECK");
        if ("PENDING_REVIEW".equals(status) && review) { actions.add("REVIEW_DECLINE"); actions.add("REVIEW_RETURN"); actions.add("REVIEW_REFUND"); }
        if ("VERIFY".equals(status) && review && declineOnly) actions.add("REVIEW_DECLINE");
        if ("AWAIT_RETURN".equals(status) && review && resolveReceipt) actions.add("RESOLVE");
        if ("READY".equals(status) && issue) actions.add("REFUND");
        return actions;
    }
}
