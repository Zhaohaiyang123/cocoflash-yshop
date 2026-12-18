import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.mysql.cj.jdbc.MysqlDataSource;
import java.sql.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;

public class FeedCorrectionTest {
    static final ObjectMapper J=new ObjectMapper();
    static void check(boolean ok,String what) { if(!ok) throw new AssertionError(what); }
    static void sql(MysqlDataSource db,String sql,Object... values) throws Exception { try(var c=db.getConnection();var p=c.prepareStatement(sql)) { for(int i=0;i<values.length;i++)p.setObject(i+1,values[i]); p.executeUpdate(); } }
    static ObjectNode wrap(ArrayNode rows) { var n=J.createObjectNode().put("code",200); n.putObject("result").put("contextId","receipt").set("data",rows); return n; }
    static boolean witness(Connection c,String source,String trade,String tradeId,String job,Timestamp observed) throws Exception {
        try(var p=c.prepareStatement("SELECT trade_no,trade_id,job_no,observed_at FROM cocoflash_jky_wms_receipt WHERE source_no=?")) {
            p.setString(1,source); try(var r=p.executeQuery()) { return r.next() && trade.equals(r.getString(1)) && tradeId.equals(r.getString(2)) && job.equals(r.getString(3)) && observed.equals(r.getTimestamp(4)) && !r.next(); }
        }
    }
    public static void main(String[] args) throws Exception {
        var db=new MysqlDataSource();db.setURL(System.getenv("JKY_TEST_URL"));db.setUser(System.getenv("JKY_TEST_USER"));db.setPassword(System.getenv("JKY_TEST_PASSWORD"));
        String sku="2622093239546479489",line="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        var item=J.createObjectNode().put("skuId",42).put("erpInstance","jackyun-test-company-0002").put("erpSkuId",sku).put("boxes",2).put("unitFen",10).put("lineFen",20);
        var quote=J.createObjectNode().put("boxes",2).put("goodsFen",20).put("freightFen",0).put("totalFen",20);quote.putArray("lines").add(item);
        var sale=J.createObjectNode().put("source","456").put("shopId","2625123664451371264").put("shopName","可可闪电0002流程联调").put("warehouseId","2625123451488633856");
        sale.putArray("lines").addObject().put("sourceLine",line).put("skuId",sku).put("goodsId","2622093239546479488").put("goodsNo","CFH5G261127AE47").put("barcode","CFH5B261127AE47SKU").put("specName","接口测试规格").put("unit","盒").put("quantity",2).put("unitFen",10);
        sql(db,"INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,shortages_json,created_at,updated_at) VALUES('456',1,2,'q',?,'PAID','[]','2025-01-01 00:00:00','2025-01-01 00:00:00')",quote.toString());
        sql(db,"INSERT INTO cocoflash_purchase_order_line VALUES(?,'456',42,?)",line,item.toString());
        sql(db,"INSERT INTO cocoflash_jky_sale(source_no,order_json,trade_no,trade_id,wms_job_no,wms_observed_at,phase,isolation_marker) VALUES('456',?,'SALE','TRADE','JOB','2025-01-01 08:00:00','WAREHOUSE_CONFIRMED','FIXTURE')",sale.toString());
        sql(db,"INSERT INTO cocoflash_jky_wms_receipt VALUES('456','SALE','TRADE','JOB','2025-01-01 08:00:00')");
        var oms=J.createArrayNode(); var packs=J.createArrayNode();
        for(int i=1;i<=2;i++) { String id="P"+i,track="T"+i;
            oms.addObject().put("tradeNo","SALE").put("packNo",id).put("mainPostid",track).put("logisticName","carrier").put("sellCount",1).put("consignTime","1735689600000");
            var p=packs.addObject().put("orderNo","JOB").put("relNo","SALE").put("packNo",id).put("logisticNo",track).put("logisticName","carrier").put("finishTime","2025-01-01 08:00:00");
            p.putArray("packDetailList").addObject().put("packNo",id).put("skuId",sku).put("unitName","盒").put("packCount",1).put("batchNo","LOT"+i);
        }
        var job=J.createObjectNode().put("orderNo","JOB").put("erporderNo","SALE").put("platOrderNo","456").put("warehouseId","2625123451488633856").put("shopId","2625123664451371264").put("warehouseCode","CF0002W261201").put("packAmount",2).put("orderStatus",7).put("finishTime","2025-01-01 08:00:00");
        job.putArray("goodsDetail").addObject().put("skuId",sku).put("unit","盒").put("goodsNo","CFH5G261127AE47").put("skuBarcode","CFH5B261127AE47SKU").put("skuName","接口测试规格").put("sellCount",2).putNull("actualCount");

        System.out.println("Question: do scoped read gaps stay explicit, and can a changed coherent WMS identity carry old parcel proof?");
        System.out.println("Falsifiers: stale book after a paired identity change, new proof after a mid-read change, an external write, cross-owner access, or a vanished independent OMS contradiction.");
        System.out.println("Raw parcel: "+oms.get(0).path("packNo")+"/"+oms.get(0).path("mainPostid")+" lot="+packs.get(0).path("packDetailList").get(0).path("batchNo"));
        var calls=new java.util.ArrayList<String>();
        int[] mode={0};
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws java.io.IOException {
                calls.add(method+" "+body);
                if(mode[0]==2 && method.equals("wms.order.query-info")) throw new java.io.IOException("source gap");
                if(mode[0]==4 && method.equals("wms.order.packlist")) throw new java.io.IOException("source gap");
                if(mode[0]==5 && method.equals("wms.order.query-info")) throw new IllegalStateException("source gap");
                if(mode[0]==7 && method.equals("wms.order.packlist")) throw new IllegalStateException("source gap");
                if(mode[0]==8 && method.equals("wms.order.query-info")) { var wrong=job.deepCopy().put("warehouseId","foreign"); return wrap(J.createArrayNode().add(wrong)); }
                if(mode[0]==6 && method.equals("wms.order.query-info")) { var bad=wrap(J.createArrayNode().add(job)); ((ObjectNode)bad.path("result")).putObject("pageInfo").put("total",2).put("hasMore",true); return bad; }
                if(mode[0]==3 && method.equals("wms.order.packlist")) {
                    mode[0]=0;
                    try { identity(db,"TRADE-RACING","2025-01-01 08:00:02"); }
                    catch(Exception e){throw new AssertionError(e);}
                }
                return switch(method) {
                    case "oms.trade.package.querylist" -> wrap(oms);
                    case "wms.order.query-info" -> wrap(J.createArrayNode().add(job));
                    case "wms.order.packlist" -> wrap(packs);
                    default -> throw new AssertionError("unexpected method "+method);
                };
            }
            public JsonNode authorizedCall(String m,ObjectNode b,String o,String t) { throw new AssertionError("supplier write "+m); }
        };
        var clock=Clock.fixed(Instant.parse("2025-01-02T00:00:00Z"),ZoneOffset.UTC);
        var feed=new JackyunShipmentFeed(db,transport,FeedCorrectionTest::witness,(tenant,staff)->(tenant==1 || tenant==3) && staff==9,clock);
        var initial=feed.refreshMember(1,2,"456");
        result("two exact packages and original line only", initial.packages().size()==2 && initial.shippedBoxes()==2 && initial.packages().stream().allMatch(p->p.lines().get(0).lineId().equals(line) && p.pickedUpAt()==null && p.signedAt()==null));
        result("read transport exactly scoped: "+calls,calls.size()==3 && calls.get(0).contains("\"tradeNos\":[\"SALE\"]") && calls.get(1).endsWith("{\"erpOrderNo\":\"SALE\"}") && calls.get(2).endsWith("{\"orderNo\":\"JOB\"}"));
        calls.clear();
        result("member and staff denials plus tenant-isolated exact tracking",
          refused(()->feed.refreshMember(1,3,"456")) && refused(()->feed.refreshStaff(1,8,"456")) &&
          refused(()->feed.cachedStaff(3,9,"456")) && feed.staffTracking(3,9,"T1").isEmpty() && feed.staffTracking(1,9,"t1").isEmpty() && calls.isEmpty());
        var trace=feed.staffTrace(1,9,"LOT1",null,10);
        result("staff sees exact tracking and only the exact lot line locally", feed.staffTracking(1,9,"T1").isPresent() && trace.orders().size()==1 && trace.orders().get(0).packages().size()==1 && trace.orders().get(0).packages().get(0).lines().size()==1 && calls.isEmpty());
        sql(db,"UPDATE cocoflash_jky_wms_receipt SET trade_id='BROKEN'");
        result("mismatched witness denies cache and refresh before transport", refused(()->feed.cachedMember(1,2,"456")) && refused(()->feed.refreshMember(1,2,"456")) && calls.isEmpty());
        identity(db,"TRADE-NEW","2025-01-01 08:00:01");
        result("coherently changed tradeId/time invalidates retained evidence", refused(()->feed.cachedMember(1,2,"456")) && refused(()->feed.cachedStaff(1,9,"456")) && refused(()->feed.staffTracking(1,9,"T1")) && refused(()->feed.staffTrace(1,9,"LOT1",null,10)) && refused(()->feed.refreshMember(1,2,"456")));
        identity(db,"TRADE","2025-01-01 08:00:00");
        ((ObjectNode)oms.get(0)).put("sendTime","1735686000000");
        mode[0]=2;
        var gap=feed.refreshMember(1,2,"456");
        result("failed job lookup retains previous packages with uncertainty", gap.packages().size()==2 && gap.incompleteReason()!=null);
        String attempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        System.out.println("Proved impossible OMS sequence beside WMS job gap: "+attempt);
        result("failed WMS job lookup retains independently proved reversed OMS reason",attempt.contains("OMS_CHRONOLOGY_INVALID"));
        for(int testMode:new int[]{4,5,6,7,8}) {
            mode[0]=testMode; var gap2=feed.refreshMember(1,2,"456");
            String a=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
            result("WMS failure mode "+testMode+" retains old packages and both reasons",gap2.packages().size()==2 && a.contains("OMS_CHRONOLOGY_INVALID") && a.contains("READ_READ_INCOMPLETE"));
        }
        mode[0]=0;
        ((ObjectNode)oms.get(0)).remove("sendTime");
        mode[0]=4; var sound=feed.refreshMember(1,2,"456");
        String soundAttempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        result("sound OMS beside WMS failure retains packages without invented contradiction",sound.packages().size()==2 && soundAttempt.contains("READ_READ_INCOMPLETE") && !soundAttempt.contains("OMS_CHRONOLOGY_INVALID"));
        mode[0]=0; result("normal read recovers",feed.refreshMember(1,2,"456").packages().size()==2);
        String validScope=query(db,"SELECT scope_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        sql(db,"UPDATE cocoflash_jky_shipment_book SET scope_json=JSON_REMOVE(scope_json,'$.tradeId','$.wmsObservedAt') WHERE order_no='456'");
        result("legacy scope without immutable authority cannot rebind",refused(()->feed.cachedMember(1,2,"456")) && refused(()->feed.refreshMember(1,2,"456")));
        sql(db,"UPDATE cocoflash_jky_shipment_book SET scope_json=? WHERE order_no='456'",validScope);
        sql(db,"DELETE FROM cocoflash_jky_shipment_tracking");
        sql(db,"DELETE FROM cocoflash_jky_shipment_book");
        mode[0]=3;
        boolean rejected=refused(()->feed.refreshMember(1,2,"456"));
        String retained=query(db,"SELECT COALESCE(JSON_LENGTH(evidence_json),0) FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        System.out.println("Paired change during supplier call: rejected="+rejected+", persisted evidence fields="+retained);
        result("paired WMS change during read rejects stale result and stores no parcel",rejected && ("0".equals(retained) || retained==null));
        System.out.println("passed="+passed+"/"+total); if(passed!=total) throw new AssertionError("correction controls failed");
    }
    static int passed,total;
    static void result(String s,boolean ok){total++;if(ok)passed++;System.out.println((ok?"PASS ":"FAIL ")+s);}
    interface Checked {void run() throws Exception;}
    static boolean refused(Checked action) throws Exception {try {action.run();return false;} catch(java.io.IOException expected){return true;}}
    static void identity(MysqlDataSource db,String trade,String observed) throws SQLException {
        try(var c=db.getConnection()){
            c.setAutoCommit(false);
            try(var p=c.prepareStatement("UPDATE cocoflash_jky_sale SET trade_id=?,wms_observed_at=? WHERE source_no='456'");
                var q=c.prepareStatement("UPDATE cocoflash_jky_wms_receipt SET trade_id=?,observed_at=? WHERE source_no='456'")){
                for(var statement:java.util.List.of(p,q)){statement.setString(1,trade);statement.setString(2,observed);statement.executeUpdate();}
            }
            c.commit();
        }
    }
    static String query(MysqlDataSource db,String sql) throws SQLException {
        try(var c=db.getConnection();var s=c.createStatement();var r=s.executeQuery(sql)){return r.next()?r.getString(1):null;}
    }
}
