package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.JackyunPurchaseAuthorizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.sql.*;
import java.io.IOException;

/** Uses the accepted service and its existing mock transport with disposable MySQL fixtures. */
public class JackyunPurchaseLedgerTest {
    static class Wire implements JackyunTradeService.Transport {
        final JackyunSaleClientTest.Mock mock=new JackyunSaleClientTest.Mock(); int writes;
        final String source;
        Wire(JackyunSaleClient.Order order) { source=order.source();mock.order=order; }
        JsonNode rewrite(JsonNode n) {
            JsonNode trades=n.path("result").path("data").path("trades");
            if (trades.isArray()) for (JsonNode trade:trades) {
                ObjectNode t=(ObjectNode)trade;t.put("onlineTradeNo",source).put("customerAccount",mock.supplierAccount==null ? mock.order.buyerAccount() : mock.supplierAccount).put("mainPostid","CFTEST-"+source).put("receivedPostFee",0);
                for (JsonNode line:t.path("goodsDetail")) ((ObjectNode)line).put("sourceTradeNo",source);
            }
            return n;
        }
        public JsonNode call(String method,ObjectNode body) throws IOException {return rewrite(mock.call(method,body));}
        public JsonNode authorizedCall(String method,ObjectNode body,String no,String trade) throws IOException {if(!source.equals(no)) throw new IOException("wrong source");writes++;return call(method,body);}
    }
    public static void main(String[] args) throws Exception {
        var ds=new JackyunLedgerTest.DS();
        try(Connection c=ds.getConnection();Statement s=c.createStatement()) {
            s.execute("DROP TABLE cocoflash_jky_sale");
            s.execute("DROP TABLE cocoflash_jky_sale_command");
            String ddl=Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/022_jackyun_sale_ledger.sql"));
            for(String part:ddl.split(";")) if(!part.isBlank()) s.execute(part);
            for(String part:Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/024_jackyun_sale_times.sql")).split(";")) if(!part.isBlank()) s.execute(part);
            for(String part:Files.readString(Path.of("yshop-drink-boot3/sql/cocoflash/026_jackyun_wms_receipt.sql")).split(";")) if(!part.isBlank()) s.execute(part);
        }
        var line=new JackyunSaleClient.Line("0123456789abcdef0123456789abcdef","2625770019719971840","2625770019728360448","CFH5NG261202A","CFH5NG261202AB1","米白色 2只/盒","盒",1,1200);
        var order=new JackyunSaleClient.Order("123456789","2625123664451371264","可可闪电0002流程联调","2625123451488633856","CFTEST-123456789","内部测试","内部样品勿承运","00000000000","内部测试地址，禁止配送",6,0,java.util.List.of(line));
        var wire=new Wire(order); var ledger=new JackyunOrderLedger(ds);
        var service=new JackyunTradeService(ledger,wire,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",new JackyunPurchaseAuthorizer(7,1,"worker",new ObjectMapper()));
        var result=service.create(order,"synthetic-isolated");
        if(result.outcome()!=JackyunTradeService.Outcome.RECONCILED || wire.writes!=1 || !"HELD".equals(ledger.find(order.source()).phase())) throw new AssertionError("create and original readback "+result);
        if(service.act(order.source(),JackyunSaleClient.Action.AUDIT).outcome()!=JackyunTradeService.Outcome.PRECONDITION_FAILED || wire.writes!=1) throw new AssertionError("unpaid approval dispatched");
        try(Connection c=ds.getConnection();PreparedStatement p=c.prepareStatement("UPDATE cocoflash_purchase_order SET cancel_requested=1,state='CANCEL_REQUESTED' WHERE order_no=?")){p.setString(1,order.source());p.executeUpdate();}
        if(service.act(order.source(),JackyunSaleClient.Action.CANCEL).outcome()!=JackyunTradeService.Outcome.RECONCILED || wire.writes!=2 || !"RELEASED".equals(ledger.find(order.source()).phase())) throw new AssertionError("cancel and release");
        System.out.println("3 ledger transport authorization cases passed");
    }
}
