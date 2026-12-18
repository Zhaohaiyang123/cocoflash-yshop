package co.yixiang.yshop.module.order.service.cocoflash;

/** Allocation is conservative until a matching settled refund and receipt exist. */
public class OccupiedBoxesTest {
    private static void expect(long expected,String state,String merchant,boolean returned,boolean receipt,long boxes,Long effective) {
        long actual=OrdinaryAfterSaleService.projectOccupiedBoxes(state,merchant,returned,receipt,boxes,effective);
        if (actual!=expected) throw new AssertionError(state+"/"+merchant+" expected "+expected+" but got "+actual);
    }
    public static void main(String[] args) {
        expect(0,"DECLINED",null,true,false,3,null);
        expect(0,"REFUND_FAILED","FAILED",false,false,3,null);
        expect(3,"REFUND_FAILED","FAILED",true,false,3,null);
        expect(0,"REFUND_FAILED","FAILED",true,true,3,null);
        expect(3,"REFUND_FAILED",null,true,true,3,null);
        expect(3,"REFUND_PENDING","SUCCESS",true,true,3,1L);
        expect(3,"REFUNDED",null,true,true,3,1L);
        expect(3,"REFUNDED","SUCCESS",true,false,3,1L);
        expect(1,"REFUNDED","SUCCESS",true,true,3,1L);
        expect(3,"REFUNDED","SUCCESS",true,true,3,4L);
        expect(3,"REFUNDED","SUCCESS",true,true,3,-1L);
        System.out.println("OccupiedBoxesTest: PASS");
    }
}
