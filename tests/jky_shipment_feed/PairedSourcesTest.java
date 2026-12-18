import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.mysql.cj.jdbc.MysqlDataSource;
import java.sql.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;

public class PairedSourcesTest {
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
        String[] omsMode={"clean"};
        String[] wmsMode={"exact"};
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws java.io.IOException {
                calls.add(method);
                return switch (method) {
                    case "oms.trade.package.querylist" -> switch (omsMode[0]) {
                        case "invalid-envelope" -> J.createObjectNode().put("code",500);
                        case "throws" -> throw new java.io.IOException("sales unavailable");
                        case "duplicate-pack" -> { var reply=oms.deepCopy(); reply.add(oms.get(0).deepCopy()); yield wrap(reply); }
                        case "quantity-excess" -> { var reply=oms.deepCopy(); ((ObjectNode)reply.get(0)).put("sellCount",3); yield wrap(reply); }
                        case "foreign-trade" -> { var reply=oms.deepCopy(); ((ObjectNode)reply.get(0)).put("tradeNo","FOREIGN"); yield wrap(reply); }
                        case "malformed" -> J.createObjectNode().put("code",200);
                        case "reversed" -> {
                            var reply=oms.deepCopy();
                            ((ObjectNode)reply.get(0)).put("sendTime","1735686000000");
                            yield wrap(reply);
                        }
                        default -> wrap(oms);
                    };
                    case "wms.order.query-info" -> switch (wmsMode[0]) {
                        case "foreign" -> wrap(J.createArrayNode().add(job.deepCopy().put("warehouseId","foreign")));
                        case "wrong-job" -> wrap(J.createArrayNode().add(job.deepCopy().put("orderNo","UNKNOWN")));
                        case "malformed" -> J.createObjectNode().put("code",200);
                        case "job-time" -> wrap(J.createArrayNode().add(job.deepCopy().put("gmtCreate","2025-01-01 09:00:00")));
                        case "job-quantity" -> { var bad=job.deepCopy(); ((ObjectNode)bad.path("goodsDetail").get(0)).put("sellCount",3); yield wrap(J.createArrayNode().add(bad)); }
                        case "packlist-fails","exact","pack-excess","pack-foreign","lot-missing" -> wrap(J.createArrayNode().add(job));
                        case "job-fails" -> throw new java.io.IOException("job source gap");
                        default -> throw new AssertionError(wmsMode[0]);
                    };
                    case "wms.order.packlist" -> {
                        if (wmsMode[0].equals("packlist-fails") || wmsMode[0].equals("job-time")) throw new java.io.IOException("packlist source gap");
                        if(wmsMode[0].equals("pack-excess") || wmsMode[0].equals("pack-foreign") || wmsMode[0].equals("lot-missing")) {
                            var altered=packs.deepCopy(); var lineNode=(ObjectNode)altered.get(0).path("packDetailList").get(0);
                            if(wmsMode[0].equals("pack-excess")) lineNode.put("packCount",3); else if(wmsMode[0].equals("pack-foreign")) lineNode.put("skuId","FOREIGN"); else lineNode.putNull("batchNo");
                            yield wrap(altered);
                        }
                        yield wrap(packs);
                    }
                    default -> throw new AssertionError(method);
                };
            }
            public JsonNode authorizedCall(String m,ObjectNode b,String o,String t) { throw new AssertionError("supplier write "+m); }
        };
        Clock clock=Clock.fixed(Instant.parse("2025-01-02T00:00:00Z"),ZoneOffset.UTC);
        var feed=new JackyunShipmentFeed(db,transport,PairedSourcesTest::witness,(tenant,staff)->tenant==1 && staff==9,clock);
        result("positive two parcel proof via staff refresh", feed.refreshStaff(1,9,"456").packages().size()==2);
        calls.clear();
        String originalTime="2025-01-01 08:00:00.000";
        String firstAttempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        identity(db,"TRADE-ONLY",originalTime);
        result("coherent trade ID only edit refuses staff+member cache and refresh",
            refused(()->feed.cachedMember(1,2,"456")) && refused(()->feed.staffTracking(1,9,"T1")) &&
            refused(()->feed.staffTrace(1,9,"LOT1",null,10)) && refused(()->feed.refreshStaff(1,9,"456")) && calls.isEmpty());
        identity(db,"TRADE","2025-01-01 08:00:00.001");
        result("one millisecond coherent time only edit refuses same proof",
            refused(()->feed.cachedMember(1,2,"456")) && refused(()->feed.cachedStaff(1,9,"456")) &&
            refused(()->feed.refreshMember(1,2,"456")) && calls.isEmpty());
        identity(db,"TRADE",originalTime);
        var later=new JackyunShipmentFeed(db,transport,PairedSourcesTest::witness,(tenant,staff)->tenant==1 && staff==9,
            Clock.offset(clock,Duration.ofHours(1)));
        result("restoring same identity restores cache and later dynamic window can refresh",
            later.cachedMember(1,2,"456").packages().size()==2 && calls.isEmpty() &&
            later.refreshMember(1,2,"456").packages().size()==2 && calls.size()==3 &&
            firstAttempt.equals(query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'")));
        String[] modes={"clean","reversed","invalid-envelope","throws","malformed"};
        String[] wmsModes={"exact","foreign","wrong-job","job-fails","packlist-fails","malformed"};
        for(String first:modes) for(String second:wmsModes) {
            omsMode[0]=first; wmsMode[0]=second; calls.clear();
            var view=feed.refreshMember(1,2,"456");
            String attempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
            var evidence=J.readTree(attempt);
            var reason=evidence.path("reasons").toString();
            boolean omc=reason.contains("OMS_CHRONOLOGY_INVALID");
            boolean wmc=reason.contains("WMS_JOB_SCOPE_INVALID");
            boolean readGap=reason.contains("READ_READ_INCOMPLETE");
            boolean outcome=("foreign".equals(second) || "wrong-job".equals(second) || "reversed".equals(first)) ? "CONTRADICTION".equals(evidence.path("outcome").asText()) : true;
            boolean complete=first.equals("clean") && second.equals("exact");
            String sources=evidence.path("sources").toString();
            boolean visible=complete || (view.incompleteReason()!=null && !view.incompleteReason().contains("READ_INCOMPLETE") && !view.incompleteReason().contains("CONTRADICTION"));
            System.out.println("Attempt "+first+"+"+second+" "+calls+" "+attempt);
            result("independent reasons retained "+first+"+"+second,
                view.packages().size()==2 && (view.incompleteReason()==null)==complete && visible && sources.contains("OMS") && sources.contains("WMS") &&
                omc==first.equals("reversed") && wmc==(second.equals("foreign") || second.equals("wrong-job")) && outcome &&
                (!complete && (!second.equals("exact") || first.equals("invalid-envelope") || first.equals("throws") || first.equals("malformed")) ? readGap : true) && (!(second.equals("foreign") || second.equals("wrong-job")) || !calls.contains("wms.order.packlist")) && (!second.equals("exact") || !first.equals("throws") || calls.contains("wms.order.packlist")));
        }
        omsMode[0]="invalid-envelope";
        for(String mode:java.util.List.of("job-time","job-quantity","pack-excess","pack-foreign")) {
            wmsMode[0]=mode; calls.clear(); var retained=feed.refreshMember(1,2,"456");
            String attempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
            String expected=switch(mode) { case "job-time" -> "WMS_CHRONOLOGY_INVALID"; case "job-quantity" -> "WMS_JOB_LINE_INVALID"; case "pack-excess" -> "WMS_SKU_OVERCOUNT"; default -> "WMS_PACKAGE_LINE_IDENTITY"; };
            result("independent WMS "+mode+" survives missing OMS",retained.packages().size()==2 && attempt.contains("OMS_INVALID_RESPONSE") && attempt.contains(expected) && attempt.contains("CONTRADICTION") && (!mode.equals("job-time") || attempt.contains("WMS_PACK_UNAVAILABLE")));
        }
        omsMode[0]="invalid-envelope"; wmsMode[0]="lot-missing";
        var lotView=feed.refreshMember(1,2,"456");
        String lotAttempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        result("WMS package observation and missing lot survive unavailable OMS",lotView.packages().size()==2 && lotView.incompleteReason().contains("批号") && lotAttempt.contains("PACKAGE_OBSERVED") && lotAttempt.contains("LOT_UNAVAILABLE"));
        omsMode[0]="foreign-trade"; wmsMode[0]="job-fails"; calls.clear();
        var foreignView=feed.refreshMember(1,2,"456");
        String foreignAttempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        result("foreign OMS trade and missing WMS are both retained",foreignView.packages().size()==2 && foreignAttempt.contains("OMS_SCOPE_INVALID") && foreignAttempt.contains("WMS_UNAVAILABLE") && foreignAttempt.contains("CONTRADICTION"));
        omsMode[0]="quantity-excess"; wmsMode[0]="job-fails";
        var quantityView=feed.refreshMember(1,2,"456");
        String quantityAttempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        result("OMS quantity exceeds original while WMS unavailable",quantityView.packages().size()==2 && quantityAttempt.contains("OMS_QUANTITY_OVERCOUNT") && quantityAttempt.contains("WMS_UNAVAILABLE") && quantityAttempt.contains("CONTRADICTION"));
        omsMode[0]="duplicate-pack"; wmsMode[0]="job-fails";
        var duplicateView=feed.refreshMember(1,2,"456");
        String duplicateAttempt=query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        result("duplicate OMS row does not invent an overcount",duplicateView.packages().size()==2 && duplicateAttempt.contains("OMS_PACKAGE_DUPLICATE") && !duplicateAttempt.contains("OMS_QUANTITY_OVERCOUNT"));
        System.out.println("passed="+passed+"/"+total); if(passed!=total) throw new AssertionError("paired source controls failed");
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
