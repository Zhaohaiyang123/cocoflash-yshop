import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.mysql.cj.jdbc.MysqlDataSource;
import java.sql.*;
import java.nio.file.*;
import java.math.BigDecimal;
import java.util.*;

public class ShipmentBookTest {
    static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        MysqlDataSource ds=new MysqlDataSource(); ds.setURL(System.getenv("JKY_TEST_URL")); ds.setUser(System.getenv("JKY_TEST_USER")); ds.setPassword(System.getenv("JKY_TEST_PASSWORD"));
        String sql=Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/023_jackyun_shipment_book.sql"));
        try(Connection c=ds.getConnection(); Statement s=c.createStatement()) { for(int pass=0;pass<2;pass++) for(String q:sql.split(";")) if(!q.isBlank()) s.execute(q); }
        var scope=new JackyunParcelReader.Scope("123","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),Map.of("SKU",new JackyunParcelReader.Original(2,"box","G","B","N")));
        var book=new JackyunShipmentBook(ds,(c,t,m,o)->scope);
        var line=new JackyunParcelNormalizer.Line("SKU","box",BigDecimal.ONE,null);
        var parcel=new JackyunParcelNormalizer.Parcel("P1","carrier","TRACK1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TRACK1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        var partial=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.CONFLICT,JackyunParcelNormalizer.Shipment.UNKNOWN,List.of("other parcel invalid"),List.of(parcel),Set.of("P1"));
        var first=book.begin(1,2,"123"); var newer=book.begin(1,2,"123");
        check(!book.finish(first,partial),"stale run"); check(book.finish(newer,partial),"partial saved");
        check(book.find(1,2,"123").orElseThrow().evidence().parcels().size()==1,"partial reloaded");
        check(book.find(1,3,"123").isEmpty() && book.find(2,2,"123").isEmpty(),"owner scoped");
        check(book.findByTracking(1,2,"TRACK1").isPresent() && book.findByTracking(1,2,"TRACK").isEmpty() && book.findByTracking(1,2,"TRACK1 ").isEmpty() && book.findByTracking(1,3,"TRACK1").isEmpty(),"tracking exact and scoped");
        var parcel2=new JackyunParcelNormalizer.Parcel("P2","carrier","TRACK2",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TRACK2"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        var complete=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(parcel,parcel2),Set.of("P1","P2"));
        check(book.finish(book.begin(1,2,"123"),complete),"successful retry");
        check(book.findByTracking(1,2,"TRACK2").orElseThrow().evidence().shipment()==JackyunParcelNormalizer.Shipment.SHIPPED,"second tracking and full status");
        try(Connection c=ds.getConnection(); Statement st=c.createStatement()) { st.execute("UPDATE cocoflash_jky_shipment_book SET evidence_json=JSON_REMOVE(evidence_json,'$.kind') WHERE order_no='123'"); }
        check(book.find(1,2,"123").orElseThrow().evidence().parcels().size()==2,"previous projection JSON remains readable");
        var knownLine=new JackyunParcelNormalizer.Line("SKU","box",BigDecimal.ONE,"LOT1");
        var knownParcel=new JackyunParcelNormalizer.Parcel("P1","carrier","TRACK1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TRACK1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(knownLine));
        var enriched=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(knownParcel,parcel2),Set.of("P1","P2"));
        check(book.finish(book.begin(1,2,"123"),enriched),"known lot update");
        check("LOT1".equals(book.find(1,2,"123").orElseThrow().evidence().parcels().get(0).lines().get(0).lot()),"known lot retained");
        check(book.finish(book.begin(1,2,"123"),complete),"missing lot attempt");
        check("LOT1".equals(book.find(1,2,"123").orElseThrow().evidence().parcels().get(0).lines().get(0).lot()),"missing lot cannot erase evidence");
        check(book.find(1,2,"123").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.PARTIAL,"missing lot is partial, not contradiction");
        var otherLine=new JackyunParcelNormalizer.Line("SKU","box",BigDecimal.ONE,"OTHER");
        var otherParcel=new JackyunParcelNormalizer.Parcel("P1","carrier","TRACK1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TRACK1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(otherLine));
        var conflictLot=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(otherParcel,parcel2),Set.of("P1","P2"));
        check(book.finish(book.begin(1,2,"123"),conflictLot),"conflicting lot attempt");
        check("LOT1".equals(book.find(1,2,"123").orElseThrow().evidence().parcels().get(0).lines().get(0).lot()),"conflicting lot cannot erase evidence");
        check(book.find(1,2,"123").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION,"conflicting lot classified");
        var wider=new JackyunParcelReader.Scope("123","SALE","0002","CF0002W261201","0001","2024-01-01 00:00:00","2026-02-01 00:00:00",Set.of("JOB"),scope.boxesBySku());
        var widerBook=new JackyunShipmentBook(ds,(c,t,m,o)->wider);
        check(widerBook.finish(widerBook.begin(1,2,"123"),enriched),"expanded exact-original window");
        check(widerBook.find(1,2,"123").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.RECONCILED,"successful retry clears conflict");
        var wrongJob=new JackyunParcelReader.Scope("123","SALE","0002","CF0002W261201","0001","2024-01-01 00:00:00","2026-02-01 00:00:00",Set.of("OTHER"),scope.boxesBySku());
        try { new JackyunShipmentBook(ds,(c,t,m,o)->wrongJob).begin(1,2,"123"); throw new AssertionError("changed job accepted"); } catch(java.io.IOException expected) { }
        var conflicting=book.begin(1,2,"124");
        try { book.finish(conflicting,partial); throw new AssertionError("tracking conflict accepted"); } catch(java.io.IOException expected) { }
        check(book.find(1,2,"124").orElseThrow().evidence()==null,"tracking conflict transaction rolled back");
        check(book.find(1,2,"124").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION,"tracking conflict classified");
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->book.begin(1,2,"123")); var b=pool.submit(()->book.begin(1,2,"123"));
            var x=a.get(); var y=b.get(); var later=x.run()>y.run()?x:y; var earlier=x.run()>y.run()?y:x;
            check(book.finish(later,complete),"newer concurrent read applied");
            var latest=book.find(1,2,"123").orElseThrow().lastAttempt();
            check(!book.finish(earlier,conflictLot) && book.find(1,2,"123").orElseThrow().lastAttempt().equals(latest),"stale attempt cannot overwrite classification");
        } finally { pool.shutdownNow(); }
        var failed=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.UNKNOWN,List.of("offline"),List.of());
        check(book.finish(book.begin(1,2,"123"),failed),"failed attempt saved");
        var reloaded=new JackyunShipmentBook(ds,(c,t,m,o)->scope).find(1,2,"123").orElseThrow();
        check(reloaded.evidence().parcels().size()==2 && reloaded.lastAttempt().status()==JackyunParcelNormalizer.Status.PARTIAL,"failed read retains evidence after restart");
        var exact=ParcelFixtureTest.scope();
        var observedBook=new JackyunShipmentBook(ds,(c,t,m,o)->exact);
        var oms=ParcelFixtureTest.response(ParcelFixtureTest.J.createArrayNode().add(ParcelFixtureTest.oms("P1","T1")).add(ParcelFixtureTest.oms("P2","T2")));
        var jobs=ParcelFixtureTest.response(ParcelFixtureTest.J.createArrayNode().add(ParcelFixtureTest.job()));
        var packs=ParcelFixtureTest.response(ParcelFixtureTest.J.createArrayNode().add(ParcelFixtureTest.wms("P1","T1",1)).add(ParcelFixtureTest.wms("P2","T2",2)));
        var goodRead=ParcelFixtureTest.read(oms,jobs,packs);
        check(observedBook.finish(observedBook.begin(1,2,"125"),goodRead),"reader complete persisted");
        check(observedBook.find(1,2,"125").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.RECONCILED,"complete classified");
        var truncated=packs.deepCopy(); ((com.fasterxml.jackson.databind.node.ObjectNode)truncated.path("result")).putObject("pageInfo").put("total",3).put("hasMore",true);
        var torn=ParcelFixtureTest.read(oms,jobs,truncated);
        check(observedBook.finish(observedBook.begin(1,2,"125"),torn),"torn read persisted");
        check(observedBook.find(1,2,"125").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.READ_INCOMPLETE && observedBook.find(1,2,"125").orElseThrow().evidence().parcels().size()==2,"torn page classified and prior retained");
        var offline=new JackyunParcelReader((method,body)->{throw new java.io.IOException("offline");}).read(exact);
        check(observedBook.finish(observedBook.begin(1,2,"125"),offline) && observedBook.find(1,2,"125").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.READ_INCOMPLETE,"transport failure classified");
        var invalid=packs.deepCopy(); ((com.fasterxml.jackson.databind.node.ObjectNode)invalid.at("/result/data/0")).put("finishTime","2025-02-30 08:00:00");
        var contradiction=ParcelFixtureTest.read(oms,jobs,invalid);
        check(observedBook.finish(observedBook.begin(1,2,"125"),contradiction) && observedBook.find(1,2,"125").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION,"contradictory date classified");
        check(observedBook.finish(observedBook.begin(1,2,"125"),goodRead) && observedBook.find(1,2,"125").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.RECONCILED,"recovery replaces latest outcome");
        var unknown=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.UNKNOWN,List.of(),List.of());
        check(observedBook.finish(observedBook.begin(1,2,"125"),unknown) && observedBook.find(1,2,"125").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.UNKNOWN,"unknown classified");
        try(Connection c=ds.getConnection(); Statement st=c.createStatement()) {
            st.execute("CREATE TABLE cocoflash_purchase_order(order_no CHAR(32) PRIMARY KEY,tenant_id BIGINT,member_id BIGINT,snapshot_json JSON)");
            st.execute("CREATE TABLE cocoflash_purchase_order_line(line_id CHAR(32) PRIMARY KEY,order_no CHAR(32),sku_id BIGINT,line_json JSON)");
            st.execute("CREATE TABLE cocoflash_jky_sale(source_no VARCHAR(19) PRIMARY KEY,order_json JSON,trade_no VARCHAR(96),wms_job_no VARCHAR(96),phase VARCHAR(32),trade_id VARCHAR(96),wms_observed_at DATETIME(3))");
            st.execute("INSERT INTO cocoflash_purchase_order VALUES('456',1,2,'{\"goodsFen\":20,\"freightFen\":0,\"totalFen\":20,\"boxes\":2,\"lines\":[{\"skuId\":42,\"erpInstance\":\"jackyun-test-company-0002\",\"erpSkuId\":\"2622093239546479489\",\"boxes\":2,\"unitFen\":10,\"lineFen\":20}]}')");
            String lineId="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
            String orderJson="{\"source\":\"456\",\"shopId\":\"2625123664451371264\",\"shopName\":\"可可闪电0002流程联调\",\"warehouseId\":\"2625123451488633856\",\"lines\":[{\"sourceLine\":\""+lineId+"\",\"skuId\":\"2622093239546479489\",\"goodsId\":\"2622093239546479488\",\"goodsNo\":\"CFH5G261127AE47\",\"barcode\":\"CFH5B261127AE47SKU\",\"specName\":\"接口测试规格\",\"unit\":\"盒\",\"quantity\":2,\"unitFen\":10}]}";
            try(PreparedStatement p=c.prepareStatement("INSERT INTO cocoflash_jky_sale VALUES('456',?,'SALE','JOB','WAREHOUSE_CONFIRMED','TRADEID','2025-01-01 00:00:00')")) { p.setString(1,orderJson); p.executeUpdate(); }
            try(PreparedStatement p=c.prepareStatement("INSERT INTO cocoflash_purchase_order_line VALUES(?,'456',42,?)")) { p.setString(1,lineId); p.setString(2,"{\"skuId\":42,\"erpInstance\":\"jackyun-test-company-0002\",\"erpSkuId\":\"2622093239546479489\",\"boxes\":2,\"unitFen\":10,\"lineFen\":20}"); p.executeUpdate(); }
            var nativeScope=new JackyunShipmentLedgerScope("2025-01-01 00:00:00","2025-02-01 00:00:00",(cx,source,trade,tradeId,job,observed)->source.equals("456") && trade.equals("SALE") && tradeId.equals("TRADEID") && job.equals("JOB") && observed.equals(Timestamp.valueOf("2025-01-01 00:00:00")));
            check(nativeScope.resolve(c,1,2,"456").jobNos().equals(Set.of("JOB")),"ledger job");
            st.execute("UPDATE cocoflash_jky_sale SET wms_observed_at=NULL");
            try { nativeScope.resolve(c,1,2,"456"); throw new AssertionError("missing WMS time accepted"); } catch(java.io.IOException expected) { check(expected.getMessage().equals("LEDGER_WMS_WITNESS_MISSING"),"missing witness diagnostic"); }
            st.execute("UPDATE cocoflash_jky_sale SET wms_observed_at='2025-01-01 00:00:00'");
            st.execute("UPDATE cocoflash_purchase_order SET snapshot_json=JSON_SET(snapshot_json,'$.totalFen',21)");
            try { nativeScope.resolve(c,1,2,"456"); throw new AssertionError("changed amount accepted"); } catch(java.io.IOException expected) { check(expected.getMessage().equals("LEDGER_AMOUNT_MISMATCH"),"amount diagnostic"); }
            st.execute("UPDATE cocoflash_purchase_order SET snapshot_json=JSON_SET(snapshot_json,'$.totalFen',20)");
            try { nativeScope.resolve(c,1,3,"456"); throw new AssertionError("wrong member"); } catch(java.io.IOException expected) { }
            st.execute("UPDATE cocoflash_purchase_order_line SET sku_id=43");
            try { nativeScope.resolve(c,1,2,"456"); throw new AssertionError("typed SKU mismatch"); } catch(java.io.IOException expected) { }
            st.execute("UPDATE cocoflash_purchase_order_line SET sku_id=42,line_json=JSON_REMOVE(line_json,'$.skuId')");
            try { nativeScope.resolve(c,1,2,"456"); throw new AssertionError("missing typed SKU"); } catch(java.io.IOException expected) { }
            st.execute("UPDATE cocoflash_purchase_order_line SET line_json=JSON_SET(line_json,'$.skuId',42,'$.boxes',3)");
            try { nativeScope.resolve(c,1,2,"456"); throw new AssertionError("line mismatch"); } catch(java.io.IOException expected) { }
        }
        var tripleScope=new JackyunParcelReader.Scope("777","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),Map.of("SKU",new JackyunParcelReader.Original(3,"box","G","B","N")));
        var tripleBook=new JackyunShipmentBook(ds,(c,t,m,o)->tripleScope);
        var a1=new JackyunParcelNormalizer.Parcel("A","carrier","TA",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TA"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(knownLine));
        var b1=new JackyunParcelNormalizer.Parcel("B","carrier","TB",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TB"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(knownLine));
        var c1=new JackyunParcelNormalizer.Parcel("C","carrier","TC",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TC"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(knownLine));
        var aMissing=new JackyunParcelNormalizer.Parcel("A","carrier","TA",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TA"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        var bChanged=new JackyunParcelNormalizer.Parcel("B","carrier","TB",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TB"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(otherLine));
        var original=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(a1,b1,c1),Set.of("A","B","C"));
        tripleBook.finish(tripleBook.begin(1,2,"777"),original);
        List<List<JackyunParcelNormalizer.Parcel>> permutations=List.of(List.of(aMissing,bChanged,c1),List.of(aMissing,c1,bChanged),List.of(bChanged,aMissing,c1),List.of(bChanged,c1,aMissing),List.of(c1,aMissing,bChanged),List.of(c1,bChanged,aMissing));
        List<JackyunShipmentBook.Reason> expectedReasons=null;
        for(var order:permutations) {
            tripleBook.finish(tripleBook.begin(1,2,"777"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),order,Set.of("A","B","C")));
            var view=tripleBook.find(1,2,"777").orElseThrow();
            check(view.lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION,"mixed reasons worst severity");
            check(view.lastAttempt().reasons().contains(new JackyunShipmentBook.Reason("LOT_MISSING","A")) && view.lastAttempt().reasons().contains(new JackyunShipmentBook.Reason("PARCEL_CONTRADICTION","B")),"mixed reasons complete");
            if(expectedReasons==null) expectedReasons=view.lastAttempt().reasons(); else check(expectedReasons.equals(view.lastAttempt().reasons()),"permutation stable");
            check(view.evidence().parcels().equals(original.parcels()),"prior lots retained");
        }
        tripleBook.finish(tripleBook.begin(1,2,"777"),original);
        check(tripleBook.find(1,2,"777").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.RECONCILED,"mixed recovery");
        var collisionScope=new JackyunParcelReader.Scope("888","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),scope.boxesBySku());
        var collisionBook=new JackyunShipmentBook(ds,(c,t,m,o)->collisionScope);
        var goodOther=new JackyunParcelNormalizer.Parcel("NEW","carrier","NEWTRACK",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("NEWTRACK"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        try { collisionBook.finish(collisionBook.begin(1,2,"888"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(parcel,goodOther),Set.of("P1","NEW"))); throw new AssertionError("collision accepted"); } catch(java.io.IOException expected) { }
        var collisionView=collisionBook.find(1,2,"888").orElseThrow();
        check(collisionView.lastAttempt().reasons().contains(new JackyunShipmentBook.Reason("TRACKING_COLLISION","P1")),"collision reason identifies parcel");
        check(collisionView.evidence()==null && collisionBook.findByTracking(1,2,"NEWTRACK").isEmpty(),"cross-order collision quarantines attempted group");
        var mixedScope=new JackyunParcelReader.Scope("999","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),scope.boxesBySku());
        var mixedBook=new JackyunShipmentBook(ds,(c,t,m,o)->mixedScope);
        var lot2=new JackyunParcelNormalizer.Line("SKU","box",BigDecimal.ONE,"LOT2");
        var mixedOld=new JackyunParcelNormalizer.Parcel("M","carrier","TM",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TM"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(knownLine,lot2));
        var mixedNew=new JackyunParcelNormalizer.Parcel("M","carrier","TM",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TM"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line,otherLine));
        mixedBook.finish(mixedBook.begin(1,2,"999"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(mixedOld),Set.of("M")));
        mixedBook.finish(mixedBook.begin(1,2,"999"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(mixedNew),Set.of("M")));
        check(mixedBook.find(1,2,"999").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION,"mixed missing and replacement within parcel contradicts");
        check(mixedBook.find(1,2,"999").orElseThrow().lastAttempt().reasons().containsAll(List.of(new JackyunShipmentBook.Reason("LOT_MISSING","M"),new JackyunShipmentBook.Reason("PARCEL_CONTRADICTION","M"))),"mixed parcel reports both reasons");
        check(mixedBook.find(1,2,"999").orElseThrow().evidence().parcels().equals(List.of(mixedOld)),"mixed parcel prior retained");
        var recoveryScope=new JackyunParcelReader.Scope("1000","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),scope.boxesBySku());
        var recoveryBook=new JackyunShipmentBook(ds,(c,t,m,o)->recoveryScope);
        var recoveryParcel=new JackyunParcelNormalizer.Parcel("P1","carrier","REC1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("REC1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        var recoveryParcel2=new JackyunParcelNormalizer.Parcel("P2","carrier","REC2",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("REC2"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        var recoveryKnown=new JackyunParcelNormalizer.Parcel("P1","carrier","REC1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("REC1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(knownLine));
        var missingLots=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.SHIPPED,List.of("lot unavailable"),List.of(recoveryParcel,recoveryParcel2),Set.of("P1","P2"));
        recoveryBook.finish(recoveryBook.begin(1,2,"1000"),missingLots);
        check(recoveryBook.find(1,2,"1000").orElseThrow().evidence().status()==JackyunParcelNormalizer.Status.PARTIAL,"missing lots retain partial status");
        var parcel2Known=new JackyunParcelNormalizer.Parcel("P2","carrier","REC2",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("REC2"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(knownLine));
        recoveryBook.finish(recoveryBook.begin(1,2,"1000"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(recoveryKnown,parcel2Known),Set.of("P1","P2")));
        var recovered=recoveryBook.find(1,2,"1000").orElseThrow();
        check(recovered.evidence().status()==JackyunParcelNormalizer.Status.COMPLETE && recovered.lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.RECONCILED && recovered.lastAttempt().reasons().isEmpty(),"known lots restore complete evidence");
        var subsetScope=new JackyunParcelReader.Scope("1001","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),scope.boxesBySku());
        var subsetBook=new JackyunShipmentBook(ds,(c,t,m,o)->subsetScope);
        var subset=new JackyunParcelNormalizer.Parcel("SUB","carrier","SUBTRACK",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("SUBTRACK"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        subsetBook.finish(subsetBook.begin(1,2,"1001"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(subset),Set.of("SUB")));
        check(subsetBook.find(1,2,"1001").orElseThrow().evidence().shipment()==JackyunParcelNormalizer.Shipment.PARTIAL && subsetBook.find(1,2,"1001").orElseThrow().lastAttempt().reasons().contains(new JackyunShipmentBook.Reason("ORIGINAL_BOXES_UNACCOUNTED",null)),"trusted subset cannot prove full shipment");
        var missingFirst=packs.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)missingFirst.at("/result/data/0/packDetailList/0")).putNull("batchNo");
        ((com.fasterxml.jackson.databind.node.ObjectNode)missingFirst.at("/result/data/1/packDetailList/0")).putNull("batchNo");
        var firstMissingBook=new JackyunShipmentBook(ds,(c,t,m,o)->exact);
        var missingResult=ParcelFixtureTest.read(oms,jobs,missingFirst);
        firstMissingBook.finish(firstMissingBook.begin(2,2,"2000"),missingResult);
        var missingReasons=firstMissingBook.find(2,2,"2000").orElseThrow().lastAttempt().reasons();
        check(missingReasons.containsAll(List.of(new JackyunShipmentBook.Reason("LOT_MISSING","P1"),new JackyunShipmentBook.Reason("LOT_MISSING","P2"))),"first missing lot reason per parcel");
        var duplicateOms=oms.deepCopy(); var duplicatePacks=packs.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicateOms.at("/result/data/0")).put("mainPostid","DUPNEW");
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicateOms.at("/result/data/1")).put("mainPostid","DUPNEW");
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicatePacks.at("/result/data/0")).put("logisticNo","DUPNEW");
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicatePacks.at("/result/data/1")).put("logisticNo","DUPNEW");
        observedBook.finish(observedBook.begin(1,2,"125"),ParcelFixtureTest.read(duplicateOms,jobs,duplicatePacks));
        var duplicateReasons=observedBook.find(1,2,"125").orElseThrow().lastAttempt().reasons();
        check(duplicateReasons.containsAll(List.of(new JackyunShipmentBook.Reason("TRACKING_DUPLICATE","P1"),new JackyunShipmentBook.Reason("TRACKING_DUPLICATE","P2"))) && duplicateReasons.stream().noneMatch(x->x.code().equals("PARCEL_MISSING")),"duplicate reports both present refs");
        var duplicateRead=ParcelFixtureTest.read(duplicateOms,jobs,duplicatePacks);
        var duplicateIncomplete=new JackyunParcelNormalizer.Result(duplicateRead.status(),duplicateRead.shipment(),duplicateRead.diagnostics(),duplicateRead.parcels(),duplicateRead.trustedPacks(),JackyunParcelNormalizer.EvidenceKind.READ_INCOMPLETE,duplicateRead.ownershipPacks());
        observedBook.finish(observedBook.begin(1,2,"125"),duplicateIncomplete);
        check(observedBook.find(1,2,"125").orElseThrow().lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION,"independent duplicate outranks incomplete source");
        var jobConflict=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.CONFLICT,JackyunParcelNormalizer.Shipment.UNKNOWN,List.of("job line identity mismatch"),List.of(),Set.of(),JackyunParcelNormalizer.EvidenceKind.READ_INCOMPLETE,Set.of());
        observedBook.finish(observedBook.begin(1,2,"125"),jobConflict);
        var jobAttempt=observedBook.find(1,2,"125").orElseThrow().lastAttempt();
        check(jobAttempt.outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION && jobAttempt.reasons().contains(new JackyunShipmentBook.Reason("JOB_LINE_IDENTITY",null)),"independent job identity outranks incomplete source");
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicateOms.at("/result/data/0")).put("mainPostid","TRACK1");
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicateOms.at("/result/data/1")).put("mainPostid","TRACK1");
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicatePacks.at("/result/data/0")).put("logisticNo","TRACK1");
        ((com.fasterxml.jackson.databind.node.ObjectNode)duplicatePacks.at("/result/data/1")).put("logisticNo","TRACK1");
        try { observedBook.finish(observedBook.begin(1,2,"125"),ParcelFixtureTest.read(duplicateOms,jobs,duplicatePacks)); throw new AssertionError("duplicate foreign tracking accepted"); } catch(java.io.IOException expected) { }
        var duplicateCollision=observedBook.find(1,2,"125").orElseThrow().lastAttempt();
        check(duplicateCollision.reasons().containsAll(List.of(new JackyunShipmentBook.Reason("TRACKING_DUPLICATE","P1"),new JackyunShipmentBook.Reason("TRACKING_DUPLICATE","P2"),new JackyunShipmentBook.Reason("TRACKING_COLLISION","P1"),new JackyunShipmentBook.Reason("TRACKING_COLLISION","P2"))),"duplicate plus foreign ownership reports all refs");
        var overOms=oms.deepCopy(); var overPacks=packs.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)overOms.at("/result/data/0")).put("mainPostid","TRACK1");
        ((com.fasterxml.jackson.databind.node.ObjectNode)overPacks.at("/result/data/0")).put("logisticNo","TRACK1");
        ((com.fasterxml.jackson.databind.node.ObjectNode)overOms.at("/result/data/1")).put("sellCount",3);
        ((com.fasterxml.jackson.databind.node.ObjectNode)overPacks.at("/result/data/1/packDetailList/0")).put("packCount",3);
        var overAndForeign=ParcelFixtureTest.read(overOms,jobs,overPacks);
        check(overAndForeign.trustedPacks().isEmpty() && overAndForeign.ownershipPacks().contains("P1"),"overcount keeps independently scoped ownership claim");
        try { observedBook.finish(observedBook.begin(1,2,"125"),overAndForeign); throw new AssertionError("overcount foreign tracking accepted"); } catch(java.io.IOException expected) { }
        var overAttempt=observedBook.find(1,2,"125").orElseThrow().lastAttempt();
        check(overAttempt.outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION && overAttempt.reasons().containsAll(List.of(new JackyunShipmentBook.Reason("TRACKING_COLLISION","P1"),new JackyunShipmentBook.Reason("SKU_OVERCOUNT","P1"),new JackyunShipmentBook.Reason("SKU_OVERCOUNT","P2"))),"overcount cannot hide independent foreign tracking");
        var incompleteOver=new JackyunParcelNormalizer.Result(overAndForeign.status(),overAndForeign.shipment(),overAndForeign.diagnostics(),overAndForeign.parcels(),Set.of(),JackyunParcelNormalizer.EvidenceKind.READ_INCOMPLETE,overAndForeign.ownershipPacks());
        var incompleteOverBook=new JackyunShipmentBook(ds,(c,t,m,o)->exact);
        incompleteOverBook.finish(incompleteOverBook.begin(8,2,"2001"),incompleteOver);
        var incompleteOverAttempt=incompleteOverBook.find(8,2,"2001").orElseThrow().lastAttempt();
        check(incompleteOverAttempt.outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION && incompleteOverAttempt.reasons().containsAll(List.of(new JackyunShipmentBook.Reason("SKU_OVERCOUNT","P1"),new JackyunShipmentBook.Reason("READ_READ_INCOMPLETE",null))),"independent overcount outranks incomplete source");
        var badOms=oms.deepCopy(); ((com.fasterxml.jackson.databind.node.ObjectNode)badOms.at("/result/data/0")).put("consignTime","2025-02-30 08:00:00");
        observedBook.finish(observedBook.begin(1,2,"125"),ParcelFixtureTest.read(badOms,jobs,truncated));
        var badAttempt=observedBook.find(1,2,"125").orElseThrow().lastAttempt();
        check(badAttempt.outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION && badAttempt.reasons().containsAll(List.of(new JackyunShipmentBook.Reason("OMS_CHRONOLOGY_INVALID","P1"),new JackyunShipmentBook.Reason("READ_READ_INCOMPLETE",null))),"incomplete plus scoped chronology reports both");
        var edgeScope=new JackyunParcelReader.Scope("3000","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),scope.boxesBySku());
        var edgeBook=new JackyunShipmentBook(ds,(c,t,m,o)->edgeScope);
        var existing=new JackyunParcelNormalizer.Parcel("X","carrier","EDGE1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("EDGE1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        var otherNew=new JackyunParcelNormalizer.Parcel("Y","carrier","EDGE2",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("EDGE2"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        edgeBook.finish(edgeBook.begin(1,2,"3000"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.PARTIAL,List.of(),List.of(existing),Set.of("X")));
        var stolen=new JackyunParcelNormalizer.Parcel("X","carrier","TRACK1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("TRACK1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        for(var ordered:List.of(List.of(stolen,otherNew),List.of(otherNew,stolen))) {
            try { edgeBook.finish(edgeBook.begin(1,2,"3000"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),ordered,Set.of("X","Y"))); throw new AssertionError("changed parcel collision accepted"); } catch(java.io.IOException expected) { }
            var ev=edgeBook.find(1,2,"3000").orElseThrow();
            check(ev.lastAttempt().reasons().containsAll(List.of(new JackyunShipmentBook.Reason("TRACKING_COLLISION","X"),new JackyunShipmentBook.Reason("PARCEL_CONTRADICTION","X"))) && ev.evidence().parcels().equals(List.of(existing)) && edgeBook.findByTracking(1,2,"EDGE2").isEmpty(),"changed parcel foreign collision quarantines group in either order");
        }
        var reused=new JackyunParcelNormalizer.Parcel("Y","carrier","EDGE1",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("EDGE1"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        try { edgeBook.finish(edgeBook.begin(1,2,"3000"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.COMPLETE,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(existing,reused),Set.of("X","Y"))); throw new AssertionError("same order other package collision accepted"); } catch(java.io.IOException expected) { }
        check(edgeBook.find(1,2,"3000").orElseThrow().lastAttempt().reasons().contains(new JackyunShipmentBook.Reason("TRACKING_COLLISION","Y")),"same order other package collision reason");
        edgeBook.finish(edgeBook.begin(1,2,"3000"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(existing,otherNew),Set.of("X","Y")));
        check(edgeBook.findByTracking(1,2,"EDGE2").isPresent() && edgeBook.find(1,2,"3000").orElseThrow().lastAttempt().reasons().stream().noneMatch(r->r.code().equals("TRACKING_COLLISION")),"clean tracking recovery");
        var complementaryScope=new JackyunParcelReader.Scope("3001","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),Map.of("A",new JackyunParcelReader.Original(1,"box","GA","BA","NA"),"B",new JackyunParcelReader.Original(1,"box","GB","BB","NB")));
        var complementaryBook=new JackyunShipmentBook(ds,(c,t,m,o)->complementaryScope);
        var aKnown=new JackyunParcelNormalizer.Line("A","box",BigDecimal.ONE,"A-LOT"); var aUnknown=new JackyunParcelNormalizer.Line("A","box",BigDecimal.ONE,null);
        var bKnown=new JackyunParcelNormalizer.Line("B","box",BigDecimal.ONE,"B-LOT"); var bUnknown=new JackyunParcelNormalizer.Line("B","box",BigDecimal.ONE,null);
        var firstParts=new JackyunParcelNormalizer.Parcel("C","carrier","COMP",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("COMP"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(aKnown,bUnknown));
        var laterParts=new JackyunParcelNormalizer.Parcel("C","carrier","COMP",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("COMP"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(aUnknown,bKnown));
        complementaryBook.finish(complementaryBook.begin(1,2,"3001"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(firstParts),Set.of("C")));
        complementaryBook.finish(complementaryBook.begin(1,2,"3001"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(laterParts),Set.of("C")));
        var complementary=complementaryBook.find(1,2,"3001").orElseThrow();
        check(complementary.evidence().parcels().get(0).lines().containsAll(List.of(aKnown,bKnown)) && complementary.lastAttempt().reasons().contains(new JackyunShipmentBook.Reason("LOT_MISSING","C")),"independent compatible lot retained with omitted peer");
        var contestedScope=new JackyunParcelReader.Scope("3004","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),complementaryScope.boxesBySku());
        var contestedBook=new JackyunShipmentBook(ds,(c,t,m,o)->contestedScope);
        var contestedOld=new JackyunParcelNormalizer.Parcel("C","carrier","CONTEST",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("CONTEST"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(aKnown,bUnknown));
        var aWrong=new JackyunParcelNormalizer.Line("A","box",BigDecimal.ONE,"A-OTHER");
        var contestedNew=new JackyunParcelNormalizer.Parcel("C","carrier","CONTEST",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("CONTEST"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(aWrong,bKnown));
        contestedBook.finish(contestedBook.begin(1,2,"3004"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(contestedOld),Set.of("C")));
        contestedBook.finish(contestedBook.begin(1,2,"3004"),new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.SHIPPED,List.of(),List.of(contestedNew),Set.of("C")));
        var contested=contestedBook.find(1,2,"3004").orElseThrow();
        check(contested.lastAttempt().outcome()==JackyunShipmentBook.AttemptOutcome.CONTRADICTION && contested.evidence().parcels().get(0).lines().containsAll(List.of(aKnown,bKnown)) && !contested.evidence().parcels().get(0).lines().contains(aWrong),"consistent SKU enrichment survives independent conflicting SKU");
        var raceBook=new JackyunShipmentBook(ds,(c,t,m,o)->scope);
        var raceParcel=new JackyunParcelNormalizer.Parcel("R","carrier","RACE",JackyunParcelNormalizer.Dispatch.DISPATCHED,1735689600000L,List.of("RACE"),JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,JackyunParcelNormalizer.CarrierMilestone.UNKNOWN,List.of(line));
        var raceResult=new JackyunParcelNormalizer.Result(JackyunParcelNormalizer.Status.PARTIAL,JackyunParcelNormalizer.Shipment.PARTIAL,List.of(),List.of(raceParcel),Set.of("R"));
        var raceA=raceBook.begin(9,2,"3002"); var raceB=raceBook.begin(9,2,"3003");
        var racers=java.util.concurrent.Executors.newFixedThreadPool(2); var start=new java.util.concurrent.CountDownLatch(1);
        try {
            var ra=racers.submit(()->{ start.await(); try { return raceBook.finish(raceA,raceResult); } catch(java.io.IOException e) { return false; } });
            var rb=racers.submit(()->{ start.await(); try { return raceBook.finish(raceB,raceResult); } catch(java.io.IOException e) { return false; } });
            start.countDown(); check(ra.get()!=rb.get(),"concurrent tracking has one owner");
            var va=raceBook.find(9,2,"3002").orElseThrow(); var vb=raceBook.find(9,2,"3003").orElseThrow();
            var loser=va.evidence()==null?va:vb;
            check(loser.evidence()==null && loser.lastAttempt()!=null && loser.lastAttempt().reasons().contains(new JackyunShipmentBook.Reason("TRACKING_COLLISION","R")),"concurrent collision durable on losing order");
        } finally { racers.shutdownNow(); }
        System.out.println("shipment book SQL replay, stale run, retained evidence and scoped lookup passed");
    }
}
