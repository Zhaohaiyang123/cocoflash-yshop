package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.Map;

public final class ChannelGatewayTest {
    static final ObjectMapper J = new ObjectMapper();
    static void reject(RunnableCheck action) throws Exception { try { action.run(); throw new AssertionError("accepted invalid payload"); } catch (InvocationTargetException e) { if (!(e.getCause() instanceof java.io.IOException)) throw e; } }
    interface RunnableCheck { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        var method=JackyunGateway.class.getDeclaredMethod("validateCreate",ObjectNode.class,String.class,int.class,String.class,String.class); method.setAccessible(true);
        ObjectNode body=J.createObjectNode(), o=body.putObject("tradeOrder");
        o.put("onlineTradeNo","142").put("shopName","可可闪电0002流程联调").put("warehouseCode","CF0002W261201").put("tradeType",1).put("logisticType",6).put("payStatus",0).put("payment","2.30").put("totalFee","2.00").put("receivedPostFee","0.30").put("receivedTotal",0).put("chargeType",2).put("chargeCurrency","CNY").put("customerName","fixture-name").put("customerAccount","fixture-ref").put("receiverName","内部样品勿承运").put("mobile","00000000000").put("address","内部测试地址，禁止配送").put("logisticName","可可闪电0002合成联调勿承运").put("mainPostid","CFTEST-142");
        o.putArray("tradeOrderDetails").addObject().put("sourceTradeNo","142").put("sourceSubtradeNo","00000000000000000000000000000001").put("goodsNo","CFMT261207D").put("specName","12 月 7 日分包接续 D 盒").put("barcode","CFMT261207DB").put("unit","盒").put("sellCount",2).put("sellPrice","1.00").put("sellTotal","2.00");
        method.invoke(null,body,"142",2,"fixture-ref","fixture-name");
        for(String field : new String[]{"customerAccount","customerName","receiverName","mobile","address","chargeType","payStatus","receivedTotal"}) { ObjectNode bad=body.deepCopy(); ((ObjectNode)bad.path("tradeOrder")).put(field,"wrong"); reject(()->method.invoke(null,bad,"142",2,"fixture-ref","fixture-name")); }
        ObjectNode extra=body.deepCopy(); ((ObjectNode)extra.path("tradeOrder")).put("payType",1); reject(()->method.invoke(null,extra,"142",2,"fixture-ref","fixture-name"));
        reject(()->method.invoke(null,body,"142",5,null,null));
        Map<String,String> env=new HashMap<>(Map.of("JACKYUN_TEST_APP_KEY","key","JACKYUN_TEST_APP_SECRET","secret","JACKYUN_TEST_CONFIRMED","true","JACKYUN_TEST_COMPANY_CODE","0002","JACKYUN_TEST_DEPARTMENT_CODE","0001","JACKYUN_API_GATEWAY","https://open.jackyun.com/open/openapi/do"));
        for(String invalid : new String[]{"","5","02","other"}) { env.put("COCOFLASH_TEST_SALE_METHOD",invalid); try { JackyunGateway.configured(env,true); throw new AssertionError("bad config"); } catch(IllegalArgumentException expected) {} }
        env.put("COCOFLASH_TEST_SALE_METHOD","2"); try { JackyunGateway.configured(env,true); throw new AssertionError("missing pair"); } catch(IllegalArgumentException expected) {}
        env.put("COCOFLASH_TEST_CRM_REFERENCE","fixture-ref"); env.put("COCOFLASH_TEST_CRM_NAME","fixture-name"); JackyunGateway.configured(env,true);
        System.out.println("channel gateway fixture passed");
    }
}
