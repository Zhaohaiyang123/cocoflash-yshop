package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.sql.*;
import java.util.List;

/** Paid warehouse proof on a disposable database and the existing in-process supplier. */
public final class HistoricalWarehouseFixtureTest {
    static void check(boolean v,String label) { if(!v) throw new AssertionError(label); }
    public static void main(String[] args) throws Exception {
        var ds=new JackyunLedgerTest.DS(); var jdbc=new JdbcTemplate(ds);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds)); var json=new ObjectMapper();
        JackyunSaleFlowTest.reset(jdbc,Path.of(args[0]));
        var wire=new JackyunSaleFlowTest.Wire();
        boolean[] missingJob={false};
        JackyunTradeService.Transport transport=new JackyunTradeService.Transport() {
            public com.fasterxml.jackson.databind.JsonNode call(String method,com.fasterxml.jackson.databind.node.ObjectNode body) throws java.io.IOException {
                var result=wire.call(method,body);
                if(missingJob[0] && method.equals("wms.order.query-info")) for(var row:result.path("result").path("data")) ((com.fasterxml.jackson.databind.node.ObjectNode)row).remove("orderNo");
                return result;
            }
            public com.fasterxml.jackson.databind.JsonNode authorizedCall(String method,com.fasterxml.jackson.databind.node.ObjectNode body,String source,String trade) throws java.io.IOException { return wire.authorizedCall(method,body,source,trade); }
        };
        var flow=new JackyunSaleFlow(ds,new JackyunSaleFlowTest.Store(jdbc,json,tx),json,transport,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker");
        String no=JackyunSaleFlowTest.NO;
        check("WAIT_PAY".equals(flow.submit(7,1,no,"synthetic-isolated").status()),"held original");
        check("PENDING".equals(flow.handoff(7,1,no).status()) && wire.delegate.writes==1,"missing payment blocks approval");
        jdbc.update("INSERT INTO cocoflash_mock_wechat_trade(order_no,request_id,merchant_id,app_id,currency,amount_fen,state,transaction_id,paid_at,created_at) VALUES (?,'11111111111111111111111111111111','LOCAL-MERCHANT','LOCAL-APP','CNY',1200,'SUCCESS','22222222222222222222222222222222',NOW(3),NOW(3))",no);
        jdbc.update("INSERT INTO cocoflash_payment_receipt SELECT order_no,transaction_id,amount_fen,paid_at,paid_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",no);
        jdbc.update("UPDATE cocoflash_purchase_order SET state='PAID_PENDING_HANDOFF' WHERE order_no=?",no);
        wire.delegate.mock.wmsWrong=true;
        check("PENDING".equals(flow.handoff(7,1,no).status()),"foreign job cannot confirm");
        var ledger=new JackyunOrderLedger(ds);
        check(ledger.find(no).wmsJobNo()==null,"foreign job not persisted");
        wire.delegate.mock.wmsWrong=false;
        missingJob[0]=true;
        check("PENDING".equals(flow.handoff(7,1,no).status()) && ledger.find(no).wmsJobNo()==null,"missing job cannot confirm");
        missingJob[0]=false;
        check("WAREHOUSE_CONFIRMED".equals(flow.handoff(7,1,no).status()),"wms readback");
        check("W1".equals(ledger.find(no).wmsJobNo()),"wms job persisted");
        flow.handoff(7,1,no); check(wire.delegate.writes==3,"duplicate handoff no dispatch");
        jdbc.update("INSERT INTO cocoflash_mock_handoff VALUES (?, 'ACCEPTED', 'FAKE', NOW(3))",no);
        var facts=JackyunSupplierProjection.project(ledger.find(no));
        check(!JackyunSaleClientTest.TRADE.equals(JackyunSaleClientTest.TRADE_ID) && JackyunSaleClientTest.TRADE.equals(facts.saleId()),"staff identity is trade number, not internal id");
        check("W1".equals(facts.warehouseJob()),"native projection ignores distinct mock handoff");
        jdbc.update("UPDATE cocoflash_jky_sale SET wms_job_no=NULL WHERE source_no=?",no);
        check(JackyunSupplierProjection.project(ledger.find(no)).warehouseJob()==null,"missing native job remains unknown despite mock handoff");
        jdbc.update("UPDATE cocoflash_jky_sale SET phase='RECONCILE',active_action='CANCEL',order_json=JSON_SET(order_json,'$.source','1234567890123456788') WHERE source_no=?",no);
        try { ledger.observe(no,new JackyunSaleClient.Result(JackyunSaleClient.State.RELEASED,JackyunSaleClientTest.TRADE,JackyunSaleClientTest.TRADE_ID,"fixture")); throw new AssertionError("unfenced observation accepted"); } catch(java.io.IOException expected) { }
        check("RECONCILE".equals(jdbc.queryForObject("SELECT phase FROM cocoflash_jky_sale WHERE source_no=?",String.class,no)),"wrong source cannot grant release");
        check(jdbc.queryForObject("SELECT COUNT(*) FROM cocoflash_jky_sale_sku_guard",Integer.class)==0,"terminal guard release");
        System.out.println("historical paid warehouse fixture passed");
    }
}
