import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.mysql.cj.jdbc.MysqlDataSource;
import java.sql.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;

public class MultiOriginalReadbackAudit {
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


        System.out.println("Question: can a separate valid original still be traced and refreshed after one earlier original loses its WMS receipt?");
        System.out.println("Falsifiers: a false lot/waybill, any supplier read for the now-unverified original, or the valid original blocked by that row.");
        System.out.println("Raw independent original: source 456, job "+job.path("orderNo")+", tracking "+oms.get(0).path("mainPostid"));
        sql(db,"INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,shortages_json,created_at,updated_at) VALUES('457',1,2,'q2',?,'PAID','[]','2025-01-01 00:00:00','2025-01-01 00:00:00')",quote.toString());
        String line2="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        sql(db,"INSERT INTO cocoflash_purchase_order_line VALUES(?,'457',42,?)",line2,item.toString());
        var sale2=sale.deepCopy().put("source","457");
        ((ObjectNode)sale2.path("lines").get(0)).put("sourceLine",line2);
        sql(db,"INSERT INTO cocoflash_jky_sale(source_no,order_json,trade_no,trade_id,wms_job_no,wms_observed_at,phase,isolation_marker) VALUES('457',?,'SALE2','TRADE2','JOB2','2025-01-01 08:01:00','WAREHOUSE_CONFIRMED','FIXTURE')",sale2.toString());
        sql(db,"INSERT INTO cocoflash_jky_wms_receipt VALUES('457','SALE2','TRADE2','JOB2','2025-01-01 08:01:00')");
        var oms2=oms.deepCopy(); var packs2=packs.deepCopy(); var job2=job.deepCopy().put("orderNo","JOB2").put("erporderNo","SALE2").put("platOrderNo","457");
        for(int i=0;i<2;i++) {
            ((ObjectNode)oms2.get(i)).put("tradeNo","SALE2").put("mainPostid","T2-"+i);
            var p=(ObjectNode)packs2.get(i);p.put("orderNo","JOB2").put("relNo","SALE2").put("logisticNo","T2-"+i);
            ((ObjectNode)p.path("packDetailList").get(0)).put("batchNo","LOT-SECOND");
        }
        var calls=new java.util.ArrayList<String>();
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport(){
            public JsonNode call(String method,ObjectNode body) {
                calls.add(method+" "+body);
                return switch(method){
                    case "oms.trade.package.querylist" -> wrap(body.path("tradeNos").get(0).asText().equals("SALE2")?oms2:oms);
                    case "wms.order.query-info" -> wrap(J.createArrayNode().add(body.path("erpOrderNo").asText().equals("SALE2")?job2:job));
                    case "wms.order.packlist" -> wrap(body.path("orderNo").asText().equals("JOB2")?packs2:packs);
                    default -> throw new AssertionError("unapproved method "+method);
                };
            }
            public JsonNode authorizedCall(String m,ObjectNode b,String o,String t){throw new AssertionError("supplier write "+m);}
        };
        var clock=Clock.fixed(Instant.parse("2025-01-02T00:00:00Z"),ZoneOffset.UTC);
        var feed=new JackyunShipmentFeed(db,transport,MultiOriginalReadbackAudit::witness,(tenant,staff)->tenant==1 && staff==9,clock);
        result("each original produces two separately verified customer parcels",
            feed.refreshMember(1,2,"456").packages().size()==2 && feed.refreshMember(1,2,"457").packages().size()==2);
        result("lot belonging only to second original is traceable",feed.staffTrace(1,9,"LOT-SECOND",null,10).orders().stream().map(r->r.orderNo()).toList().equals(java.util.List.of("457")));
        sql(db,"DELETE FROM cocoflash_jky_wms_receipt WHERE source_no='456'");
        calls.clear();
        result("failed exact receipt and another member both block vendor access",refused(()->feed.refreshMember(1,2,"456")) && refused(()->feed.refreshMember(1,7,"457")) && calls.isEmpty());
        result("second original still has exact cached waybill",feed.staffTracking(1,9,"T2-0").orElseThrow().orderNo().equals("457") && calls.isEmpty());
        try {
            var trace=feed.staffTrace(1,9,"LOT-SECOND",null,10);
            result("second original remains independently traceable",trace.orders().stream().map(r->r.orderNo()).toList().equals(java.util.List.of("457")));
        } catch(java.io.IOException e){
            System.out.println("Unrelated receipt break aborted lot: "+e.getMessage());
            result("second original remains independently traceable",false);
        }
        result("no vendor call on any cached or permission control",calls.isEmpty());
        sql(db,"UPDATE cocoflash_jky_shipment_book SET updated_at='2025-01-01 08:00:00' WHERE order_no='456'");
        sql(db,"UPDATE cocoflash_jky_shipment_book SET updated_at='2025-01-01 08:01:00' WHERE order_no='457'");
        System.out.println("Due page limit 2 with exactly 2 fixture candidates: "+feed.due(1,2));
        boolean progressed=false;
        for(int tick=1;tick<=3;tick++) {
            var page=feed.due(1,1);
            System.out.println("Due tick "+tick+": "+page);
            for(String no:page) {
                if(!refused(()->feed.refreshMember(1,2,no)) && no.equals("457"))progressed=true;
            }
        }
        result("bounded worker progresses beyond a failed earlier candidate",progressed);
        int beforeDirect=calls.size();
        result("direct otherwise identical refresh still confirms second original",
            feed.refreshMember(1,2,"457").packages().size()==2 && calls.size()==beforeDirect+3 && calls.get(beforeDirect).contains("SALE2"));
        result("wrong tenant and staff cannot trace",refused(()->feed.staffTrace(2,9,"LOT-SECOND",null,10)) && refused(()->feed.staffTrace(1,8,"LOT-SECOND",null,10)));
        result("lot comparisons are exact and literal",feed.staffTrace(1,9,"LOT%",null,10).orders().isEmpty()
            && feed.staffTrace(1,9,"lot-second",null,10).orders().isEmpty()
            && feed.staffTrace(1,9,"LOT-SECOND ",null,10).orders().isEmpty());
        result("damaged matching original is not reported as empty",refused(()->feed.staffTrace(1,9,"LOT1",null,10)));
        sql(db,"INSERT INTO cocoflash_jky_wms_receipt VALUES('456','SALE','TRADE','JOB','2025-01-01 08:00:00')");
        result("exact original receipt repair restores trace",feed.staffTrace(1,9,"LOT1",null,10).orders().stream().map(r->r.orderNo()).toList().equals(java.util.List.of("456")));
        sql(db,"UPDATE cocoflash_jky_shipment_book SET evidence_json=JSON_SET(evidence_json,'$.parcels[0].lines[0].lot','LOT-SECOND') WHERE order_no='456'");
        var page1=feed.staffTrace(1,9,"LOT-SECOND",null,1);
        var page2=feed.staffTrace(1,9,"LOT-SECOND",page1.nextCursor(),1);
        result("matching originals use bounded keyset pages",page1.orders().size()==1 && page1.orders().get(0).orderNo().equals("456") && "456".equals(page1.nextCursor()) && page2.orders().size()==1 && page2.orders().get(0).orderNo().equals("457") && page2.nextCursor()==null);
        AtomicInteger access=new AtomicInteger();
        var revoked=new JackyunShipmentFeed(db,transport,MultiOriginalReadbackAudit::witness,(tenant,staff)->tenant==1 && staff==9 && access.incrementAndGet()==1,clock);
        result("staff permission is rechecked for each candidate",refused(()->revoked.staffTrace(1,9,"LOT-SECOND",null,10)));
        sql(db,"UPDATE cocoflash_jky_shipment_book SET evidence_json=JSON_SET(evidence_json,'$.parcels[0].lines[0].lot','LOT1') WHERE order_no='456'");
        sql(db,"UPDATE cocoflash_jky_shipment_book SET evidence_json=JSON_SET(evidence_json,'$.parcels[0].lines[0].lot','LOT%_') WHERE order_no='457'");
        result("percent and underscore in lot are literal",feed.staffTrace(1,9,"LOT%_",null,10).orders().stream().map(r->r.orderNo()).toList().equals(java.util.List.of("457")) && feed.staffTrace(1,9,"LOTXY",null,10).orders().isEmpty());
        sql(db,"DELETE FROM cocoflash_jky_wms_receipt WHERE source_no='456'");
        for(int n=454;n<=455;n++) {
            String id=Integer.toString(n), newLine=String.format("%032d",n);
            sql(db,"INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,shortages_json,created_at,updated_at) VALUES(?,1,2,?,?,'PAID','[]','2025-01-01 00:00:00','2025-01-01 00:00:00')",id,"q"+id,quote.toString());
            sql(db,"INSERT INTO cocoflash_purchase_order_line VALUES(?,?,42,?)",newLine,id,item.toString());
            var invalid=sale.deepCopy().put("source",id); ((ObjectNode)invalid.path("lines").get(0)).put("sourceLine",newLine);
            sql(db,"INSERT INTO cocoflash_jky_sale(source_no,order_json,trade_no,trade_id,wms_job_no,wms_observed_at,phase,isolation_marker) VALUES(?,?,?, ?,?,'2025-01-01 08:00:00','WAREHOUSE_CONFIRMED','FIXTURE')",id,invalid.toString(),"S"+id,"T"+id,"J"+id);
        }
        sql(db,"UPDATE cocoflash_jky_shipment_book SET updated_at='2025-01-01 08:01:00' WHERE order_no IN ('456','457')");
        var fair=new JackyunShipmentFeed(db,transport,MultiOriginalReadbackAudit::witness,(tenant,staff)->tenant==1 && staff==9,clock);
        calls.clear(); var visited=new java.util.ArrayList<String>(); boolean healthy=false;
        for(int tick=0;tick<4;tick++) {
            var page=fair.due(1,1); check(page.size()==1,"one bounded candidate"); String id=page.get(0); visited.add(id);
            if(id.equals("457")) healthy=!refused(()->fair.refreshMember(1,2,id));
            else check(refused(()->fair.refreshMember(1,2,id)),"invalid original must not read");
        }
        result("three invalid originals cannot starve later healthy original",visited.equals(java.util.List.of("454","455","456","457")) && healthy && calls.size()==3 && calls.get(0).contains("SALE2"));
        sql(db,"INSERT INTO cocoflash_jky_wms_receipt VALUES('456','SALE','TRADE','JOB','2025-01-01 08:00:00')");
        var afterRepair=new java.util.ArrayList<String>();
        for(int tick=0;tick<4;tick++) afterRepair.addAll(fair.due(1,1));
        result("repaired original reenters bounded rotation",afterRepair.contains("456") && !refused(()->fair.refreshMember(1,2,"456")));
        System.out.println("passed="+passed+"/"+total);
        if(passed!=total) throw new AssertionError("multi-original controls failed");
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
