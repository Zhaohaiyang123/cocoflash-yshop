package co.yixiang.yshop.module.member.api.cocoflash;


/** Trusted purchase identity, derived from the existing member principal. */
public interface BuyerQualificationApi {
    record Buyer(String role, String subjectId, String state, String validUntil) {}
    Buyer effectiveBuyer(long tenantId, long memberId);
}
