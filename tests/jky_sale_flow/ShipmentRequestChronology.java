package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class ShipmentRequestChronology extends ApplicationAudit {
    ShipmentRequestChronology(Path root) { super(root); }
    void check(boolean ok,String label) { if(!ok) throw new AssertionError(label); }
    co.yixiang.yshop.module.order.service.cocoflash.JackyunSaleFlow direct() {
        var transport=new JackyunTradeService.Transport() {
            public com.fasterxml.jackson.databind.JsonNode call(String method,com.fasterxml.jackson.databind.node.ObjectNode body) throws java.io.IOException { return supplier.call(method,body); }
            public com.fasterxml.jackson.databind.JsonNode authorizedCall(String method,com.fasterxml.jackson.databind.node.ObjectNode body,String source,String trade) throws java.io.IOException {
                try { return supplier.authorizedCall(method,body,source,trade); }
                finally { if(AUDIT.equals(method)) supplier.byOriginal.get(source).data().put("tradeStatus",4112); }
            }
        };
        return new co.yixiang.yshop.module.order.service.cocoflash.JackyunSaleFlow(ds,store,JSON,transport,DICTIONARY,"worker");
    }
    boolean authority() throws Exception {
        var witness=db.queryForMap("SELECT trade_no,trade_id,job_no,observed_at FROM cocoflash_jky_wms_receipt WHERE source_no=?",NO);
        var type=Class.forName("co.yixiang.yshop.module.order.service.cocoflash.ShipmentAuthority");
        var constructor=type.getDeclaredConstructor(ObjectMapper.class,Clock.class); constructor.setAccessible(true);
        var method=type.getDeclaredMethod("matches",java.sql.Connection.class,String.class,String.class,String.class,String.class,Timestamp.class); method.setAccessible(true);
        try(var c=ds.getConnection()) {
            c.setAutoCommit(false);
            try { return (boolean)method.invoke(constructor.newInstance(JSON,Clock.systemDefaultZone()),c,NO,witness.get("trade_no"),witness.get("trade_id"),witness.get("job_no"),Timestamp.valueOf((java.time.LocalDateTime)witness.get("observed_at"))); }
            finally { c.rollback(); }
        }
    }
    void timing(boolean directPath) throws Exception {
        fresh(); hold(); paidReady();
        var result=(directPath?direct():flow).handoff(7,1,NO);
        check("WAREHOUSE_CONFIRMED".equals(result.status()),"completed original setup "+directPath);
        var saved=db.queryForObject("SELECT created_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",Timestamp.class,NO);
        check(authority(),"equal hold and request accepted "+directPath);
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=(SELECT held_observed_at - INTERVAL 1000 MICROSECOND FROM cocoflash_jky_sale WHERE source_no=?) WHERE order_no=?",NO,NO);
        check(!authority(),"request before hold denied "+directPath);
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=paid_at + INTERVAL 1000 MICROSECOND WHERE order_no=?",NO);
        check(!authority(),"request after payment denied "+directPath);
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=? WHERE order_no=?",saved,NO);
        check(authority(),"restored request accepted "+directPath);
        check(count(AUDIT)==1 && count(REAUDIT)==(directPath?0:1) && rows("cocoflash_jky_wms_receipt")==1,"no extra supplier action "+directPath);
        System.out.println("RAW request chronology direct="+directPath+" equal=true early=false late=false restored=true");
    }
    public static void main(String[] args) throws Exception { var t=new ShipmentRequestChronology(Path.of(args[0])); if(args.length==1 || "direct".equals(args[1])) t.timing(true); if(args.length==1 || "ordinary".equals(args[1])) t.timing(false); }
}
