import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.mysql.cj.jdbc.MysqlDataSource;
import java.sql.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;

public class ShipmentFeedTest {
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
        AtomicInteger calls=new AtomicInteger(); boolean[] down={false};
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws java.io.IOException { calls.incrementAndGet(); if(down[0]) throw new java.io.IOException("offline"); return switch(method) { case "oms.trade.package.querylist" -> wrap(oms); case "wms.order.query-info" -> wrap(J.createArrayNode().add(job)); case "wms.order.packlist" -> wrap(packs); default -> throw new AssertionError(method); }; }
            public JsonNode authorizedCall(String m,ObjectNode b,String o,String t) { throw new AssertionError("write not allowed"); }
        };
        var clock=Clock.fixed(Instant.parse("2025-01-02T00:00:00Z"),ZoneOffset.UTC);
        var feed=new JackyunShipmentFeed(db,transport,ShipmentFeedTest::witness,(tenant,staff)->tenant==1 && staff==9,clock);
        var result=feed.refreshMember(1,2,"456"); check(result.packages().size()==2 && result.shippedBoxes()==2 && result.packages().get(0).lines().get(0).lineId().equals(line),"two packages and original line");
        int count=calls.get(); check(feed.cachedStaff(1,9,"456").packages().size()==2 && feed.staffTracking(1,9,"T1").isPresent() && feed.staffTrace(1,9,"LOT1",null,10).orders().size()==1 && calls.get()==count,"cached routes stay local");
        try { feed.cachedStaff(1,8,"456"); throw new AssertionError("staff bypass"); } catch(java.io.IOException expected) { check(expected.getMessage().equals("SHIPMENT_STAFF_FORBIDDEN"),"staff denial"); }
        try { feed.cachedMember(1,3,"456"); throw new AssertionError("member bypass"); } catch(java.io.IOException expected) { }
        down[0]=true; result=feed.refreshMember(1,2,"456"); check(result.packages().size()==2 && result.incompleteReason()!=null,"failed refresh retains prior proof");
        sql(db,"UPDATE cocoflash_jky_wms_receipt SET job_no='OTHER' WHERE source_no='456'");
        try { feed.cachedMember(1,2,"456"); throw new AssertionError("changed witness accepted"); } catch(java.io.IOException expected) { }
        System.out.println("feed synthetic two parcel, cache, identity, incomplete and witness controls passed");
    }
}
