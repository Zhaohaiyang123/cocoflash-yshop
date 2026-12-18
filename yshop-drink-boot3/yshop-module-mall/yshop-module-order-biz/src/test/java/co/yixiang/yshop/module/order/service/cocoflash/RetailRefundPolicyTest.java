package co.yixiang.yshop.module.order.service.cocoflash;

import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.*;

class RetailRefundPolicyTest {
    @Test void earlyBoundaryUsesOriginalApplicationTime() {
        var accepted=LocalDateTime.of(2026,12,1,12,0);
        assertTrue(RetailRefundPolicy.early("RETAIL",accepted,accepted.plusSeconds(60)));
        assertFalse(RetailRefundPolicy.early("RETAIL",accepted,accepted.plusSeconds(60).plusNanos(1)));
        assertFalse(RetailRefundPolicy.early("RETAIL",accepted,accepted.plusSeconds(61)));
        assertFalse(RetailRefundPolicy.early("STORE",accepted,accepted));
        assertFalse(RetailRefundPolicy.early("WHOLESALE",accepted,accepted));
        assertFalse(RetailRefundPolicy.early("RETAIL",null,accepted));
        assertFalse(RetailRefundPolicy.early("RETAIL",accepted,accepted.minusNanos(1)));
    }
    @Test void monthlyRequiresEveryIndependentFact() {
        assertTrue(RetailRefundPolicy.monthly("RETAIL",true,true,true,true,false));
        assertFalse(RetailRefundPolicy.monthly("STORE",true,true,true,true,false));
        assertFalse(RetailRefundPolicy.monthly("RETAIL",false,true,true,true,false));
        assertFalse(RetailRefundPolicy.monthly("RETAIL",true,false,true,true,false));
        assertFalse(RetailRefundPolicy.monthly("RETAIL",true,true,false,true,false));
        assertFalse(RetailRefundPolicy.monthly("RETAIL",true,true,true,false,false));
        assertFalse(RetailRefundPolicy.monthly("RETAIL",true,true,true,true,true));
    }
}
