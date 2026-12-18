package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import javax.sql.DataSource;
import co.yixiang.yshop.module.order.service.cocoflash.JackyunSupplierProjection;
import java.sql.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient.*;
import static co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClientTest.*;

public class JackyunLedgerTest {
    static final class DS implements DataSource {
        public Connection getConnection() throws SQLException { return DriverManager.getConnection(System.getenv("LEDGER_TEST_URL"),System.getenv("LEDGER_TEST_USER"),System.getenv("LEDGER_TEST_PASSWORD")); }
        public Connection getConnection(String u,String p) throws SQLException { throw new SQLException("not supported"); }
        public PrintWriter getLogWriter() { return null; } public void setLogWriter(PrintWriter w) {} public void setLoginTimeout(int s) {} public int getLoginTimeout(){return 0;}
        public Logger getParentLogger(){return Logger.getGlobal();} public <T>T unwrap(Class<T> c) throws SQLException {throw new SQLException();} public boolean isWrapperFor(Class<?> c){return false;}
    }
    static final class Wire implements JackyunTradeService.Transport {
        final Mock mock=new Mock(); int writes;
        public JsonNode call(String m,ObjectNode b) throws IOException { return mock.call(m,b); }
        public JsonNode authorizedCall(String m,ObjectNode b,String source,String trade) throws IOException { writes++; check(source.equals(SOURCE),"wire source"); return mock.call(m,b); }
    }
    static void fail(Checked c) throws Exception { try { c.run(); throw new AssertionError("expected failure"); } catch(IOException expected) {} }
    static void clear(DS ds) throws SQLException {
        try (Connection c=ds.getConnection(); Statement st=c.createStatement()) {
            st.executeUpdate("DELETE FROM cocoflash_jky_wms_receipt"); st.executeUpdate("DELETE FROM cocoflash_jky_sale_command"); st.executeUpdate("DELETE FROM cocoflash_jky_sale_sku_guard"); st.executeUpdate("DELETE FROM cocoflash_jky_sale");
        }
    }
    static Order order(String source, long quantity) {
        Line line=new Line(ITEM2.sourceLine(),ITEM2.goodsId(),ITEM2.skuId(),ITEM2.goodsNo(),ITEM2.barcode(),ITEM2.specName(),ITEM2.unit(),quantity,ITEM2.unitFen());
        return new Order(source,SHOP,"可可闪电0002流程联调",WH,"buyer","buyer","receiver","test","test",6,100,List.of(line));
    }
    public static void main(String[] args) throws Exception {
        DS ds=new DS(); String ddl=Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/022_jackyun_sale_ledger.sql"));
        try(Connection c=ds.getConnection(); Statement st=c.createStatement()) { for(int i=0;i<2;i++) for(String sql:ddl.split(";")) if(!sql.isBlank()) st.execute(sql); }
        try(Connection c=ds.getConnection(); Statement st=c.createStatement()) { for(int i=0;i<2;i++) for(String sql:Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/024_jackyun_sale_times.sql")).split(";")) if(!sql.isBlank()) st.execute(sql); for(int i=0;i<2;i++) for(String sql:Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/026_jackyun_wms_receipt.sql")).split(";")) if(!sql.isBlank()) st.execute(sql); }
        JackyunOrderLedger ledger=new JackyunOrderLedger(ds); clear(ds); Wire w=new Wire();
        JackyunOrderLedger.Authorizer allow=(connection,purpose,order,actorId) -> { check(!connection.getAutoCommit(),"authorization transaction"); return true; };
        JackyunTradeService service=new JackyunTradeService(ledger,w,DICT,"operator-1",allow);
        Order bag=new Order(SOURCE,SHOP,"可可闪电0002流程联调",WH,"CFTEST-"+SOURCE,"内部测试","内部样品勿承运","00000000000","内部测试地址，禁止配送",6,100,List.of(ITEM2));
        w.mock.order=bag;
        w.mock.lostCreate=true;
        check(service.create(bag,"synthetic-isolated").outcome()==JackyunTradeService.Outcome.RECONCILED,"lost create readback");
        check(w.writes==1 && ledger.find(SOURCE).phase().equals("HELD"),"one durable create");
        fail(() -> service.create(bag,"synthetic-isolated"));
        check(w.writes==1,"duplicate no dispatch");
        w.mock.lostAudit=true;
        check(service.act(SOURCE,Action.AUDIT).outcome()==JackyunTradeService.Outcome.RECONCILED,"audit readback");
        w.mock.lostReaudit=true;
        check(service.act(SOURCE,Action.REAUDIT).outcome()==JackyunTradeService.Outcome.RECONCILED,"reaudit readback");
        check(service.confirmWarehouse(SOURCE).outcome()==JackyunTradeService.Outcome.UNKNOWN,"missing purchase authority blocks wms");
        clear(ds);
        Wire shortage=new Wire(); Order tooMany=order(SOURCE,5); shortage.mock.order=tooMany;
        JackyunTradeService shortService=new JackyunTradeService(ledger,shortage,DICT,"operator-1",allow);
        check(shortService.create(tooMany,"synthetic-isolated").outcome()==JackyunTradeService.Outcome.SHORTAGE,"shortage classified");
        check(ledger.find(SOURCE).phase().equals("ABANDONED") && shortage.writes==0,"shortage released without dispatch");
        Order other=order("1234567890123456788",1); String owner=ledger.prepare(other,"synthetic-isolated");
        check(owner!=null,"same sku usable after shortage");
        clear(ds);
        Wire existing=new Wire(); existing.mock.order=tooMany; existing.mock.exists=true;
        JackyunTradeService uncertain=new JackyunTradeService(ledger,existing,DICT,"operator-1",allow);
        JackyunTradeService.Response unresolved=uncertain.create(tooMany,"synthetic-isolated");
        check(unresolved.outcome()==JackyunTradeService.Outcome.UNKNOWN && "SOURCE_ABSENCE_UNPROVEN".equals(unresolved.diagnostic()),"existing original shortage must remain unknown");
        check(!ledger.find(SOURCE).phase().equals("ABANDONED") && existing.writes==0,"existing original retains guard");
        fail(() -> ledger.prepare(other,"synthetic-isolated"));
        clear(ds);
        Order first=order("1234567890123456787",1), second=order("1234567890123456786",1);
        CountDownLatch start=new CountDownLatch(1); AtomicInteger acquired=new AtomicInteger();
        ExecutorService pool=Executors.newFixedThreadPool(2); List<Future<?>> futures=new ArrayList<>();
        for(Order o:List.of(first,second)) futures.add(pool.submit(() -> { try { start.await(); ledger.prepare(o,"synthetic-isolated"); acquired.incrementAndGet(); } catch(Exception ignored) {} }));
        start.countDown(); for(Future<?> f:futures) f.get(); pool.shutdown(); check(acquired.get()==1,"exclusive concurrent sku guard");
        clear(ds);
        Wire lost=new Wire(); lost.mock.order=bag; lost.mock.lostBeforeCreate=true;
        JackyunTradeService lostService=new JackyunTradeService(ledger,lost,DICT,"operator-1",allow);
        check(lostService.create(bag,"synthetic-isolated").outcome()==JackyunTradeService.Outcome.UNKNOWN,"lost before result unknown");
        check(ledger.find(SOURCE).phase().equals("RECONCILE"),"uncertainty persisted");
        fail(() -> lostService.create(bag,"synthetic-isolated"));
        check(lostService.reconcile(SOURCE).outcome()==JackyunTradeService.Outcome.UNKNOWN && lost.writes==1,"absent cannot redispatch");
        clear(ds);
        String recoveryOwner=ledger.prepare(bag,"synthetic-isolated");
        List<Stock> stocks=List.of(new Stock(ITEM2.skuId(),"259420",4,4,0));
        ledger.baseline(SOURCE,recoveryOwner,stocks);
        check(ledger.claim(Action.CREATE,bag,stocks,null,null,recoveryOwner,"operator-1",allow),"durable claim");
        try(Connection c=ds.getConnection(); PreparedStatement p=c.prepareStatement("INSERT INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token) VALUES (?,?,?,?)")) {
            p.setString(1,SOURCE); p.setString(2,"CREATE"); p.setString(3,"operator-1"); p.setString(4,"00000000000000000000000000000000");
            try { p.executeUpdate(); throw new AssertionError("duplicate SQL command accepted"); } catch(SQLIntegrityConstraintViolationException expected) { }
        }
        JackyunOrderLedger.Authorizer deny=(connection,purpose,order,actorId) -> false;
        fail(() -> ledger.recoverInterrupted(SOURCE,"operator-1",deny));
        ledger.recoverInterrupted(SOURCE,"operator-1",allow);
        check(ledger.find(SOURCE).phase().equals("RECONCILE"),"crashed dispatch recovered without retry");
        fail(() -> ledger.claim(Action.CREATE,bag,stocks,null,null,recoveryOwner,"operator-1",allow));
        clear(ds);
        Wire cancel=new Wire(); cancel.mock.order=bag;
        JackyunTradeService cancelService=new JackyunTradeService(ledger,cancel,DICT,"operator-1",allow);
        check(cancelService.create(bag,"synthetic-isolated").outcome()==JackyunTradeService.Outcome.RECONCILED,"cancel setup");
        cancel.mock.lostCancel=true;
        check(cancelService.act(SOURCE,Action.CANCEL).outcome()==JackyunTradeService.Outcome.RECONCILED,"cancel lost reply readback");
        check(ledger.find(SOURCE).phase().equals("RELEASED"),"cancel release state");
        clear(ds);
        Wire rejected=new Wire(); rejected.mock.order=bag;
        JackyunTradeService rejectService=new JackyunTradeService(ledger,rejected,DICT,"operator-1",allow);
        check(rejectService.create(bag,"synthetic-isolated").outcome()==JackyunTradeService.Outcome.RECONCILED,"rejection setup");
        rejected.mock.rejectMethod="oms.trade.ordercancel";
        check(rejectService.act(SOURCE,Action.CANCEL).outcome()==JackyunTradeService.Outcome.UNKNOWN,"cancel refusal requires reconciliation");
        check(ledger.find(SOURCE).phase().equals("RECONCILE"),"held after cancel cannot advance");
        rejectService.act(SOURCE,Action.AUDIT); check(rejected.writes==2,"unknown cancel blocks audit");
        clear(ds);
        Wire denied=new Wire(); denied.mock.order=bag;
        JackyunTradeService deniedService=new JackyunTradeService(ledger,denied,DICT,"operator-1",deny);
        check(deniedService.create(bag,"synthetic-isolated").outcome()==JackyunTradeService.Outcome.PRECONDITION_FAILED,"authorization denied");
        check(denied.writes==0,"authorization before dispatch");
        System.out.println("ledger SQL twice, mock recovery, concurrency, shortage, missing warehouse authority and cancellation passed");
    }
}
