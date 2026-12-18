package co.yixiang.yshop.module.order.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CheckoutTermSnapshotTest {
    @Test void oldSnapshotRoundTripsWithoutAddingTerm() throws Exception {
        var json = new ObjectMapper();
        var original = new CheckoutQuoteService.Snapshot("STORE", "1", "ACTIVE", null, 1,
                Map.of(), 1L, 10, List.of(), 1, 0, 100, 0, 100L, true, "");
        String before = json.writeValueAsString(original);
        assertFalse(before.contains("procurementReturnDays"));
        var read = json.readValue(before, CheckoutQuoteService.Snapshot.class);
        assertNull(read.procurementReturnDays());
        assertEquals(before, json.writeValueAsString(read));
        var current = new CheckoutQuoteService.Snapshot("STORE", "1", "ACTIVE", null, 1,
                Map.of(), 1L, 10, List.of(), 1, 0, 100, 0, 100L, true, "", 14);
        assertEquals(14, json.readValue(json.writeValueAsString(current), CheckoutQuoteService.Snapshot.class).procurementReturnDays());
        assertNotEquals(read, current);
    }
}
