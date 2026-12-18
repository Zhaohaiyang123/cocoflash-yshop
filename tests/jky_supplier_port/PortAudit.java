import co.yixiang.yshop.module.order.service.cocoflash.*;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient.State;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

public class PortAudit {
    private static final String PAID = "90000001";
    private static final String PENDING = "90000002";
    private static final String MOCK = "90000003";
    private static final String NUMBER = "ERP-ORDER-711";
    private static final String INTERNAL = "ERP-ID-811";
    private static final String NATIVE_JOB = "WMS-FROM-NATIVE";
    private static final String SKU = "2625770019728360448";
    private static final String TX = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String REQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String CANCEL = UUID.nameUUIDFromBytes(("CANCEL_FULL:"+PAID).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-","");
    private static String lineId(String order) { return "0".repeat(32-order.length())+order; }
    private static String quoteId(String order) { return "1".repeat(32-order.length())+order; }
    private static void syncQuote(String order) {
        db.update("UPDATE cocoflash_checkout_quote q JOIN cocoflash_purchase_order o ON o.quote_id=q.id SET q.snapshot_json=o.snapshot_json WHERE o.order_no=?",order);
    }
    private static final String MOCK_JOB = "WMS-FROM-MOCK";
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final CheckoutQuoteService.QuoteLine LINE = new CheckoutQuoteService.QuoteLine(1,2,"Fixture box",Map.of(), "jackyun-test-company-0002",SKU,1,100,100L,7L,true,null);
    private static final CheckoutQuoteService.Snapshot QUOTE = new CheckoutQuoteService.Snapshot("RETAIL",null,null,null,1,Map.of(),null,null,List.of(LINE),1,0,100,0,100L,true,null);
    private static int pass, total;
    private static JdbcTemplate db;

    private static void check(String label, boolean condition) {
        total++;
        if (condition) pass++;
        System.out.println((condition ? "PASS " : "FAIL ")+label);
    }
    private static boolean blocked(Runnable f) {
        try { f.run(); return false; }
        catch (IllegalStateException expected) { return expected.getMessage().contains("尚未接入"); }
    }
    private static boolean refused(Runnable f) {
        try { f.run(); return false; } catch (IllegalArgumentException expected) { return true; }
    }
    private static boolean pendingLogistics(Runnable f) {
        try { f.run(); return false; }
        catch (IllegalArgumentException expected) { return "物流资料待核实，请稍后重试".equals(expected.getMessage()); }
    }
    private static void original(String source, String state, boolean sent) throws Exception {
        db.update("INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,shortages_json,send_started,created_at,updated_at) VALUES (?,19,27,?,?,?,'[]',?,NOW(3),NOW(3))",
            source, quoteId(source), JSON.writeValueAsString(QUOTE), state,sent);
        db.update("INSERT INTO cocoflash_quote_order_binding VALUES (19,27,?,'SINGLE',?)",quoteId(source),source);
        db.update("INSERT INTO cocoflash_checkout_quote VALUES (?,19,27,'{}',?,NOW(3))",quoteId(source),JSON.writeValueAsString(QUOTE));
        db.update("INSERT INTO cocoflash_purchase_order_line VALUES (?,?,1,?)", lineId(source),source,JSON.writeValueAsString(LINE));
    }
    private static void synthetic(String source, String job, String saleId, String tracking) {
        db.update("INSERT INTO cocoflash_mock_sale VALUES (?,'LOCKED','RETAIL',NULL,100,NOW(3),NOW(3))",source);
        db.update("INSERT INTO cocoflash_mock_sale_identity VALUES (?,?)",source,saleId);
        db.update("INSERT INTO cocoflash_mock_sale_line VALUES (?,1,?,'jackyun-test-company-0002',?,1,100,1,0)",source,lineId(source),SKU);
        db.update("INSERT INTO cocoflash_mock_handoff VALUES (?,'ACCEPTED',?,NOW(3))",source,job);
        db.update("INSERT INTO cocoflash_mock_shipment_job VALUES (?,?,TRUE)",source,job);
        db.update("INSERT INTO cocoflash_mock_parcel(parcel_id,order_no,handoff_no,carrier,tracking_no,dispatched_at) VALUES (?,?,?,'Fixture courier',?,NOW(3))","P-"+source,source,job,tracking);
        db.update("INSERT INTO cocoflash_mock_parcel_line(parcel_id,line_id,erp_instance,erp_sku_id,boxes,lot) VALUES (?,?,'jackyun-test-company-0002',?,1,'MOCK-LOT')","P-"+source,lineId(source),SKU);
    }
    private static void ledger(String key, String serializedSource, String phase, String number, String internal, String job, State state) throws Exception {
        var line = new JackyunSaleClient.Line(lineId(key), "2625770019719971840", SKU, "CFH5NG261202A", "CFH5NG261202AB1", "米白色 2只/盒", "盒", "90000009".equals(key)?2:1, 100);
        var order = new JackyunSaleClient.Order(serializedSource, "2625123664451371264", "可可闪电0002流程联调","2625123451488633856","CFTEST-"+serializedSource,"内部测试","内部样品勿承运","00000000000","内部测试地址，禁止配送",6,0,List.of(line));
        String observation = state==null ? null : JSON.writeValueAsString(state==State.PARTIAL ? new JackyunSaleClient.Result(state,number,internal,"fixture",List.of(new JackyunSaleClient.StockDelta(SKU,1))) : new JackyunSaleClient.Result(state,number,internal,"fixture"));
        db.update("INSERT INTO cocoflash_jky_sale(source_no,order_json,observation_json,phase,trade_no,trade_id,isolation_marker,wms_job_no) VALUES (?,?,?,?,?,?,'fixture',?)",key,JSON.writeValueAsString(order),observation,phase,number,internal,job);
        if (!"ABANDONED".equals(phase)) db.update("UPDATE cocoflash_jky_sale SET held_observed_at=COALESCE((SELECT DATE_SUB(payment_deadline,INTERVAL 15 MINUTE) FROM cocoflash_purchase_order WHERE order_no=?),NOW(3)-INTERVAL 2 SECOND),wms_observed_at=CASE WHEN wms_job_no IS NULL THEN NULL ELSE NOW(3) END WHERE source_no=?",key,key);
        if (Set.of("RELEASED","WAREHOUSE_CONFIRMED").contains(phase)) terminalEvidence(key,"WAREHOUSE_CONFIRMED".equals(phase));
    }
    private static void activeEvidence(String no,boolean partial) throws Exception {
        var baseline=List.of(new JackyunSaleClient.Stock(SKU,"123456",7,7,0));
        db.update("UPDATE cocoflash_jky_sale SET baseline_json=?,created_at=NOW(3)-INTERVAL 1 HOUR,preflight_owner=MD5(CONCAT(source_no,'owner')),active_action='CREATE',wms_job_no=NULL,wms_observed_at=NULL,held_observed_at=CASE WHEN ? THEN NULL ELSE held_observed_at END,partial_observation_json=CASE WHEN ? THEN observation_json ELSE NULL END WHERE source_no=?",JSON.writeValueAsString(baseline),partial,partial,no);
        db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) SELECT source_no,'CREATE','worker',MD5(CONCAT(source_no,'create')),CASE WHEN held_observed_at IS NULL THEN NOW(3)-INTERVAL 2 SECOND ELSE DATE_SUB(held_observed_at,INTERVAL 1 SECOND) END FROM cocoflash_jky_sale WHERE source_no=?",no);
        db.update("INSERT INTO cocoflash_jky_sale_sku_guard(sku_id,owner_source) VALUES (?,?)",SKU,no);
    }
    private static void terminalEvidence(String no,boolean warehouse) throws Exception {
        var baseline=List.of(new JackyunSaleClient.Stock(SKU,"123456",7,7,0));
        if (warehouse) {
            db.update("UPDATE cocoflash_jky_sale SET held_observed_at=NOW(3)-INTERVAL 30 SECOND WHERE source_no=?",no);
            db.update("UPDATE cocoflash_purchase_order SET payment_deadline=(SELECT DATE_ADD(held_observed_at,INTERVAL 15 MINUTE) FROM cocoflash_jky_sale WHERE source_no=?) WHERE order_no=?",no,no);
        }
        db.update("UPDATE cocoflash_jky_sale SET baseline_json=?,created_at=NOW(3)-INTERVAL 1 HOUR,preflight_owner=MD5(CONCAT(source_no,'owner')),active_action=?,wms_observed_at=CASE WHEN ? THEN NOW(3) ELSE NULL END WHERE source_no=?",JSON.writeValueAsString(baseline),warehouse?"REAUDIT":"CANCEL",warehouse,no);
        db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=?",no);
        db.update("DELETE FROM cocoflash_jky_wms_receipt WHERE source_no=?",no);
        if (warehouse) db.update("INSERT INTO cocoflash_jky_wms_receipt SELECT source_no,trade_no,trade_id,wms_job_no,wms_observed_at FROM cocoflash_jky_sale WHERE source_no=?",no);
        db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) SELECT source_no,'CREATE','worker',MD5(CONCAT(source_no,'create')),DATE_SUB(held_observed_at,INTERVAL 1 SECOND) FROM cocoflash_jky_sale WHERE source_no=?",no);
        if (warehouse) {
            db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) SELECT source_no,'AUDIT','worker',MD5(CONCAT(source_no,'audit')),DATE_ADD(held_observed_at,INTERVAL 3 SECOND) FROM cocoflash_jky_sale WHERE source_no=?",no);
            db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) SELECT source_no,'REAUDIT','worker',MD5(CONCAT(source_no,'reaudit')),DATE_ADD(held_observed_at,INTERVAL 4 SECOND) FROM cocoflash_jky_sale WHERE source_no=?",no);
        } else db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token,claimed_at) SELECT source_no,'CANCEL','worker',MD5(CONCAT(source_no,'cancel')),NOW(3) FROM cocoflash_jky_sale WHERE source_no=?",no);
    }
    private static void schema(Path sql) throws Exception {
        var create = Pattern.compile("(?ms)^CREATE TABLE IF NOT EXISTS .*?;");
        for (String f: List.of("006_buyer_qualification.sql","007_checkout_quote.sql","008_order_lock.sql","009_local_payment.sql","010_shipment_readback.sql","011_ordinary_after_sales.sql","012_shipment_trace.sql","016_transaction_desk.sql","019_retail_lens_notice.sql","022_jackyun_sale_ledger.sql","022_jackyun_sale_ledger.sql","026_jackyun_wms_receipt.sql","026_jackyun_wms_receipt.sql","031_after_sale_signature.sql","031_after_sale_signature.sql")) {
            var statements = create.matcher(Files.readString(sql.resolve(f)));
            while (statements.find()) db.execute(statements.group());
        }
        db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) c -> {
            try (var st=c.createStatement()) {
                var migration=Files.readString(sql.resolve("027_store_after_sales.sql")).split("CREATE TABLE IF NOT EXISTS")[0].replaceAll("(?m)^--.*$", "");
                for (int i=0;i<2;i++) for (var part:migration.split(";")) if(!part.isBlank()) st.execute(part);
            } catch (java.io.IOException e) { throw new java.sql.SQLException(e); }
            return null;
        });
        db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) c -> {
            try (var st=c.createStatement()) {
                for (int i=0;i<2;i++) for (var part:Files.readString(sql.resolve("024_jackyun_sale_times.sql")).replaceAll("(?m)^--.*$", "").split(";")) if (!part.isBlank()) st.execute(part);
            } catch (java.io.IOException e) { throw new java.sql.SQLException(e); }
            return null;
        });
        var events = create.matcher(Files.readString(sql.resolve("027_store_after_sales.sql")));
        if (!events.find()) throw new IllegalStateException("027 after-sale event schema unavailable");
        db.execute(events.group());
        db.update("INSERT INTO cocoflash_after_sale(after_sale_no,order_no,tenant_id,member_id,request_key,request_hash,remedy,reason_code,details,state,reserved_fen,refund_no,created_at,updated_at) VALUES ('HISTORICAL-AS','HISTORICAL-ORDER',19,27,'HISTORICAL-REQUEST',REPEAT('x',64),'RETURN','QUALITY','fixture','APPROVED',100,'HISTORICAL-REFUND',NOW(3),NOW(3))");
        db.update("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,amount_fen,created_at) VALUES ('HISTORICAL-AS','REVIEW',1,100,NOW(3))");
        db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) c -> {
            try (var st=c.createStatement()) {
                for (int i=0;i<2;i++) for (var part:Files.readString(sql.resolve("028_receipt_decisions.sql")).replaceAll("(?m)^--.*$", "").split(";")) if (!part.isBlank()) st.execute(part);
            } catch (java.io.IOException e) { throw new java.sql.SQLException(e); }
            return null;
        });
        db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) c -> {
            try (var st=c.createStatement()) {
                for (int i=0;i<2;i++) for (var part:Files.readString(sql.resolve("029_after_sale_decision.sql")).replaceAll("(?m)^--.*$", "").split(";")) if (!part.isBlank()) st.execute(part);
            } catch (java.io.IOException e) { throw new java.sql.SQLException(e); }
            return null;
        });
        for (String[] column: new String[][] {{"cocoflash_after_sale","active_receipt_event_id"},{"cocoflash_after_sale_event","receipt_hash"},{"cocoflash_after_sale_event","receipt_boxes"},{"cocoflash_after_sale_event","receipt_event_id"}}) {
            if (db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?",Integer.class,column[0],column[1]) != 1) throw new IllegalStateException("028 missing column " + column[0] + "." + column[1]);
        }
        check("028 preserves empty historical receipt authority", db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale WHERE after_sale_no='HISTORICAL-AS' AND active_receipt_event_id IS NULL",Integer.class)==1 && db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no='HISTORICAL-AS' AND receipt_hash IS NULL AND receipt_boxes IS NULL AND receipt_event_id IS NULL",Integer.class)==1);
        db.update("DELETE FROM cocoflash_after_sale_event WHERE after_sale_no='HISTORICAL-AS'");
        db.update("DELETE FROM cocoflash_after_sale WHERE after_sale_no='HISTORICAL-AS'");
    }
    public static void main(String[] args) throws Exception {
        var ds = new DriverManagerDataSource(System.getenv("LEDGER_TEST_URL"),System.getenv("LEDGER_TEST_USER"),System.getenv("LEDGER_TEST_PASSWORD"));
        db = new JdbcTemplate(ds); schema(Path.of(args[0]));
        String upstream = Files.readString(Path.of(args[0]).resolve("../yixiang-drink-open.sql"));
        var userDdl=Pattern.compile("(?ms)^CREATE TABLE `yshop_user` .*?;").matcher(upstream);
        if(!userDdl.find()) throw new IllegalStateException("official yshop user schema unavailable");
        db.execute(userDdl.group());
        db.update("INSERT INTO yshop_user(id,tenant_id,status,deleted,username,password) VALUES (27,19,0,0,'fixture-shopper','not-used')");
        original(PAID,"PAID_PENDING_HANDOFF",true);
        original(PENDING,"LOCK_PENDING",true);
        original(MOCK,"PAID_PENDING_HANDOFF",true);
        synthetic(PAID,MOCK_JOB,"MOCK-SALE-COLLISION","MOCK-TRACK-COLLISION");
        synthetic(PENDING,"MOCK-JOB-PENDING","MOCK-SALE-PENDING","MOCK-TRACK-PENDING");
        synthetic(MOCK,"MOCK-JOB-ONLY","MOCK-SALE-ONLY","MOCK-TRACK-ONLY");
        ledger(PAID,PAID,"WAREHOUSE_CONFIRMED",NUMBER,INTERNAL,NATIVE_JOB,State.WAREHOUSE_CONFIRMED);
        ledger(PENDING,PENDING,"RECONCILE","ERP-PENDING-NO","ERP-PENDING-ID","WMS-UNPROVEN",State.UNKNOWN);
        db.update("INSERT INTO cocoflash_payment_receipt SELECT source_no,'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',100,DATE_ADD(held_observed_at,INTERVAL 1 SECOND),DATE_ADD(held_observed_at,INTERVAL 2 SECOND) FROM cocoflash_jky_sale WHERE source_no=?",PAID);
        db.update("INSERT INTO cocoflash_after_sale(after_sale_no,order_no,tenant_id,member_id,request_key,request_hash,remedy,reason_code,details,sealed,state,decision_reason,reserved_fen,approved_fen,approved_remedy,refund_no,tracking_no,created_at,updated_at) VALUES ('FAKE-AS',?,19,27,'REQUEST-1',REPEAT('x',64),'REFUND_ONLY','QUALITY','fixture',NULL,'APPROVED','',100,100,'REFUND_ONLY','FAKE-REFUND',NULL,NOW(3),NOW(3))",PAID);
        db.update("INSERT INTO cocoflash_mock_after_sale_decision VALUES ('FAKE-AS','APPROVED','fixture',100)");
        db.update("INSERT INTO cocoflash_mock_refund VALUES ('AFTER-REFUND',?,'AFTER_SALE:FAKE-AS','aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',25,'SUCCESS',NOW(3))",PAID);
        db.update("INSERT INTO cocoflash_mock_refund VALUES ('ce45eb05f7d23ebb86da7c5d6af58210',?,'CANCEL_FULL','aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',100,'SUCCESS',NOW(3))",PAID);
        db.update("INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,transaction_id,paid_at,created_at) SELECT order_no,'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb','LOCAL-MERCHANT','LOCAL-APP','CNY',amount_fen,'SUCCESS',transaction_id,paid_at,DATE_SUB(paid_at,INTERVAL 1 SECOND) FROM cocoflash_payment_receipt WHERE order_no=?",PAID);
        System.out.println("RAW independent fixture "+db.queryForMap("SELECT p.order_no,p.state,j.trade_no,j.trade_id,j.wms_job_no,m.handoff_no AS mock_job FROM cocoflash_purchase_order p JOIN cocoflash_jky_sale j ON p.order_no=j.source_no JOIN cocoflash_mock_handoff m ON m.order_no=p.order_no WHERE p.order_no=?",PAID));
        var mock = new LocalErpSimulator(db,JSON,"synthetic","",""); mock.initialize();
        var nativePort = args.length>1 && "flip-kind".equals(args[1]) ? (SupplierPort) Proxy.newProxyInstance(SupplierPort.class.getClassLoader(),new Class<?>[]{SupplierPort.class}, (p,method,v) -> switch (method.getName()) {
            case "kind" -> SupplierPort.Kind.SYNTHETIC;
            case "isNative" -> java.lang.reflect.InvocationHandler.invokeDefault(p,method,v);
            case "fault" -> "OK";
            case "read" -> mock.read((String)v[0]);
            default -> throw new AssertionError("unexpected supplier operation "+method.getName());
        }) : new NativeReadOnlySupplier();
        var orders = new PurchaseOrderStore(db,null,JSON,null,nativePort);
        var shipment = new ShipmentReadback(db,orders,JSON,nativePort);
        JdbcTemplate staffDb = db;
        if (args.length>1 && "trade-id".equals(args[1])) {
            staffDb = new JdbcTemplate(ds) {
                @Override
                public <T> List<T> query(String sql, org.springframework.jdbc.core.RowMapper<T> mapper, Object... parameters) {
                    return super.query(sql.replace("i.trade_no=?", "i.trade_id=?"),mapper,parameters);
                }
            };
        }
        var desk = new TransactionDeskService(staffDb,orders,nativePort,shipment,JSON,"");
        var auto = new RetailAutoRefund(db,orders,nativePort,shipment);
        var ordinary = new OrdinaryAfterSaleService(db,orders,shipment,null,auto,null,JSON,nativePort,"");
        var purchase = new PurchaseOrderService(orders,nativePort);
        var paid = orders.get(19,27,PAID);
        var employee = desk.read(19,PAID);
        check("paid purchase reads native job and observed acceptance time", NATIVE_JOB.equals(paid.handoffNo()) && paid.warehouseAcceptedAt()!=null && paid.paidAt()!=null);
        check("employee reads the native sale number and job", employee.supplier()!=null && NUMBER.equals(employee.supplier().supplierSaleId()) && NATIVE_JOB.equals(employee.warehouseJob()));
        check("exact tradeNo resolves the original", desk.search(19,"SUPPLIER",NUMBER).stream().map(TransactionDeskService.OrderView::orderNo).toList().equals(List.of(PAID)));
        check("internal tradeId does not resolve", desk.search(19,"SUPPLIER",INTERNAL).isEmpty());
        check("mock supplier sale number does not resolve", desk.search(19,"SUPPLIER","MOCK-SALE-COLLISION").isEmpty());
        check("different tenant and casing do not resolve native sale", desk.search(20,"SUPPLIER",NUMBER).isEmpty() && desk.search(19,"SUPPLIER",NUMBER.toLowerCase()).isEmpty());
        check("native paid member has unknown shipment despite complete mock data", shipment.member(19,27,PAID).state().equals("UNKNOWN") && shipment.member(19,27,PAID).packages().isEmpty());
        check("native paid staff shipment is unknown with no invented quantity", employee.shipment().state().equals("UNKNOWN") && employee.shipment().shippedBoxes()==null);
        check("native shipment has not persisted mock proof", db.queryForObject("SELECT COUNT(*) FROM cocoflash_shipment_proven",Integer.class)==0);
        check("native reverse tracking requires verified logistics", pendingLogistics(()->desk.search(19,"TRACKING","MOCK-TRACK-COLLISION")));
        check("native lot lookup remains unsupported", blocked(()->shipment.trace(19,"MOCK-LOT",null,3)));
        if (args.length>1) {
            System.out.printf("PLANTED %s %d/%d%n",args[1],pass,total);
            if (pass!=total) System.exit(1);
            return;
        }
        var exposedRefunds=employee.refunds().stream().map(refund->refund.get("purpose")).toList();
        System.out.println("RAW staff native merchant purposes "+exposedRefunds);
        check("native staff preserves explicit local merchant cancellation refund", exposedRefunds.contains("CANCEL_FULL") && "SUCCESS".equals(paid.refundState()));
        check("native staff does not report simulated ordinary after-sales refund", !exposedRefunds.contains("AFTER_SALE:FAKE-AS"));
        check("native ordinary after-sales reject missing requests and foreign owners", refused(()->ordinary.apply(19,27,null)) && refused(()->ordinary.detail(19,28,"FAKE-AS")) && refused(()->ordinary.list(19,28,PAID)) && refused(()->ordinary.tracking(19,27,null)) && refused(()->ordinary.detail(20,27,"FAKE-AS")));
        check("native retail automatic refund and stop remain ineligible", !auto.early(paid,LocalDateTime.now()) && !auto.stop(19,27,"FAKE-AS"));
        check("native pending detail remains pending; uncertain sale and job stay unknown", purchase.detail(19,27,PENDING).state().equals("LOCK_PENDING") && desk.read(19,PENDING).supplier()==null && orders.get(19,27,PENDING).handoffNo()==null);
        check("native uncertain tradeNo does not resolve", desk.search(19,"SUPPLIER","ERP-PENDING-NO").isEmpty());
        check("native mode does not consult mock supplier evidence when native ledger missing", desk.read(19,MOCK).supplier()==null && orders.get(19,27,MOCK).handoffNo()==null);
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no=' ' WHERE source_no=?",PAID);
        check("blank job never falls back to mock handoff", orders.get(19,27,PAID).handoffNo()==null && desk.read(19,PAID).warehouseJob()==null);
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no=?,phase='SUBMITTED' WHERE source_no=?",NATIVE_JOB,PAID);
        check("mismatched warehouse phase never proves handoff", orders.get(19,27,PAID).handoffNo()==null && desk.read(19,PAID).warehouseJob()==null);
        db.update("UPDATE cocoflash_jky_sale SET phase='WAREHOUSE_CONFIRMED', observation_json=JSON_SET(observation_json,'$.tradeId','foreign-id') WHERE source_no=?",PAID);
        check("mismatched internal identity suppresses job and supplier lookup", orders.get(19,27,PAID).handoffNo()==null && desk.search(19,"SUPPLIER",NUMBER).isEmpty());
        var syntheticOrders = new PurchaseOrderStore(db,null,JSON,null,mock);
        var syntheticShip = new ShipmentReadback(db,syntheticOrders,JSON,mock);
        var syntheticDesk = new TransactionDeskService(db,syntheticOrders,mock,syntheticShip,JSON,"");
        var syntheticView = syntheticDesk.read(19,MOCK);
        check("synthetic adapter still returns its complete sale and handoff", syntheticView.supplier().lines().size()==1 && syntheticView.warehouseJob().equals("MOCK-JOB-ONLY") && syntheticOrders.get(19,27,MOCK).warehouseAcceptedAt()!=null);
        check("synthetic staff looks up its own supplier, tracking and lot", syntheticDesk.search(19,"SUPPLIER","MOCK-SALE-ONLY").size()==1 && syntheticDesk.search(19,"TRACKING","MOCK-TRACK-ONLY").size()==1 && syntheticShip.trace(19,"MOCK-LOT",null,10).orders().size()==3);
        check("synthetic reads the full parcel", syntheticView.shipment().state().equals("SHIPPED") && syntheticView.shipment().shippedBoxes()==1 && syntheticView.shipment().packages().get(0).trackingNo().equals("MOCK-TRACK-ONLY"));
        if (args.length==1) {
            db.update("UPDATE cocoflash_jky_sale SET phase='HELD',observation_json=JSON_OBJECT('state','HELD','tradeNo',trade_no,'tradeId',trade_id,'diagnostic','fixture') WHERE source_no=?",PENDING);
            String sentState = purchase.cancel(19,27,PENDING).state();
            db.update("UPDATE cocoflash_purchase_order SET state='LOCK_PENDING',send_started=0,cancel_requested=0 WHERE order_no=?",PENDING);
            String unsentState = purchase.cancel(19,27,PENDING).state();
            System.out.println("RAW cancellation "+db.queryForMap("SELECT o.state,o.send_started,j.phase FROM cocoflash_purchase_order o JOIN cocoflash_jky_sale j ON j.source_no=o.order_no WHERE o.order_no=?",PENDING));
            check("native cancellation when the durable send flag is set does not claim closure", sentState.equals("CANCEL_REQUESTED"));
            check("native cancellation with contradictory send flag does not report release/closure", !unsentState.equals("CANCELLED"));
            db.update("UPDATE cocoflash_jky_sale SET observation_json=JSON_SET(observation_json,'$.tradeId',trade_id),order_json=JSON_SET(order_json,'$.source','90009999') WHERE source_no=?",PAID);
            check("bound ledger source mismatch does not take another original's job", orders.get(19,27,PAID).handoffNo()==null && desk.search(19,"SUPPLIER",NUMBER).isEmpty());
            check("non-synthetic source rejects mock initialization before fixture writes",
                    checkBadSource());
            check("profile off and either disabled switch exclude the synthetic bean",
                    beanCount(false,true,true,"synthetic")==0 && beanCount(true,false,true,"synthetic")==0 && beanCount(true,true,false,"synthetic")==0);
            check("synthetic profile and both switches enable the supplier adapter", beanCount(true,true,true,"synthetic")==1);
            check("mock profile with Jackyun source excludes simulator", beanCount(true,true,true,"jackyun")==0);
            check("native profile with synthetic source excludes simulator", beanCount(true,true,true,"synthetic",true)==0);
            int omittedSource=beanCount(true,true,true,null);
            System.out.println("RAW changed expectation for explicitly scoped supplier; omitted source bean count="+omittedSource);
            check("omitted source registers no supplier, as on intentionally explicit clean base", omittedSource==0);

            var ledger = new co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger(ds);
            db.update("UPDATE cocoflash_jky_sale SET phase='DISPATCHING' WHERE source_no=?",PAID);
            final boolean[] authorizerCalled={false};
            boolean rejectedMutation=false;
            try { ledger.recoverInterrupted(PAID,"tester",(c,p,o,a)->{authorizerCalled[0]=true; return true;}); }
            catch (java.io.IOException e) { rejectedMutation="SALE_SOURCE_MISMATCH".equals(e.getMessage()); }
            check("wrong typed original blocks ledger recovery mutation before authorization", rejectedMutation && !authorizerCalled[0] && "DISPATCHING".equals(db.queryForObject("SELECT phase FROM cocoflash_jky_sale WHERE source_no=?",String.class,PAID)));

            original("90000004","LOCK_PENDING",false);
            original("90000005","LOCK_UNKNOWN",false);
            check("provably unsent original with no native sale cancels locally", purchase.cancel(19,27,"90000004").state().equals("CANCELLED"));
            check("unproven native original does not cancel even without a row or flag", purchase.cancel(19,27,"90000005").state().equals("CANCEL_REQUESTED"));
            original("90000006","LOCK_PENDING",false);
            db.execute("RENAME TABLE cocoflash_jky_sale TO deliberately_unavailable_ledger");
            boolean unavailableStops=false;
            try { purchase.cancel(19,27,"90000006"); }
            catch (org.springframework.dao.DataAccessException expected) { unavailableStops=true; }
            db.execute("RENAME TABLE deliberately_unavailable_ledger TO cocoflash_jky_sale");
            check("unavailable native ledger does not mutate cancellation state", unavailableStops && orders.get(19,27,"90000006").state().equals("LOCK_PENDING"));

            String paidOriginal=PAID;
            for (var field : List.of(
                List.of("transaction_id","WRONG-REFUND-TX","aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
                List.of("amount_fen","99","100"))) {
                db.update("UPDATE cocoflash_mock_refund SET "+field.get(0)+"=? WHERE refund_no='ce45eb05f7d23ebb86da7c5d6af58210'",field.get(1));
                check("rejects cancellation refund with conflicting "+field.get(0), refundHidden(orders,desk,paidOriginal));
                db.update("UPDATE cocoflash_mock_refund SET "+field.get(0)+"=? WHERE refund_no='ce45eb05f7d23ebb86da7c5d6af58210'",field.get(2));
            }
            for (var field : List.of(
                List.of("merchant_id","WRONG-MERCHANT","LOCAL-MERCHANT"),
                List.of("app_id","WRONG-APP","LOCAL-APP"),
                List.of("currency","USD","CNY"),
                List.of("state","CLOSED","SUCCESS"),
                List.of("merchant_id","local-merchant","LOCAL-MERCHANT"),
                List.of("app_id","local-app","LOCAL-APP"),
                List.of("currency","cny","CNY"),
                List.of("state","success","SUCCESS"))) {
                db.update("UPDATE cocoflash_mock_wechat_trade SET "+field.get(0)+"=? WHERE order_no=?",field.get(1),paidOriginal);
                var memberRefundState=orders.get(19,27,paidOriginal).refundState();
                var deskRefunds=desk.read(19,paidOriginal).refunds();
                if (memberRefundState!=null || !deskRefunds.isEmpty())
                    System.out.println("RAW conflicting "+field.get(0)+"="+field.get(1)+" member="+memberRefundState+" staffRefunds="+deskRefunds.size());
                check("rejects non-exact merchant evidence "+field.get(0)+"="+field.get(1), memberRefundState==null && deskRefunds.isEmpty());
                db.update("UPDATE cocoflash_mock_wechat_trade SET "+field.get(0)+"=? WHERE order_no=?",field.get(2),paidOriginal);
            }
            db.update("UPDATE cocoflash_mock_wechat_trade SET paid_at=DATE_ADD(paid_at,INTERVAL 1 SECOND) WHERE order_no=?",paidOriginal);
            check("rejects cancellation refund when paid times disagree", refundHidden(orders,desk,paidOriginal));
            db.update("UPDATE cocoflash_mock_wechat_trade SET paid_at=DATE_SUB(paid_at,INTERVAL 1 SECOND) WHERE order_no=?",paidOriginal);
            db.update("UPDATE cocoflash_mock_refund SET purpose='cancel_full' WHERE refund_no='ce45eb05f7d23ebb86da7c5d6af58210'");
            check("rejects non-exact cancellation purpose", refundHidden(orders,desk,paidOriginal));
            db.update("UPDATE cocoflash_mock_refund SET purpose='CANCEL_FULL' WHERE refund_no='ce45eb05f7d23ebb86da7c5d6af58210'");
            db.update("UPDATE cocoflash_mock_refund SET completed_at=NULL WHERE refund_no='ce45eb05f7d23ebb86da7c5d6af58210'");
            System.out.println("RAW missing completion member="+orders.get(19,27,paidOriginal).refundState()+" staff="+desk.read(19,paidOriginal).refunds());
            check("rejects terminal cancellation refund with missing completion", refundHidden(orders,desk,paidOriginal));
            db.update("DELETE FROM cocoflash_payment_receipt WHERE order_no=?",paidOriginal);
            check("rejects cancellation refund without the purchase receipt", refundHidden(orders,desk,paidOriginal));
            checkModernFacts(orders,desk,purchase,nativePort);
            checkPayability(nativePort);
            checkCorrectionExtensions(orders,desk,purchase,nativePort);
        }
        System.out.printf("TOTAL %d/%d%n",pass,total);
        if (pass!=total) System.exit(1);
    }
    private static String merchantState(TransactionDeskService desk,String no) {
        var merchant=desk.read(19,no).merchant();
        return merchant==null ? "<none>" : merchant.state();
    }
    private static void checkModernFacts(PurchaseOrderStore orders, TransactionDeskService desk, PurchaseOrderService purchase, SupplierPort nativePort) throws Exception {
        final String n="90000007";
        original(n,"PAID_WAIT_WAREHOUSE",true);
        ledger(n,n,"WAREHOUSE_CONFIRMED","ORDER-700","ID-700","JOB-700",State.WAREHOUSE_CONFIRMED);
        seedMerchant(n,"SUCCESS",true);
        check("proven payment plus exact job preserves PAID_WAIT_WAREHOUSE on both views",
            bothStates(orders,desk,n,"PAID_WAIT_WAREHOUSE") && orders.get(19,27,n).paidAt()!=null && "SUCCESS".equals(merchantState(desk,n)) && "JOB-700".equals(desk.read(19,n).warehouseJob()));
        check("valid native payment transaction can be looked up by its exact ID by owning staff",
            desk.search(19,"TRANSACTION",merchantToken(n)).size()==1 && desk.search(20,"TRANSACTION",merchantToken(n)).isEmpty() && desk.search(19,"TRANSACTION",merchantToken(n).toUpperCase()).isEmpty());
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no=NULL WHERE source_no=?",n);
        check("paid warehouse order without job is pending handoff in both views",
            bothStates(orders,desk,n,"PAID_PENDING_HANDOFF") && desk.read(19,n).warehouseJob()==null);
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no='JOB-700' WHERE source_no=?",n);
        db.update("DELETE FROM cocoflash_payment_receipt WHERE order_no=?",n);
        check("warehouse order with job but no paid receipt stays pending payment on both views",
            bothStates(orders,desk,n,"PAYMENT_CHECK_PENDING") && orders.get(19,27,n).paidAt()==null && desk.read(19,n).warehouseJob()==null && "UNKNOWN".equals(merchantState(desk,n)));
        check("no receipt hides the staff payment transaction lookup",desk.search(19,"TRANSACTION",merchantToken(n)).isEmpty());
        db.update("DELETE FROM cocoflash_mock_wechat_trade WHERE order_no=?",n);
        seedMerchant(n,"SUCCESS",true);
        db.update("UPDATE cocoflash_payment_receipt SET observed_at=DATE_ADD(NOW(3),INTERVAL 1 DAY) WHERE order_no=?",n);
        check("future receipt yields no paid fact", bothStates(orders,desk,n,"PAYMENT_CHECK_PENDING") && "UNKNOWN".equals(merchantState(desk,n)));
        db.update("UPDATE cocoflash_payment_receipt SET observed_at=DATE_SUB(paid_at,INTERVAL 1 SECOND) WHERE order_no=?",n);
        check("receipt observed before paid yields no paid fact",bothStates(orders,desk,n,"PAYMENT_CHECK_PENDING"));
        db.update("UPDATE cocoflash_payment_receipt SET observed_at=DATE_ADD(paid_at,INTERVAL 1 SECOND) WHERE order_no=?",n);
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=DATE_ADD(paid_at,INTERVAL 1 SECOND) WHERE order_no=?",n);
        check("paid before merchant request yields no paid fact",bothStates(orders,desk,n,"PAYMENT_CHECK_PENDING"));
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=DATE_SUB(paid_at,INTERVAL 1 SECOND) WHERE order_no=?",n);
        seedRefund(n,"SUCCESS","DATE_ADD(NOW(3),INTERVAL 1 DAY)");
        check("future refund completion stays unpublished",refundHidden(orders,desk,n));
        db.update("UPDATE cocoflash_mock_refund SET state='PENDING',completed_at=NULL WHERE order_no=?",n);
        check("genuine pending refund is not lost or upgraded", "PENDING".equals(orders.get(19,27,n).refundState()) &&
              desk.read(19,n).refunds().size()==1 && "PENDING".equals(desk.read(19,n).refunds().get(0).get("state")));
        db.update("UPDATE cocoflash_mock_refund SET state='SUCCESS',completed_at=NOW(3),refund_no=REPEAT('a',32) WHERE order_no=?",n);
        check("wrong nonblank refund ID stays unpublished", refundHidden(orders,desk,n));
        db.update("DELETE FROM cocoflash_mock_refund WHERE order_no=?",n);
        seedRefund(n,"SUCCESS","NOW(3)");
        db.update("UPDATE cocoflash_purchase_order SET state='REFUNDED' WHERE order_no=?",n);
        check("successful cancellation refund with unproven stock release is not terminal",bothStates(orders,desk,n,"CANCEL_REQUESTED"));
        db.update("UPDATE cocoflash_jky_sale SET phase='RELEASED',observation_json=JSON_SET(observation_json,'$.state','RELEASED'),wms_job_no=NULL WHERE source_no=?",n);
        terminalEvidence(n,false);
        System.out.println("RAW refunded decision="+releaseDecision(n)+" trade="+db.queryForMap("SELECT state,created_at,paid_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",n)+" refund="+db.queryForMap("SELECT state,completed_at FROM cocoflash_mock_refund WHERE order_no=?",n));
        check("linked successful cancellation refund plus released sale remains refunded",bothStates(orders,desk,n,"REFUNDED"));
        db.update("UPDATE cocoflash_mock_refund SET completed_at=DATE_SUB(NOW(3),INTERVAL 1 DAY) WHERE order_no=?",n);
        check("refund completion before paid stays unpublished and nonterminal",refundHidden(orders,desk,n) && bothStates(orders,desk,n,"PAYMENT_CHECK_PENDING"));

        final String closed="90000008";
        original(closed,"CANCELLED",true);
        ledger(closed,closed,"RELEASED","ORDER-800","ID-800",null,State.RELEASED);
        db.update("UPDATE cocoflash_purchase_order SET cancel_requested=1 WHERE order_no=?",closed);
        seedMerchant(closed,"CLOSED",false);
        check("verified closed unpaid original and released sale preserve cancellation", bothStates(orders,desk,closed,"CANCELLED"));
        String closureDisplay=merchantState(desk,closed);
        System.out.println("RAW CLOSED merchant display="+closureDisplay+" orderState="+orders.get(19,27,closed).state());
        check("staff distinguishes proved merchant CLOSED from an unknown attempt", "CLOSED".equals(closureDisplay));
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=DATE_ADD(NOW(3),INTERVAL 1 DAY) WHERE order_no=?",closed);
        check("native cancellation does not trust future CLOSED request", bothStates(orders,desk,closed,"CANCEL_REQUESTED"));
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=DATE_SUB(NOW(3),INTERVAL 1 DAY) WHERE order_no=?",closed);
        db.update("INSERT INTO cocoflash_payment_receipt VALUES (?,?,100,NOW(3),NOW(3))",closed,merchantToken(closed));
        check("CLOSED with a contradictory receipt remains nonterminal",bothStates(orders,desk,closed,"CANCEL_REQUESTED"));

        final String partial="90000009";
        original(partial,"LOCK_PENDING",true);
        db.update("UPDATE cocoflash_purchase_order SET snapshot_json=JSON_SET(snapshot_json,'$.boxes',2,'$.goodsFen',200,'$.totalFen',200,'$.lines[0].boxes',2,'$.lines[0].lineFen',200) WHERE order_no=?",partial);
        db.update("UPDATE cocoflash_purchase_order_line SET line_json=JSON_SET(line_json,'$.boxes',2,'$.lineFen',200) WHERE order_no=?",partial); syncQuote(partial);
        ledger(partial,partial,"HELD_OR_PARTIAL","ORDER-900","ID-900",null,State.PARTIAL);
        activeEvidence(partial,true);
        check("partial exact original remains visible with no job and no ability to pay", "PARTIAL".equals(desk.read(19,partial).supplier().state()) &&
              desk.read(19,partial).warehouseJob()==null && !orders.get(19,27,partial).canPay());
        db.update("UPDATE cocoflash_purchase_order SET state='WAIT_PAY',payment_deadline=DATE_ADD(NOW(3),INTERVAL 10 MINUTE) WHERE order_no=?",partial);
        var badWait=orders.get(19,27,partial);
        System.out.println("RAW PARTIAL WAIT_PAY canPay="+badWait.canPay()+" state="+badWait.state()+" staffSale="+desk.read(19,partial).supplier().state());
        check("partial native supplier cannot authorize a payable buyer view even if cached WAIT_PAY", !badWait.canPay());
        db.update("UPDATE cocoflash_jky_sale SET phase='HELD',held_observed_at=NOW(3),partial_observation_json=NULL,observation_json=JSON_REMOVE(JSON_SET(observation_json,'$.state','HELD'),'$.deltas') WHERE source_no=?",partial);
        seedMerchant(partial,"SUCCESS",true);
        check("a verified successful purchase cannot advertise another payment", !orders.get(19,27,partial).canPay());
        db.update("UPDATE cocoflash_purchase_order_line SET line_json=JSON_SET(line_json,'$.erpSkuId','FOREIGN-SKU') WHERE order_no=?",partial);
        String staffConflict;
        try { staffConflict=desk.read(19,partial).originalRead(); } catch (IllegalStateException e) { staffConflict="throws:"+e.getMessage(); }
        System.out.println("RAW inconsistent staff purchase="+staffConflict);
        check("staff explicitly represents inconsistent original line instead of throwing", staffConflict.equals("INCONSISTENT_LINES") || staffConflict.equals("INCOMPLETE_LINES"));
        boolean deskPageReadable;
        try { deskPageReadable=desk.page(19,1,50).items().stream().anyMatch(item->item.orderNo().equals(n)); }
        catch (IllegalStateException e) { deskPageReadable=false; }
        check("a different malformed order does not make the whole staff page fail",deskPageReadable);
        db.update("DELETE FROM cocoflash_purchase_order_line WHERE order_no=?",partial);
        check("missing original line invalidates supplier and merchant proof on staff", desk.read(19,partial).state().equals("HISTORIC_REVIEW") &&
              desk.read(19,partial).supplier()==null && !"SUCCESS".equals(merchantState(desk,partial)));

        check("native read-only supplier blocks direct create/release/read", blocked(()->nativePort.createOrRead(n,QUOTE,List.of())) &&
              blocked(()->nativePort.release(n)) && blocked(()->nativePort.read(n)));
        check("native retains auth on wrong member and tenant", invisible(()->orders.get(19,28,n))&&invisible(()->desk.read(20,n)));
        check("exact native profile registers exactly one read-only supplier", beanCount(true,true,true,"jackyun-test-store",true)==1);
        db.update("DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",partial);
    }
    private static void checkPayability(SupplierPort nativePort) throws Exception {
        final String qualified="90000010";
        final String subject="1234567890abcdef1234567890abcdef";
        var buyers=new co.yixiang.yshop.module.member.service.cocoflash.BuyerQualificationService(db);
        var orderStore=new PurchaseOrderStore(db,null,JSON,buyers,nativePort);
        var desk=new TransactionDeskService(db,orderStore,nativePort,new ShipmentReadback(db,orderStore,JSON,nativePort),JSON,"");
        original(qualified,"WAIT_PAY",true);
        db.update("UPDATE cocoflash_purchase_order SET snapshot_json=JSON_SET(snapshot_json,'$.role','STORE','$.subjectId',?),payment_deadline=DATE_ADD(NOW(3),INTERVAL 10 MINUTE) WHERE order_no=?",subject,qualified);
        syncQuote(qualified);
        db.update("INSERT INTO cocoflash_buyer_subject(id,tenant_id,member_id,business_key,business_name,business_name_key,buyer_role,state,valid_until,created_at,updated_at) VALUES (?,19,27,'FIXTURE','Synthetic store','Synthetic store','STORE','ACTIVE',DATE_ADD(CURDATE(),INTERVAL 1 DAY),NOW(3),NOW(3))",subject);
        db.update("INSERT INTO cocoflash_buyer_application(id,tenant_id,member_id,version,buyer_role,business_key,business_name,contact_name,contact_phone,business_scope,state,reason,subject_id,created_at,updated_at) VALUES ('fixed-application',19,27,1,'STORE','FIXTURE','Synthetic store','Synthetic','000','Synthetic','APPROVED','',?,NOW(3),NOW(3))",subject);
        ledger(qualified,qualified,"HELD","ORDER-1000","ID-1000",null,State.HELD);
        activeEvidence(qualified,false);
        check("currently approved same store can pay for exact fully-held unattempted original", orderStore.get(19,27,qualified).canPay() && "WAIT_PAY".equals(desk.read(19,qualified).state()));
        seedMerchant(qualified,"UNPAID",false);
        check("exact UNPAID request on fully held original remains payable",orderStore.get(19,27,qualified).canPay());
        db.update("UPDATE cocoflash_mock_wechat_trade SET amount_fen=99 WHERE order_no=?",qualified);
        check("wrong-price UNPAID request cannot advertise payment",!orderStore.get(19,27,qualified).canPay());
        db.update("UPDATE cocoflash_mock_wechat_trade SET amount_fen=100,state='CLOSED' WHERE order_no=?",qualified);
        check("closed request cannot advertise payment",!orderStore.get(19,27,qualified).canPay());
        db.update("DELETE FROM cocoflash_mock_wechat_trade WHERE order_no=?",qualified);
        db.update("INSERT INTO cocoflash_payment_receipt VALUES (?,?,100,NOW(3),NOW(3))",qualified,merchantToken(qualified));
        check("a receipt-only attempted payment cannot advertise payment",!orderStore.get(19,27,qualified).canPay());
        check("receipt-only attempt is distinguishable from no merchant attempt in staff response",desk.read(19,qualified).merchant()!=null || !"READ".equals(desk.read(19,qualified).merchantRead()));
        db.update("DELETE FROM cocoflash_payment_receipt WHERE order_no=?",qualified);
        db.update("UPDATE cocoflash_purchase_order SET payment_deadline=DATE_SUB(NOW(3),INTERVAL 1 MINUTE) WHERE order_no=?",qualified);
        check("expired deadline prevents payment",!orderStore.get(19,27,qualified).canPay());
        db.update("UPDATE cocoflash_purchase_order SET payment_deadline=DATE_ADD(NOW(3),INTERVAL 10 MINUTE) WHERE order_no=?",qualified);
        db.update("UPDATE cocoflash_buyer_subject SET valid_until=DATE_SUB(CURDATE(),INTERVAL 1 DAY) WHERE id=?",subject);
        check("actual expired store qualification disables payment for original",!orderStore.get(19,27,qualified).canPay());
        db.update("UPDATE cocoflash_buyer_subject SET valid_until=DATE_ADD(CURDATE(),INTERVAL 1 DAY) WHERE id=?",subject);
        db.update("UPDATE cocoflash_purchase_order SET snapshot_json=JSON_SET(snapshot_json,'$.subjectId','WRONG-SUBJECT') WHERE order_no=?",qualified);
        syncQuote(qualified);
        check("an approved store cannot use another subject's quote",!orderStore.get(19,27,qualified).canPay());
        db.update("UPDATE cocoflash_purchase_order SET snapshot_json=JSON_SET(snapshot_json,'$.subjectId',?) WHERE order_no=?",subject,qualified);
        syncQuote(qualified);
        db.update("UPDATE cocoflash_jky_sale SET phase='WAREHOUSE_CONFIRMED', observation_json=JSON_SET(observation_json,'$.state','WAREHOUSE_CONFIRMED'),wms_job_no='bad job with spaces' WHERE source_no=?",qualified);
        var implausibleJob=desk.read(19,qualified).warehouseJob();
        System.out.println("RAW malformed job projection="+implausibleJob);
        check("impossible job identifier is not an accepted handoff",implausibleJob==null && orderStore.get(19,27,qualified).handoffNo()==null);
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no='JOB-1000' WHERE source_no=?",qualified);
        db.update("UPDATE cocoflash_purchase_order SET snapshot_json=JSON_SET(snapshot_json,'$.lines[0].erpInstance','FOREIGN-COMPANY') WHERE order_no=?",qualified);
        db.update("UPDATE cocoflash_purchase_order_line SET line_json=JSON_SET(line_json,'$.erpInstance','FOREIGN-COMPANY') WHERE order_no=?",qualified);
        syncQuote(qualified);
        var foreignCompany=desk.read(19,qualified);
        System.out.println("RAW matching foreign-company SKU="+foreignCompany.lines().get(0).erpSkuId()+" handoff="+foreignCompany.warehouseJob());
        check("matching SKU under foreign ERP instance is no proof of native job",foreignCompany.warehouseJob()==null && foreignCompany.supplier()==null && orderStore.get(19,27,qualified).handoffNo()==null);
        db.update("DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",qualified);
    }
    private static void checkCorrectionExtensions(PurchaseOrderStore orders,TransactionDeskService desk,PurchaseOrderService purchase,SupplierPort port) throws Exception {
        int before=db.queryForObject("SELECT COUNT(*) FROM cocoflash_purchase_order",Integer.class);
        int beforeIntents=db.queryForObject("SELECT COUNT(*) FROM cocoflash_order_intent",Integer.class);
        var blockedSubmit = purchase.submit(19,27,new PurchaseOrderService.SubmitRequest(quoteId(PAID),"native-test-key",true,"fixture-v1"));
        System.out.println("RAW native submit code="+((Map<?,?>)blockedSubmit).get("code")+" orders="+before);
        check("paused native submit returns explicit actionable refusal", blockedSubmit instanceof Map<?,?> result &&
            "NATIVE_ORDER_UNAVAILABLE".equals(result.get("code")) && Boolean.FALSE.equals(result.get("orderCreated")) &&
            result.get("message") instanceof String m && !m.isBlank());
        check("paused native submit creates neither purchase nor intent",before==db.queryForObject("SELECT COUNT(*) FROM cocoflash_purchase_order",Integer.class) &&
              beforeIntents==db.queryForObject("SELECT COUNT(*) FROM cocoflash_order_intent",Integer.class));

        final String aborted="90000011";
        original(aborted,"CANCELLED",true);
        ledger(aborted,aborted,"ABANDONED",null,null,null,null);
        check("abandoned original without persisted cancellation does not close",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));
        db.update("UPDATE cocoflash_purchase_order SET cancel_requested=1 WHERE order_no=?",aborted);
        check("proved predispatch abandoned cancellation closes without synthetic sale, handoff or release",
              bothStates(orders,desk,aborted,"CANCELLED") && desk.read(19,aborted).supplier()==null && desk.read(19,aborted).warehouseJob()==null &&
              orders.get(19,27,aborted).inventoryReleaseState()==null);
        db.update("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token) VALUES (?,'CREATE','tester',?)",aborted,lineId(aborted));
        check("abandoned with a CREATE command stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));
        db.update("DELETE FROM cocoflash_jky_sale_command WHERE source_no=?",aborted);
        db.update("INSERT INTO cocoflash_jky_sale_sku_guard VALUES (?,?)",SKU,aborted);
        check("abandoned with unresolved SKU guard stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));
        db.update("DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",aborted);
        db.update("UPDATE cocoflash_jky_sale SET preflight_owner=? WHERE source_no=?",lineId(aborted),aborted);
        check("abandoned with continuing preflight owner stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));
        db.update("UPDATE cocoflash_jky_sale SET preflight_owner=NULL,active_action='CREATE' WHERE source_no=?",aborted);
        check("abandoned with active action stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));
        db.update("UPDATE cocoflash_jky_sale SET active_action=NULL,wms_job_no='GHOST-JOB' WHERE source_no=?",aborted);
        check("abandoned mixed with a ghost job stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED") && desk.read(19,aborted).warehouseJob()==null);
        db.update("UPDATE cocoflash_jky_sale SET wms_job_no=NULL,order_json=JSON_SET(order_json,'$.source','90009998') WHERE source_no=?",aborted);
        check("abandoned with another serialized original stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));
        db.update("UPDATE cocoflash_jky_sale SET order_json=JSON_SET(order_json,'$.source',?) WHERE source_no=?",aborted,aborted);
        seedMerchant(aborted,"UNPAID",false);
        check("abandoned with an exact merchant attempt stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));
        db.update("DELETE FROM cocoflash_mock_wechat_trade WHERE order_no=?",aborted);
        db.update("UPDATE cocoflash_purchase_order SET payment_deadline=DATE_ADD(NOW(3),INTERVAL 1 MINUTE) WHERE order_no=?",aborted);
        check("abandoned with an established payment deadline stays unverified",bothStates(orders,desk,aborted,"CANCEL_REQUESTED"));

        final String payable="90000012";
        original(payable,"WAIT_PAY",true);
        ledger(payable,payable,"HELD","ORDER-1200","ID-1200",null,State.HELD);
        db.update("UPDATE cocoflash_purchase_order SET payment_deadline=DATE_ADD(NOW(3),INTERVAL 5 MINUTE) WHERE order_no=?",payable);
        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=(SELECT DATE_SUB(payment_deadline,INTERVAL 15 MINUTE) FROM cocoflash_purchase_order WHERE order_no=?) WHERE source_no=?",payable,payable);
        activeEvidence(payable,false);
        var buyers=new co.yixiang.yshop.module.member.service.cocoflash.BuyerQualificationService(db);
        var qualifiedView = new PurchaseOrderStore(db,null,JSON,buyers,port);
        var staff = new TransactionDeskService(db,qualifiedView,port,new ShipmentReadback(db,qualifiedView,JSON,port),JSON,"");
        db.update("DELETE FROM cocoflash_buyer_subject WHERE tenant_id=19 AND member_id=27");
        check("valid retail owner with complete bound HELD purchase can prepare first payment",qualifiedView.get(19,27,payable).canPay());
        db.update("UPDATE yshop_user SET status=1 WHERE id=27");
        check("disabled member cannot be shown a pay action",!qualifiedView.get(19,27,payable).canPay());
        db.update("UPDATE yshop_user SET status=0,deleted=1 WHERE id=27");
        check("deleted member cannot be shown a pay action",!qualifiedView.get(19,27,payable).canPay());
        db.update("UPDATE yshop_user SET deleted=0,tenant_id=20 WHERE id=27");
        check("member from another tenant cannot be shown a pay action",!qualifiedView.get(19,27,payable).canPay());
        db.update("UPDATE yshop_user SET tenant_id=19 WHERE id=27");
        db.update("UPDATE cocoflash_purchase_order SET cancel_requested=1 WHERE order_no=?",payable);
        check("persisted cancellation excludes payable view even with held order",!qualifiedView.get(19,27,payable).canPay());
        db.update("UPDATE cocoflash_purchase_order SET cancel_requested=0 WHERE order_no=?",payable);
        db.update("UPDATE cocoflash_quote_order_binding SET order_no=? WHERE quote_id=?",aborted,quoteId(payable));
        check("wrong quote binding projects safe member review and exact staff mall lookup",
              "HISTORIC_REVIEW".equals(qualifiedView.get(19,27,payable).state()) && !qualifiedView.get(19,27,payable).canPay() &&
              staff.search(19,"MALL",payable).size()==1 && staff.read(19,payable).supplier()==null);
        db.update("UPDATE cocoflash_quote_order_binding SET order_no=? WHERE quote_id=?",payable,quoteId(payable));
        db.update("UPDATE cocoflash_checkout_quote SET snapshot_json=JSON_SET(snapshot_json,'$.goodsFen',99) WHERE id=?",quoteId(payable));
        check("quote snapshot differs from stored original and cannot advertise payment",!qualifiedView.get(19,27,payable).canPay() && staff.read(19,payable).supplier()==null);
        syncQuote(payable);
        db.update("UPDATE cocoflash_purchase_order_line SET sku_id=2 WHERE order_no=?",payable);
        check("stored numeric SKU disagreeing with line JSON removes payment and supplier evidence",!qualifiedView.get(19,27,payable).canPay() &&
              staff.read(19,payable).supplier()==null && "HISTORIC_REVIEW".equals(staff.read(19,payable).state()));
        db.update("UPDATE cocoflash_purchase_order_line SET sku_id=1 WHERE order_no=?",payable);
        db.update("UPDATE cocoflash_jky_sale SET order_json=JSON_SET(order_json,'$.buyerAccount','FOREIGN-ISSUER') WHERE source_no=?",payable);
        check("different upstream fixed issuer is no held original",!qualifiedView.get(19,27,payable).canPay() && staff.read(19,payable).supplier()==null);
        db.update("UPDATE cocoflash_jky_sale SET order_json=JSON_SET(order_json,'$.buyerAccount',?) WHERE source_no=?","CFTEST-"+payable,payable);
        seedMerchant(payable,"UNPAID",false);
        check("identical valid unpaid request permits repeated preparation and is known to staff",qualifiedView.get(19,27,payable).canPay() && "UNPAID".equals(merchantState(staff,payable)));
        db.update("UPDATE cocoflash_mock_wechat_trade SET created_at=DATE_ADD(NOW(3),INTERVAL 1 DAY) WHERE order_no=?",payable);
        check("future unpaid request is unclear and cannot permit retry",!qualifiedView.get(19,27,payable).canPay() && "UNKNOWN".equals(merchantState(staff,payable)));
        db.update("DELETE FROM cocoflash_mock_wechat_trade WHERE order_no=?",payable);

        final String badJob="90000013";
        original(badJob,"PAID_WAIT_WAREHOUSE",true);
        ledger(badJob,badJob,"WAREHOUSE_CONFIRMED","ORDER-1300","ID-1300","_WRONG-PREFIX",State.WAREHOUSE_CONFIRMED);
        seedMerchant(badJob,"SUCCESS",true);
        var exposedJob=staff.read(19,badJob);
        System.out.println("RAW stored job starts with underscore state="+exposedJob.state()+" job="+exposedJob.warehouseJob());
        check("job refused by ledger writer because first character is not alphanumeric stays unconfirmed",
              bothStates(qualifiedView,staff,badJob,"PAID_PENDING_HANDOFF") && exposedJob.warehouseJob()==null);
        db.update("UPDATE cocoflash_jky_sale SET phase='SUBMITTED',wms_job_no=NULL,wms_observed_at=NULL,observation_json=JSON_SET(observation_json,'$.state','SUBMITTED') WHERE source_no=?",badJob);
        db.update("DELETE FROM cocoflash_jky_wms_receipt WHERE source_no=?",badJob);
        db.update("DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",payable);
        db.update("INSERT INTO cocoflash_jky_sale_sku_guard VALUES (?,?)",SKU,badJob);
        db.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",badJob);
        var acceptedLedger = new co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger(db.getDataSource());
        var authorizer=new JackyunPurchaseAuthorizer(19,27,"worker",JSON);
        var getTicket=acceptedLedger.getClass().getDeclaredMethod("warehouseTicket",String.class,String.class,co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.Authorizer.class);
        getTicket.setAccessible(true); var ticket=getTicket.invoke(acceptedLedger,badJob,"worker",authorizer);
        if(ticket==null) throw new AssertionError("writer-compatible submitted fixture required");
        var proveJob=acceptedLedger.getClass().getDeclaredMethod("warehouseConfirmed",ticket.getClass(),JackyunSaleClient.WarehouseEvidence.class,String.class,co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.Authorizer.class);
        proveJob.setAccessible(true);
        var observedJob = new JackyunSaleClient.Result(State.WAREHOUSE_CONFIRMED,"ORDER-1300","ID-1300","fixture");
        boolean rejectsBadPrefix = false;
        try { proveJob.invoke(acceptedLedger,ticket,new JackyunSaleClient.WarehouseEvidence(observedJob,"_WRONG-PREFIX"),"worker",authorizer); }
        catch (java.lang.reflect.InvocationTargetException e) { rejectsBadPrefix="WAREHOUSE_EVIDENCE_INVALID".equals(e.getCause().getMessage()); }
        check("same paid original's ledger writer rejects exact malformed persisted job token",rejectsBadPrefix &&
            "SUBMITTED".equals(acceptedLedger.find(badJob).phase()) && acceptedLedger.find(badJob).wmsJobNo()==null);
        proveJob.invoke(acceptedLedger,ticket,new JackyunSaleClient.WarehouseEvidence(observedJob,"LEGAL-JOB"),"worker",authorizer);
        db.update("UPDATE cocoflash_purchase_order SET state='PAID_WAIT_WAREHOUSE' WHERE order_no=?",badJob);
        db.update("INSERT INTO cocoflash_jky_sale_sku_guard VALUES (?,?)",SKU,payable);
        check("job with existing writer's valid format remains accepted",bothStates(qualifiedView,staff,badJob,"PAID_WAIT_WAREHOUSE") && "LEGAL-JOB".equals(staff.read(19,badJob).warehouseJob()));

        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=NULL WHERE source_no=?",payable);
        check("missing held observation closes payment",!qualifiedView.get(19,27,payable).canPay());
        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=NOW(3)+INTERVAL 1 DAY WHERE source_no=?",payable);
        check("future held observation closes payment",!qualifiedView.get(19,27,payable).canPay());
        db.update("UPDATE cocoflash_jky_sale SET held_observed_at=(SELECT DATE_SUB(payment_deadline,INTERVAL 15 MINUTE) FROM cocoflash_purchase_order WHERE order_no=?) WHERE source_no=?",payable,payable);
        check("repaired held observation restores payment",qualifiedView.get(19,27,payable).canPay());
        var actualWmsTime=db.queryForObject("SELECT observed_at FROM cocoflash_jky_wms_receipt WHERE source_no=?",java.sql.Timestamp.class,badJob);
        db.update("UPDATE cocoflash_jky_sale SET wms_observed_at=NULL WHERE source_no=?",badJob);
        check("missing warehouse observation suppresses job",!"PAID_WAIT_WAREHOUSE".equals(qualifiedView.get(19,27,badJob).state()));
        db.update("UPDATE cocoflash_jky_sale SET wms_observed_at=NOW(3)+INTERVAL 1 DAY WHERE source_no=?",badJob);
        check("future warehouse observation suppresses job",!"PAID_WAIT_WAREHOUSE".equals(qualifiedView.get(19,27,badJob).state()));
        db.update("UPDATE cocoflash_jky_sale SET wms_observed_at=DATE_SUB(held_observed_at,INTERVAL 1 SECOND) WHERE source_no=?",badJob);
        check("warehouse before held observation suppresses job",!"PAID_WAIT_WAREHOUSE".equals(qualifiedView.get(19,27,badJob).state()));
        db.update("UPDATE cocoflash_jky_sale SET wms_observed_at=? WHERE source_no=?",actualWmsTime,badJob);
        check("repaired warehouse time restores job","PAID_WAIT_WAREHOUSE".equals(qualifiedView.get(19,27,badJob).state()));
        db.update("UPDATE cocoflash_purchase_order SET shortages_json=JSON_OBJECT('wrong','shape') WHERE order_no=?",payable);
        boolean memberInspectsMalformed, staffListSurvives;
        String memberReport=null,staffReport=null;
        try { memberInspectsMalformed=!qualifiedView.get(19,27,payable).canPay(); } catch(IllegalStateException bad) { memberInspectsMalformed=false; memberReport=bad.getMessage(); }
        try { staffListSurvives=staff.page(19,1,50).items().stream().anyMatch(row->row.orderNo().equals(badJob)); }
        catch(IllegalStateException bad) { staffListSurvives=false; staffReport=bad.getMessage(); }
        System.out.println("RAW malformed shortage member="+memberReport+" staffPage="+staffReport);
        check("malformed shortage metadata remains inspectable in native order",memberInspectsMalformed);
        check("malformed shortage metadata cannot break staff page for another order",staffListSurvives);
    }
    private static boolean releaseDecision(String no) throws Exception {
        var sale=new co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger(db.getDataSource()).find(no).order();
        var auth=new JackyunPurchaseAuthorizer(19,27,"worker",JSON);
        var method=JackyunPurchaseAuthorizer.class.getDeclaredMethod("authorizeRead",java.sql.Connection.class,co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.Purpose.class,JackyunSaleClient.Order.class,String.class);
        method.setAccessible(true); try(var c=db.getDataSource().getConnection()) { return (boolean)method.invoke(auth,c,co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.Purpose.PROJECT_RELEASE,sale,"worker"); }
    }
    private static boolean bothStates(PurchaseOrderStore orders,TransactionDeskService desk,String source,String wanted) {
        return wanted.equals(orders.get(19,27,source).state()) && wanted.equals(desk.read(19,source).state());
    }
    private static boolean invisible(Runnable call) {
        try { call.run(); return false; } catch (IllegalArgumentException e) { return true; }
    }
    private static String merchantToken(String order) { return "a".repeat(32-order.length())+order; }
    private static void seedMerchant(String order,String state,boolean paid) {
        db.update("INSERT INTO cocoflash_mock_wechat_trade VALUES (?,?, 'LOCAL-MERCHANT','LOCAL-APP','CNY',100,?,?,IF(?,DATE_SUB(NOW(3),INTERVAL 12 SECOND),NULL),DATE_SUB(NOW(3),INTERVAL 20 SECOND))",
              order,"b".repeat(32-order.length())+order,state,paid?merchantToken(order):null,paid);
        if(paid) {
            db.update("UPDATE cocoflash_mock_wechat_trade t JOIN cocoflash_jky_sale s ON s.source_no=t.order_no SET t.paid_at=DATE_ADD(s.held_observed_at,INTERVAL 1 SECOND),t.created_at=s.held_observed_at WHERE t.order_no=? AND s.phase='WAREHOUSE_CONFIRMED'",order);
            db.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,DATE_ADD(paid_at,INTERVAL 1 SECOND) FROM cocoflash_mock_wechat_trade WHERE order_no=?",order);
        }
    }
    private static void seedRefund(String order,String state,String completed) {
        String id=UUID.nameUUIDFromBytes(("CANCEL_FULL:"+order).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-","");
        db.update("INSERT INTO cocoflash_mock_refund VALUES (?,?,'CANCEL_FULL',?,100,?,"+completed+")",id,order,merchantToken(order),state);
    }
    private static boolean refundHidden(PurchaseOrderStore orders, TransactionDeskService desk, String original) {
        return orders.get(19,27,original).refundState()==null && desk.read(19,original).refunds().isEmpty();
    }
    private static int beanCount(boolean profile, boolean order, boolean catalog, String source) {
        return beanCount(profile,order,catalog,source,false);
    }
    private static int beanCount(boolean profile, boolean order, boolean catalog, String source, boolean nativeProfile) {
        try (var context = new AnnotationConfigApplicationContext()) {
            if (profile) context.getEnvironment().addActiveProfile("cocoflash-order-mock");
            if (nativeProfile) context.getEnvironment().addActiveProfile("jackyun-test-store");
            Map<String,Object> props=new HashMap<>(Map.of(
                "cocoflash.order.mock.enabled", Boolean.toString(order),
                "cocoflash.catalog.enabled", Boolean.toString(catalog)));
            if (source!=null) props.put("cocoflash.catalog.source",source);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated-profile-probe",props));
            context.registerBean(JdbcTemplate.class, ()->db);
            context.registerBean(ObjectMapper.class, ()->JSON);
            context.register(LocalErpSimulator.class, NativeReadOnlySupplier.class);
            try { context.refresh(); }
            catch (org.springframework.beans.factory.BeanCreationException e) {
                if (e.getMostSpecificCause().getMessage().contains("requires the synthetic source")) return -1;
                throw e;
            }
            return context.getBeansOfType(SupplierPort.class).size();
        }
    }
    private static boolean checkBadSource() throws Exception {
        try { new LocalErpSimulator(db,JSON,"jackyun", "does-not-exist","").initialize(); return false; }
        catch (IllegalStateException expected) { return expected.getMessage().contains("requires the synthetic source"); }
    }
}
