import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.mysql.cj.jdbc.MysqlDataSource;
import java.sql.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;

public class SourceLocalTest {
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


        System.out.println("Question: do fresh one-sided reads remain unconfirmed, and does a malformed OMS response mask known WMS package conflicts?");
        System.out.println("Falsifiers: any new customer or tracking evidence from one side, lost independent identities or conflicts, or invented shipment details.");
        System.out.println("Raw package: "+packs.get(0).path("packNo")+"/"+packs.get(0).path("logisticNo")+" job="+packs.get(0).path("orderNo")+" sale="+packs.get(0).path("relNo"));
        String[] salesMode={"malformed"}, packMode={"clean"};
        var operations=new java.util.ArrayList<String>();
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public JsonNode call(String name,ObjectNode body) throws java.io.IOException {
                operations.add(name);
                return switch(name) {
                    case "oms.trade.package.querylist" -> {
                        var reply=oms.deepCopy(); var first=(ObjectNode)reply.get(0);
                        switch(salesMode[0]) {
                            case "malformed" -> { yield J.createObjectNode().put("code",500); }
                            case "wrong-sale" -> first.put("tradeNo","FOREIGN");
                            case "duplicate" -> reply.add(first.deepCopy());
                            case "reversed" -> first.put("sendTime","1735686000000");
                            case "count" -> first.putArray("packageDetailList").addObject().put("specId",sku).put("unit","盒").put("sellCount",2);
                            case "line" -> first.putArray("packageDetailList").addObject().put("specId","FOREIGN").put("unit","盒").put("sellCount",1);
                            case "tracking" -> ((ObjectNode)reply.get(1)).put("mainPostid","T1");
                            case "missing" -> first.remove("sellCount");
                            case "negative" -> first.put("sellCount",-1);
                            default -> { }
                        }
                        yield wrap(reply);
                    }
                    case "wms.order.query-info" -> {
                        if(packMode[0].equals("unavailable"))throw new java.io.IOException("fixture job unavailable");
                        if(packMode[0].equals("missing-job-details")) { var incomplete=job.deepCopy(); ((ObjectNode)incomplete.path("goodsDetail").get(0)).remove("goodsNo"); yield wrap(J.createArrayNode().add(incomplete)); }
                        yield wrap(J.createArrayNode().add(job));
                    }
                    case "wms.order.packlist" -> {
                        var reply=packs.deepCopy();
                        var first=(ObjectNode)reply.get(0);
                        switch(packMode[0]) {
                            case "wrong-sale" -> first.put("relNo","FOREIGN-SALE");
                            case "wrong-job" -> first.put("orderNo","FOREIGN-JOB");
                            case "duplicate" -> reply.add(first.deepCopy());
                            case "reversed-time" -> first.put("sendTime","2025-01-01 07:30:00");
                            case "missing-fields" -> { first.remove("orderNo"); first.remove("relNo"); }
                            case "tracking" -> ((ObjectNode)reply.get(1)).put("logisticNo","T1");
                            case "line-scope" -> ((ObjectNode)first.path("packDetailList").get(0)).put("packNo","OTHER");
                            case "negative" -> ((ObjectNode)first.path("packDetailList").get(0)).put("packCount",-1);
                            case "truncated" -> {
                                var result=wrap(reply);
                                ((ObjectNode)result.path("result")).putObject("pageInfo").put("total",3).put("hasMore",true);
                                yield result;
                            }
                            default -> {}
                        }
                        yield wrap(reply);
                    }
                    default -> throw new AssertionError(name);
                };
            }
            public JsonNode authorizedCall(String m,ObjectNode b,String o,String t) {throw new AssertionError("unexpected authorized supplier command "+m);}
        };
        var clock=Clock.fixed(Instant.parse("2025-01-02T00:00:00Z"),ZoneOffset.UTC);
        var feed=new JackyunShipmentFeed(db,transport,SourceLocalTest::witness,(tenant,staff)->tenant==1 && staff==9,clock);
        var fresh=feed.refreshMember(1,2,"456");
        String wmsOnly=attempt(db);
        result("fresh scoped WMS-only rows persist both IDs, without approved parcels or tracking",
            fresh.packages().isEmpty() && fresh.shippedBoxes()==null && !feed.staffTracking(1,9,"T1").isPresent() &&
            feed.staffTrace(1,9,"LOT1",null,10).orders().isEmpty() && wmsOnly.contains("OMS_INVALID_RESPONSE") &&
            wmsOnly.contains("PACKAGE_OBSERVED") && wmsOnly.contains("P1") && wmsOnly.contains("P2"));
        salesMode[0]="clean";packMode[0]="unavailable";
        fresh=feed.refreshMember(1,2,"456");
        result("fresh OMS-only rows preserve IDs, without approved parcels or tracking",
            fresh.packages().isEmpty() && fresh.shippedBoxes()==null && !feed.staffTracking(1,9,"T1").isPresent() &&
            attempt(db).contains("WMS_UNAVAILABLE") && attempt(db).contains("PACKAGE_OBSERVED"));
        packMode[0]="clean";
        result("paired positive publishes and indexes both scoped parcels", feed.refreshStaff(1,9,"456").packages().size()==2 &&
            feed.staffTracking(1,9,"T1").isPresent() && feed.staffTracking(1,9,"T2").isPresent());
        String baseline=query(db,"SELECT evidence_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
        for(String mode:java.util.List.of("wrong-sale","wrong-job","duplicate","reversed-time","truncated")) {
            packMode[0]=mode;
            for(String sales:java.util.List.of("clean","malformed")) {
                salesMode[0]=sales;
                var view=feed.refreshMember(1,2,"456");
                String observation=attempt(db);
                boolean retainedSame=baseline.equals(query(db,"SELECT evidence_json FROM cocoflash_jky_shipment_book WHERE order_no='456'"));
                System.out.println(sales+" + "+mode+" => retained="+retainedSame+", visible="+view.packages().size()+" "+observation);
                boolean contradiction=!mode.equals("truncated");
                result(sales+" plus "+mode+" retains trusted facts and diagnoses only what is known",
                    view.packages().size()==2 && retainedSame &&
                    contradiction==observation.contains("\"outcome\": \"CONTRADICTION\"") &&
                    (!sales.equals("malformed") || observation.contains("OMS_INVALID_RESPONSE")));
            }
        }
        var nativeScope=new JackyunParcelReader.Scope("456","SALE","2625123451488633856","CF0002W261201","2625123664451371264","2024-12-31 00:00:00","2025-01-02 08:01:00",java.util.Set.of("JOB"),java.util.Map.of(sku,new JackyunParcelReader.Original(2,"盒","CFH5G261127AE47","CFH5B261127AE47SKU","接口测试规格")));
        var wrongPack=packs.deepCopy(); ((ObjectNode)wrongPack.get(0)).put("relNo","OTHER");
        var rawWms=JackyunParcelNormalizer.normalize(nativeScope,wrap(J.createArrayNode()),wrap(J.createArrayNode().add(job)),java.util.Map.of("JOB",wrap(wrongPack)));
        result("normalizer exposes WMS scope conflict without OMS",rawWms.sourceFindings().stream().anyMatch(x->x.source()==JackyunParcelNormalizer.Source.WMS && x.code()==JackyunParcelNormalizer.FindingCode.PACKAGE_SCOPE_INVALID));
        var wrongOms=oms.deepCopy(); ((ObjectNode)wrongOms.get(0)).put("tradeNo","OTHER");
        var rawOms=JackyunParcelNormalizer.normalize(nativeScope,wrap(wrongOms),wrap(J.createArrayNode()),java.util.Map.of());
        result("normalizer exposes OMS scope conflict without WMS",rawOms.sourceFindings().stream().anyMatch(x->x.source()==JackyunParcelNormalizer.Source.OMS && x.code()==JackyunParcelNormalizer.FindingCode.SCOPE_INVALID));
        packMode[0]="unavailable";
        for(String mode:java.util.List.of("wrong-sale","duplicate","reversed","count","line","tracking","missing","negative")) {
            salesMode[0]=mode; var v=feed.refreshMember(1,2,"456"); String a=attempt(db);
            String expected=switch(mode) { case "wrong-sale" -> "OMS_SCOPE_INVALID"; case "duplicate" -> "OMS_PACKAGE_DUPLICATE"; case "reversed" -> "OMS_CHRONOLOGY_INVALID"; case "count" -> "OMS_QUANTITY_MISMATCH"; case "line" -> "OMS_PACKAGE_LINE_IDENTITY"; case "tracking" -> "OMS_TRACKING_DUPLICATE"; case "negative" -> "OMS_QUANTITY_MISMATCH"; default -> ""; };
            result("OMS-only "+mode+" records only supported conflict",v.packages().size()==2 && a.contains("WMS_UNAVAILABLE") && (mode.equals("missing")?!a.contains("CONTRADICTION"):a.contains(expected) && a.contains("CONTRADICTION")));
        }
        salesMode[0]="malformed";
        for(String mode:java.util.List.of("missing-fields","missing-job-details","tracking","line-scope","negative")) {
            packMode[0]=mode; var v=feed.refreshMember(1,2,"456"); String a=attempt(db);
            String expected=mode.equals("tracking")?"WMS_TRACKING_DUPLICATE":mode.equals("negative")?"WMS_QUANTITY_MISMATCH":"WMS_PACKAGE_SCOPE_INVALID";
            result("WMS-only "+mode+" records only supported conflict",v.packages().size()==2 && a.contains("OMS_INVALID_RESPONSE") && ((mode.equals("missing-fields") || mode.equals("missing-job-details"))?!a.contains("CONTRADICTION"):a.contains(expected) && a.contains("CONTRADICTION")));
        }
        System.out.println("passed="+passed+"/"+total); if(passed!=total) throw new AssertionError("source local controls failed");
    }
    static String attempt(MysqlDataSource db) throws SQLException {
        return query(db,"SELECT attempt_json FROM cocoflash_jky_shipment_book WHERE order_no='456'");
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
