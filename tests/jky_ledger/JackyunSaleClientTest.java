package co.yixiang.yshop.module.order.service.cocoflash.jackyun;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;

public final class JackyunSaleClientTest {
    static final ObjectMapper J = new ObjectMapper();
    static final String SOURCE = "1234567890123456789", LINE = "abcdef0123456789abcdef0123456789", TRADE = "T100", TRADE_ID = "1234";
    static final String WH = "2625123451488633856", SHOP = "2625123664451371264", GOODS_ID = "2622093239546479488", SKU = "2622093239546479489";
    static final String GOODS = "CFH5G261127AE47", BARCODE = "CFH5B261127AE47SKU";
    static final Line ITEM = new Line(LINE, GOODS_ID, SKU, GOODS, BARCODE, "接口测试规格", "盒", 2, 8800);
    static final Order ORDER = new Order(SOURCE, SHOP, "可可闪电0002流程联调", WH, "buyer", "buyer", "receiver", "test", "test", 6, 100, List.of(ITEM));
    static final Line ITEM2 = new Line("1234567890abcdef1234567890abcdef", "2625770019719971840", "2625770019728360448", "CFH5NG261202A", "CFH5NG261202AB1", "米白色 2只/盒", "盒", 1, 200);
    static final Order MULTI = new Order(SOURCE, SHOP, "可可闪电0002流程联调", WH, "buyer", "buyer", "receiver", "test", "test", 6, 100, List.of(ITEM, ITEM2));
    static final Order CARRIER = new Order(SOURCE, SHOP, "可可闪电0002流程联调", WH, "buyer", "buyer", "receiver", "test", "test", 6, 100, List.of(ITEM));
    static final Statuses DICT = new Statuses(1010,1050,4112,5010,1);
    static void check(boolean b, String m) { if (!b) throw new AssertionError(m); }
    static void fails(Checked f, String expected) throws Exception { try { f.run(); throw new AssertionError("expected " + expected); } catch (IOException e) { check(e.getMessage().contains(expected), "diagnostic: " + e); } }
    static void writeFails(Checked f, Action action, WriteOutcome outcome) throws Exception {
        try { f.run(); throw new AssertionError("expected write failure"); }
        catch (WriteFailure e) { check(e.action()==action && e.outcome()==outcome, "wrong typed write outcome");
            check(!e.getMessage().contains("private"), "write response leaked"); }
    }
    interface Checked { void run() throws Exception; }
    static ObjectNode wrap(JsonNode data) { ObjectNode r = J.createObjectNode(); r.put("code", 200); r.putObject("result").set("data", data); return r; }
    static final class Mock implements Transport, Claims {
        boolean exists, lostCreate, lostBeforeCreate, lostCancel, lostAudit, lostReaudit, wrongWarehouse, missingLine, wrongAmount, duplicate, partial, wmsWrong, logisticWrong;
        String fault="", rejectMethod="", malformedMethod="", supplierAccount=null, sentAccount=null, sentName=null; int status = 1010, creates, cancels, audits, reaudits, secondaryLookups, saleMethod=5, payStatus=0, receivedTotal=0;
        JsonNode defaultMethod = J.getNodeFactory().numberNode(2);
        long available = 98, locked = 3, available2 = 4, locked2 = 0, reserved = 2; Order order = ORDER;
        final EnumSet<Action> claims = EnumSet.noneOf(Action.class);
        public boolean claim(Action a, Order o, List<Stock> s, String trade, String id) { return claims.add(a); }
        ObjectNode sale() {
            ObjectNode n = J.createObjectNode().put("tradeNo",TRADE).put("tradeId",TRADE_ID).put("onlineTradeNo",SOURCE).put("shopId",SHOP)
                .put("warehouseId",wrongWarehouse ? "wrong" : WH).put("logisticType",order.logisticType()).put("logisticName","可可闪电0002合成联调勿承运").put("mainPostid","CFTEST-"+SOURCE).put("tradeStatus",status).put("payStatus",payStatus).put("chargeType",saleMethod)
                .put("customerAccount",supplierAccount==null ? order.buyerAccount() : supplierAccount).put("chargeCurrencyCode","CNY").put("payment",BigDecimal.valueOf(order.totalFen() + (wrongAmount ? 1 : 0), 2))
                .put("totalFee",BigDecimal.valueOf(order.goodsFen(), 2)).put("receivedPostFee",new BigDecimal("1.00")).put("receivedTotal",receivedTotal);
            ArrayNode a=n.putArray("goodsDetail"); if (!missingLine) for (Line l : order.lines()) a.addObject().put("sourceTradeNo",SOURCE).put("sourceSubtradeNo",l.sourceLine())
                .put("goodsId",l.goodsId()).put("specId",l.skuId()).put("goodsNo",l.goodsNo()).put("inventoryWarehouseId",WH).put("unit",l.unit())
                .put("sellCount",l.quantity()).put("sellPrice",BigDecimal.valueOf(l.unitFen(),2)).put("sellTotal",BigDecimal.valueOf(l.unitFen()*l.quantity(),2));
            return n;
        }
        public JsonNode call(String method, ObjectNode b) throws IOException {
            if (method.equals(rejectMethod) || method.equals(malformedMethod)) {
                if (method.equals("oms.trade.ordercreate")) creates++; if (method.equals("oms.trade.ordercancel")) cancels++;
                if (method.equals("oms.trade.audit.pass")) audits++; if (method.equals("oms.trade.order.reAudit")) reaudits++;
                if (method.equals(malformedMethod)) return wrap(J.getNodeFactory().nullNode());
                ObjectNode d=J.createObjectNode().put(method.equals("oms.trade.ordercancel")?"succees":"success",false);
                d.putArray("failedResults").addObject().put("tradeNo",TRADE).put("msg","private vendor diagnostic"); return wrap(d);
            }
            if (method.equals("oms.trade.fullinfoget") && b.has("tradeNo")) secondaryLookups++;
            ObjectNode r=(ObjectNode)raw(method,b); JsonNode data=r.path("result").path("data");
            if (method.equals("erp.sales.get")) { int page=b.path("pageIndex").asInt(); ((ObjectNode)r.path("result")).putObject("pageInfo").put("offset",page*2).put("pageIndex",page).put("pageSize",2).put("total",-1); }
            if (method.equals("erp.warehouse.get")) {
                int page=b.path("pageIndex").asInt(); ObjectNode metadata=(ObjectNode)r.path("result");
                metadata.putObject("pageInfo").put("offset",page*100).put("pageIndex",page).put("pageSize",100).put("total",1);
                metadata.putNull("noPrivilegeItem"); metadata.putArray("desensitizationItem"); metadata.putNull("handlerInfo");
                if (fault.equals("denied-fields")) metadata.putArray("noPrivilegeItem").add("warehouseId");
                if (fault.equals("warehouse-position") && page==0) metadata.with("pageInfo").put("pageIndex",1).put("offset",100);
                if (fault.equals("warehouse-tail-total") && page==1) metadata.with("pageInfo").put("total",2);
            }
            if (method.equals("erp.stockquantity.get") && b.path("pageIndex").asInt()==0 && fault.equals("missing-reserve")) ((ObjectNode)data.path("goodsStockQuantity").get(0)).remove("reserveQuantity");
            if (method.equals("erp.stockquantity.get") && b.path("pageIndex").asInt()==0 && fault.equals("stock-more")) ((ObjectNode)r.path("result")).put("hasMore",true);
            if (method.equals("oms.trade.fullinfoget") && fault.equals("sale-failed-results")) ((ObjectNode)data).putArray("failedResults").addObject();
            if (method.equals("oms.trade.fullinfoget") && fault.equals("sale-failed")) ((ObjectNode)data).put("success",false);
            if (method.equals("oms.trade.fullinfoget") && fault.equals("sale-total")) ((ObjectNode)data).putObject("pageInfo").put("totalResults",2);
            if (method.equals("wms.order.query-info") && fault.equals("wms-more")) ((ObjectNode)r.path("result")).put("hasMore",true);
            if (method.equals("wms.order.query-info") && fault.equals("wms-nested")) ((ObjectNode)r.path("result")).putObject("pageInfo").put("hasMore",true);
            if (method.equals("erp.warehouse.get") && b.path("pageIndex").asInt()==0 && (fault.equals("warehouse-offset-only") || fault.equals("warehouse-offset-zero"))) { ObjectNode page=((ObjectNode)r.path("result").path("pageInfo")); page.remove("pageIndex"); page.put("offset",fault.equals("warehouse-offset-zero") ? 0 : 100); }
            if (method.equals("wms.order.query-info") && fault.equals("wms-zero-total")) ((ObjectNode)r.path("result")).putObject("pageInfo").put("pageIndex",0).put("offset",0).put("pageSize",2).put("total",0);
            if (method.equals("wms.order.query-info") && fault.equals("wms-position")) ((ObjectNode)r.path("result")).putObject("pageInfo").put("pageIndex",1).put("offset",2).put("pageSize",2).put("total",1);
            if (method.equals("oms.trade.fullinfoget") && fault.equals("sale-outer-page")) r.put("pageIndex",1);
            if (method.equals("wms.order.query-info") && fault.equals("wms-conflicting-status")) ((ObjectNode)data.get(0)).put("orderStatusName","已完成");
            if (method.equals("wms.order.query-info") && fault.equals("wms-missing-dispatch")) ((ObjectNode)data.get(0)).remove("sendTime");
            if (method.equals("oms.trade.fullinfoget") && fault.equals("bad-trade-id") && b.has("sourceTradeNos")) ((ObjectNode)data.path("trades").get(0)).put("tradeNo","T100,OTHER");
            if (method.equals("oms.trade.order.reAudit") && fault.equals("reaudit-error")) ((ObjectNode)data).put("error","unacknowledged");
            if (method.equals("oms.trade.ordercancel") && fault.equals("cancel-conflict")) ((ObjectNode)data).put("success",false);
            return r;
        }
        JsonNode raw(String method, ObjectNode b) throws IOException {
            switch(method) {
              case "oms.trade.countget": return wrap(J.getNodeFactory().numberNode(duplicate ? 2 : exists ? 1 : 0));
              case "oms.trade.fullinfoget": { ObjectNode data=J.createObjectNode(); ArrayNode rows=data.putArray("trades"); if(exists) rows.add(sale()); data.put("totalResults",exists ? 1 : 0); return wrap(data); }
              case "erp.stockquantity.get": { if (b.path("pageIndex").asInt()==1) { ObjectNode end=J.createObjectNode(); end.putArray("goodsStockQuantity"); return wrap(end); } boolean second=b.path("goodsNo").asText().equals(ITEM2.goodsNo()); Line l=second?ITEM2:ITEM; ObjectNode data=J.createObjectNode(); data.putArray("goodsStockQuantity").addObject().put("quantityId",second?259420:259411).put("warehouseId",WH).put("warehouseCode","CF0002W261201").put("goodsId",l.goodsId()).put("skuId",l.skuId()).put("goodsNo",l.goodsNo()).put("skuBarcode",l.barcode()).put("unitName","盒").put("currentQuantity",second?4:101).put("useQuantity",second?available2:available).put("lockedQuantity",second?locked2:locked).put("reserveQuantity",second?0:reserved); data.put("totalResults",1); return wrap(data); }
              case "erp.warehouse.get": { ObjectNode d=J.createObjectNode(); ArrayNode a=d.putArray("warehouseInfo"); if(b.path("pageIndex").asInt()==0) a.addObject().put("warehouseCode","CF0002W261201").put("warehouseId",WH).put("warehouseCompanyCode","0002").put("warehouseDepartCode","0001").put("isBlockup",fault.equals("warehouse-blocked")?1:0).put("isDelete",0); return wrap(d); }
              case "erp.sales.get": { ObjectNode d=J.createObjectNode(); ArrayNode a=d.putArray("salesChannelInfo"); if(b.path("pageIndex").asInt()==0) { ObjectNode row=a.addObject().put("channelId",SHOP).put("channelCode","CF0002S261201").put("channelName","可可闪电0002流程联调").put("warehouseCode","CF0002W261201").put("companyCode",fault.equals("channel-wrong")?"bad":"0002").put("departCode","0001").put("channelType",3); if(defaultMethod!=null) row.set("chargeType",defaultMethod); } return wrap(d); }
              case "erp.logistic.get": { ObjectNode data=J.createObjectNode(); ArrayNode list=data.putArray("logisticInfo"); if(b.path("pageIndex").asInt()==0) list.addObject().put("logisticCode",logisticWrong?"wrong":"CFWH261202T1").put("logisticName","可可闪电0002合成联调勿承运").put("warehouseId",WH).put("expressCode","other").putNull("interfaceId").putNull("interfaceName").putNull("printType").put("isBlockup",fault.equals("logistic-blocked")?1:0).putNull("isDelete"); return wrap(data); }
              case "oms.trade.ordercreate": { sentAccount=b.path("tradeOrder").path("customerAccount").asText(); sentName=b.path("tradeOrder").path("customerName").asText(); creates++; if(lostBeforeCreate) throw new IOException("lost before result"); check(b.path("tradeOrder").path("payStatus").intValue()==0 && b.path("tradeOrder").path("receivedTotal").decimalValue().signum()==0 && b.path("tradeOrder").path("chargeType").intValue()==saleMethod, "unpaid and method"); exists=true; if (order.lines().get(0).skuId().equals(SKU)) { available -= partial ? 1 : 2; locked += partial ? 1 : 2; if(order.lines().size()>1 && !partial) { available2--; locked2++; } } else { available2--; locked2++; } if(lostCreate) throw new IOException("lost"); ObjectNode d=J.createObjectNode(); d.putObject("tradeOrder").put("tradeNo",TRADE); return wrap(d); }
              case "oms.trade.ordercancel": { cancels++; status=5010; available=98; locked=3; available2=4; locked2=0; if(lostCancel) throw new IOException("lost"); ObjectNode d=J.createObjectNode().put("succees",true); d.putArray("failedResults"); return wrap(d); }
              case "oms.trade.audit.pass": { audits++; check(b.path("tradeNos").isArray(), "audit shape"); status=1050; if(lostAudit) throw new IOException("lost"); return wrap(J.createObjectNode().put("success",true)); }
              case "oms.trade.order.reAudit": { reaudits++; check(b.path("tradeNos").isTextual(), "reaudit shape"); status=4112; if(lostReaudit) throw new IOException("lost"); return wrap(J.createObjectNode()); }
              case "wms.order.query-info": { ArrayNode a=J.createArrayNode(); ObjectNode n=a.addObject().put("erporderNo",TRADE).put("platOrderNo",SOURCE).put("shopId",SHOP).put("warehouseId",wmsWrong?"wrong":WH).put("orderNo","W1").put("orderStatus",1).putNull("sendTime").putNull("finishTime"); ArrayNode detail=n.putArray("goodsDetail"); for (Line line:order.lines()) detail.addObject().put("skuId",line.skuId()).put("goodsNo",line.goodsNo()).put("skuBarcode",line.barcode()).put("unit","盒").put("sellCount",line.quantity()).put("actualCount",0); return wrap(a); }
              default: throw new IOException("unexpected method");
            }
        }
    }
    static JackyunSaleClient client(Mock m) { return new JackyunSaleClient(m, DICT, m); }
    static void expect(State expected, Result actual) { check(actual.state()==expected, expected + " vs " + actual); }
    public static void main(String[] args) throws Exception {
        String[] ids={"2635585826081146369","2635585826081146371","2635585826089534976","2635585826089534978","2635585826089534980","2635585826089534982","2635585826089534984","2635585826089534986","2635585826089534988","2635585826089534990"};
        String[] specs={"雾茶棕 0度","雾茶棕 100度","雾茶棕 125度","雾茶棕 150度","雾茶棕 200度","星河灰 0度","星河灰 100度","星河灰 125度","星河灰 150度","星河灰 200度"};
        var variants=new java.util.ArrayList<Line>();
        for(int i=0;i<10;i++) variants.add(new Line(String.format("%032x",i+101),"2635585826081146368",ids[i],"CFLENS261216A",String.format("CFLENS261216AB%02d",i+1),specs[i],"盒",1,100));
        for(int n:new int[]{7,10}) check(new Order(SOURCE,SHOP,"可可闪电0002流程联调",WH,"buyer","buyer","receiver","test","test",6,100,variants.subList(0,n)).lines().size()==n,"variant count");
        var duplicate=new java.util.ArrayList<>(variants);while(duplicate.size()<17) duplicate.add(variants.get(0));
        try {new Order(SOURCE,SHOP,"可可闪电0002流程联调",WH,"buyer","buyer","receiver","test","test",6,100,duplicate);throw new AssertionError("duplicate accepted");}catch(IllegalArgumentException expected){}
        try {new Line(String.format("%032x",700),"2635585826081146368",ids[0],"CFLENS261216A","WRONG",specs[0],"盒",1,100);throw new AssertionError("wrong accepted");}catch(IllegalArgumentException expected){}

        Order fixtureOrder=new Order(SOURCE,SHOP,"可可闪电0002流程联调",WH,"CFTEST-"+SOURCE,"内部测试","内部样品勿承运","00000000000","内部测试地址，禁止配送",6,100,List.of(ITEM));
        ChannelIdentity channel=new ChannelIdentity("fixture-ref","fixture-name",null);
        Order bound=channel.capture(fixtureOrder);
        check(bound.localIdentity().equals(fixtureOrder) && bound.channelBinding()!=null,"local snapshot preserved");
        check(J.readValue(J.writeValueAsString(bound),Order.class).equals(bound),"binding restart");
        Mock mapped=new Mock(); mapped.order=fixtureOrder; mapped.supplierAccount="fixture-ref";
        JackyunSaleClient mappedClient=new JackyunSaleClient(mapped,DICT,mapped,channel);
        List<Stock> mappedBase=mappedClient.baseline(bound); mappedClient.createOnce(bound,mappedBase);
        check("fixture-ref".equals(mapped.sentAccount) && "fixture-name".equals(mapped.sentName),"mapped request");
        expect(State.HELD,mappedClient.inspect(bound,mappedBase,TRADE,TRADE_ID));
        mapped.reserved=3; expect(State.UNKNOWN,mappedClient.inspect(bound,mappedBase,TRADE,TRADE_ID)); mapped.reserved=2;
        expect(State.UNKNOWN,mappedClient.inspect(bound,List.of(new Stock(SKU,"259411",101,98,3,null)),TRADE,TRADE_ID));
        check(J.readValue("{\"skuId\":\"2625770019728360448\",\"rowId\":\"259420\",\"current\":4,\"available\":4,\"locked\":0}",Stock.class).reserved()==0L,"legacy baseline");
        check(J.readValue("{\"skuId\":\"2622093239546479489\",\"rowId\":\"259411\",\"current\":101,\"available\":98,\"locked\":3}",Stock.class).reserved()==null,"unknown legacy AE47 reservation");
        mapped.saleMethod=2; expect(State.UNKNOWN,mappedClient.inspect(bound,mappedBase,TRADE,TRADE_ID)); mapped.saleMethod=5;
        mapped.supplierAccount="wrong"; expect(State.UNKNOWN,mappedClient.inspect(bound,mappedBase,TRADE,TRADE_ID));
        mapped.supplierAccount=fixtureOrder.buyerAccount(); expect(State.UNKNOWN,mappedClient.inspect(bound,mappedBase,TRADE,TRADE_ID));
        fails(() -> new JackyunSaleClient(mapped,DICT,mapped,ChannelIdentity.absent()).inspect(bound,mappedBase,TRADE,TRADE_ID),"CHANNEL_BINDING_UNRESOLVED");
        fails(() -> channel.capture(ORDER),"CHANNEL_SCOPE");
        for (String[] invalid : new String[][] {{"fixture",null},{" fixture","name"},{"fixture",""},{null,null}}) {
            try { new ChannelIdentity(invalid[0],invalid[1],invalid[0]==null?SOURCE:null); throw new AssertionError("bad config accepted"); } catch (IllegalArgumentException expected) { check("CHANNEL_CONFIG_INVALID".equals(expected.getMessage()),"safe config diagnostic"); }
        }
        Mock drift=new Mock(); drift.order=fixtureOrder; drift.supplierAccount="fixture-ref"; drift.saleMethod=5; drift.exists=true; drift.available-=2; drift.locked+=2;
        List<Stock> driftBase=List.of(new Stock(SKU,"259411",101,98,3,2L));
        check(drift.sale().path("payStatus").asInt()==0 && drift.sale().path("receivedTotal").asInt()==0,"drifted sale remains unpaid");
        try { new ChannelIdentity("fixture-ref","fixture-name",SOURCE); throw new AssertionError("legacy selector accepted"); }
        catch (IllegalArgumentException expected) { check("CHANNEL_CONFIG_INVALID".equals(expected.getMessage()),"legacy selector diagnostic"); }
        try {
            ChannelIdentity legacySelected=new ChannelIdentity("fixture-ref","fixture-name",SOURCE,null);
            new JackyunSaleClient(drift,DICT,drift,legacySelected).cancelOnce(fixtureOrder,driftBase,TRADE,TRADE_ID);
            throw new AssertionError("legacy recovery cancelled after drifted reads");
        } catch (IllegalArgumentException expected) { check("CHANNEL_CONFIG_INVALID".equals(expected.getMessage()),"selected legacy refused"); }
        check(drift.cancels==0,"legacy recovery no cancellation");
        for (String invalid : new String[]{"", "5", "other"}) {
            try { new ChannelIdentity("fixture-ref","fixture-name",SOURCE,invalid); throw new AssertionError("legacy selected method accepted"); }
            catch (IllegalArgumentException expected) { check("CHANNEL_CONFIG_INVALID".equals(expected.getMessage()),"selected invalid diagnostic"); }
        }
        check("fixture-ref".equals(channel.account(bound)),"bound reference");
        check(fixtureOrder.buyerAccount().equals(channel.account(fixtureOrder)),"historic alias");
        fails(() -> new ChannelIdentity("other","fixture-name",null).account(bound),"CHANNEL_BINDING_UNRESOLVED");
        ChannelIdentity two=new ChannelIdentity("fixture-ref","fixture-name",null,"2");
        Order bound2=two.capture(fixtureOrder);
        check(!bound2.channelBinding().equals(bound.channelBinding()),"method domain separation");
        check(two.verifies(bound2) && !two.verifies(bound) && !channel.verifies(bound2) && !two.verifies(fixtureOrder),"binding cross state and missing");
        check(J.readValue(J.writeValueAsString(bound2),Order.class).equals(bound2),"method 2 restart");
        fails(() -> two.account(bound),"CHANNEL_BINDING_UNRESOLVED");
        fails(() -> channel.account(bound2),"CHANNEL_BINDING_UNRESOLVED");
        for (String invalid : List.of("", "5", "02", "2 ", "other")) {
            try { new ChannelIdentity("fixture-ref","fixture-name",null,invalid); throw new AssertionError("bad method accepted"); }
            catch (IllegalArgumentException expected) { check("CHANNEL_CONFIG_INVALID".equals(expected.getMessage()),"method config diagnostic"); }
        }
        try { new ChannelIdentity(null,null,null,"2"); throw new AssertionError("missing party accepted"); }
        catch (IllegalArgumentException expected) { check("CHANNEL_CONFIG_INVALID".equals(expected.getMessage()),"missing party diagnostic"); }
        ChannelIdentity recovery2=new ChannelIdentity("fixture-ref","fixture-name",SOURCE,"2");
        check(recovery2.method(fixtureOrder)==2 && channel.method(fixtureOrder)==5 && channel.method(bound)==5,"selected recovery and ordinary legacy methods");
        Mock recovered=new Mock(); recovered.order=fixtureOrder; recovered.supplierAccount="fixture-ref"; recovered.saleMethod=2; recovered.exists=true; recovered.available-=2; recovered.locked+=2;
        JackyunSaleClient recoveryClient=new JackyunSaleClient(recovered,DICT,recovered,recovery2);
        List<Stock> recoveryBase=List.of(new Stock(SKU,"259411",101,98,3,2L));
        check(recovered.sale().path("payStatus").asInt()==0 && recovered.sale().path("receivedTotal").asInt()==0,"recovery sale remains unpaid");
        expect(State.HELD,recoveryClient.inspect(fixtureOrder,recoveryBase,TRADE,TRADE_ID));
        recovered.saleMethod=5; expect(State.UNKNOWN,recoveryClient.inspect(fixtureOrder,recoveryBase,TRADE,TRADE_ID));
        fails(() -> recoveryClient.cancelOnce(fixtureOrder,recoveryBase,TRADE,TRADE_ID),"NOT_HELD_OR_PARTIAL"); check(recovered.cancels==0,"wrong method no cancellation");
        recovered.saleMethod=2; recovered.lostCancel=true;
        fails(() -> recoveryClient.cancelOnce(fixtureOrder,recoveryBase,TRADE,TRADE_ID),"WRITE_UNCERTAIN");
        JackyunSaleClient restartedRecovery=new JackyunSaleClient(recovered,DICT,recovered,recovery2);
        expect(State.RELEASED,restartedRecovery.inspect(fixtureOrder,recoveryBase,TRADE,TRADE_ID));
        fails(() -> restartedRecovery.cancelOnce(fixtureOrder,recoveryBase,TRADE,TRADE_ID),"NOT_HELD_OR_PARTIAL");
        check(recovered.cancels==1,"recovery cancel once after restart");
        Mock twoMock=new Mock(); twoMock.order=fixtureOrder; twoMock.supplierAccount="fixture-ref"; twoMock.saleMethod=2;
        JackyunSaleClient twoClient=new JackyunSaleClient(twoMock,DICT,twoMock,two);
        List<Stock> twoBase=twoClient.baseline(bound2);
        for (JsonNode bad : List.of(J.getNodeFactory().numberNode(5),J.getNodeFactory().textNode("02"),J.getNodeFactory().numberNode(2.0),J.getNodeFactory().textNode("2 "))) {
            twoMock.defaultMethod=bad; fails(() -> twoClient.createOnce(bound2,twoBase),"CHANNEL_METHOD_MISMATCH"); check(twoMock.creates==0,"drift dispatched");
        }
        twoMock.defaultMethod=null; fails(() -> twoClient.createOnce(bound2,twoBase),"CHANNEL_METHOD_MISMATCH");
        twoMock.defaultMethod=J.getNodeFactory().textNode("2"); twoClient.createOnce(bound2,twoBase);
        expect(State.HELD,twoClient.inspect(bound2,twoBase,TRADE,TRADE_ID));
        twoMock.saleMethod=5; expect(State.UNKNOWN,twoClient.inspect(bound2,twoBase,TRADE,TRADE_ID)); twoMock.saleMethod=2;
        twoMock.payStatus=1; expect(State.UNKNOWN,twoClient.inspect(bound2,twoBase,TRADE,TRADE_ID)); twoMock.payStatus=0;
        twoMock.receivedTotal=1; expect(State.UNKNOWN,twoClient.inspect(bound2,twoBase,TRADE,TRADE_ID)); twoMock.receivedTotal=0;
        fails(() -> new JackyunSaleClient(twoMock,DICT,twoMock,channel).inspect(bound2,twoBase,TRADE,TRADE_ID),"CHANNEL_BINDING_UNRESOLVED");
        twoClient.cancelOnce(bound2,twoBase,TRADE,TRADE_ID); expect(State.RELEASED,twoClient.inspect(bound2,twoBase,TRADE,TRADE_ID));
        Mock m=new Mock(); JackyunSaleClient c=client(m); List<Stock> base=c.baseline(ORDER); expect(State.ABSENT,c.findAbsent(ORDER));
        m.lostCreate=true; fails(() -> c.createOnce(ORDER,base),"WRITE_UNCERTAIN"); expect(State.HELD,c.inspect(ORDER,base,TRADE,TRADE_ID));
        fails(() -> c.createOnce(ORDER,base),"SOURCE_ALREADY_EXISTS"); check(m.creates==1,"duplicate create");
        m.wrongWarehouse=true; expect(State.UNKNOWN,c.inspect(ORDER,base,TRADE,TRADE_ID)); m.wrongWarehouse=false;
        m.missingLine=true; expect(State.UNKNOWN,c.inspect(ORDER,base,TRADE,TRADE_ID)); m.missingLine=false;
        m.wrongAmount=true; expect(State.UNKNOWN,c.inspect(ORDER,base,TRADE,TRADE_ID)); m.wrongAmount=false;
        m.duplicate=true; expect(State.UNKNOWN,c.inspect(ORDER,base,TRADE,TRADE_ID)); m.duplicate=false;
        m.lostAudit=true; fails(() -> c.auditOnce(ORDER,base,TRADE,TRADE_ID),"WRITE_UNCERTAIN"); expect(State.REVIEWED,c.inspect(ORDER,base,TRADE,TRADE_ID));
        fails(() -> c.auditOnce(ORDER,base,TRADE,TRADE_ID),"NOT_HELD"); check(m.audits==1,"duplicate audit");
        m.lostReaudit=true; fails(() -> c.reauditOnce(ORDER,base,TRADE,TRADE_ID),"WRITE_UNCERTAIN"); expect(State.SUBMITTED,c.inspect(ORDER,base,TRADE,TRADE_ID));
        fails(() -> c.reauditOnce(ORDER,base,TRADE,TRADE_ID),"NOT_REVIEWED"); check(m.reaudits==1,"duplicate reaudit");
        expect(State.WAREHOUSE_CONFIRMED,c.confirmWarehouse(ORDER,base,TRADE,TRADE_ID).result()); m.wmsWrong=true; expect(State.UNKNOWN,c.confirmWarehouse(ORDER,base,TRADE,TRADE_ID).result());
        Mock p=new Mock(); p.partial=true; JackyunSaleClient pc=client(p); List<Stock> pb=pc.baseline(ORDER); pc.createOnce(ORDER,pb); expect(State.PARTIAL,pc.inspect(ORDER,pb,TRADE,TRADE_ID));
        p.lostCancel=true; fails(() -> pc.cancelOnce(ORDER,pb,TRADE,TRADE_ID),"WRITE_UNCERTAIN"); expect(State.RELEASED,pc.inspect(ORDER,pb,TRADE,TRADE_ID));
        fails(() -> pc.cancelOnce(ORDER,pb,TRADE,TRADE_ID),"NOT_HELD_OR_PARTIAL"); check(p.cancels==1,"duplicate cancel");
        Mock lost=new Mock(); lost.lostBeforeCreate=true; JackyunSaleClient lc=client(lost); List<Stock> lb=lc.baseline(ORDER); fails(() -> lc.createOnce(ORDER,lb),"WRITE_UNCERTAIN"); fails(() -> lc.createOnce(ORDER,lb),"CREATE_CLAIM_DENIED"); check(lost.creates==1,"uncertain create repeated");
        Mock multi=new Mock(); multi.order=MULTI; JackyunSaleClient mc=client(multi); List<Stock> mb=mc.baseline(MULTI); mc.createOnce(MULTI,mb); expect(State.HELD,mc.inspect(MULTI,mb,TRADE,TRADE_ID));
        multi.available2++; multi.locked2--; expect(State.PARTIAL,mc.inspect(MULTI,mb,TRADE,TRADE_ID));
        mc.cancelOnce(MULTI,mb,TRADE,TRADE_ID); expect(State.RELEASED,mc.inspect(MULTI,mb,TRADE,TRADE_ID));
        Mock carrier=new Mock(); carrier.order=CARRIER; JackyunSaleClient cc=client(carrier); List<Stock> cb=cc.baseline(CARRIER); carrier.logisticWrong=true; fails(() -> cc.createOnce(CARRIER,cb),"LOGISTIC_SCOPE"); check(carrier.creates==0,"foreign logistic"); carrier.logisticWrong=false; cc.createOnce(CARRIER,cb); expect(State.HELD,cc.inspect(CARRIER,cb,TRADE,TRADE_ID));
        Mock denied=new Mock(); JackyunSaleClient dc=new JackyunSaleClient(denied,DICT,(a,o,b,t,i)->false); List<Stock> db=dc.baseline(ORDER); fails(() -> dc.createOnce(ORDER,db),"CREATE_CLAIM_DENIED"); check(denied.creates==0,"denied claim write");
        Mock problems=new Mock(); JackyunSaleClient x=client(problems); List<Stock> xb=x.baseline(ORDER); x.createOnce(ORDER,xb);
        problems.fault="missing-reserve"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"RESERVED_STOCK_UNKNOWN");
        problems.fault="stock-more"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"SCOPE_PAGE");
        problems.fault="sale-failed-results"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"INVALID_SALE_PAGE");
        problems.fault="sale-failed"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"INVALID_SALE_PAGE");
        problems.fault="sale-total"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"INVALID_SALE_PAGE");
        problems.fault="warehouse-blocked"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"WAREHOUSE_SCOPE");
        problems.fault="denied-fields"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"SCOPE_PAGE");
        problems.fault="warehouse-position"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"SCOPE_PAGE");
        problems.fault="warehouse-tail-total"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"SCOPE_TAIL");
        problems.fault="channel-wrong"; fails(() -> x.inspect(ORDER,xb,TRADE,TRADE_ID),"CHANNEL_SCOPE");
        problems.fault=""; problems.status=4112;
        problems.fault="wms-more"; expect(State.UNKNOWN,x.confirmWarehouse(ORDER,xb,TRADE,TRADE_ID).result());
        problems.fault="wms-nested"; expect(State.UNKNOWN,x.confirmWarehouse(ORDER,xb,TRADE,TRADE_ID).result());
        Mock blocked=new Mock(); blocked.order=CARRIER; JackyunSaleClient bc=client(blocked); List<Stock> bb=bc.baseline(CARRIER); blocked.fault="logistic-blocked";
        fails(() -> bc.createOnce(CARRIER,bb),"LOGISTIC_SCOPE"); check(blocked.creates==0,"blocked logistics dispatched");
        for (Action action : Action.values()) for (boolean malformed : new boolean[]{false,true}) {
            Mock f=new Mock(); JackyunSaleClient fc=client(f); List<Stock> fb=fc.baseline(ORDER);
            if (action != Action.CREATE) fc.createOnce(ORDER,fb);
            if (action == Action.REAUDIT) f.status=1050;
            String method = switch(action) { case CREATE -> "oms.trade.ordercreate"; case CANCEL -> "oms.trade.ordercancel"; case AUDIT -> "oms.trade.audit.pass"; case REAUDIT -> "oms.trade.order.reAudit"; };
            if (malformed) f.malformedMethod=method; else f.rejectMethod=method;
            Checked actionCall = () -> { switch(action) { case CREATE -> fc.createOnce(ORDER,fb); case CANCEL -> fc.cancelOnce(ORDER,fb,TRADE,TRADE_ID); case AUDIT -> fc.auditOnce(ORDER,fb,TRADE,TRADE_ID); case REAUDIT -> fc.reauditOnce(ORDER,fb,TRADE,TRADE_ID); } };
            writeFails(actionCall,action,malformed?WriteOutcome.UNCERTAIN:WriteOutcome.REJECTED);
            fails(actionCall,"CLAIM_DENIED");
            int hits=switch(action) { case CREATE -> f.creates; case CANCEL -> f.cancels; case AUDIT -> f.audits; case REAUDIT -> f.reaudits; }; check(hits==1,"rejected or malformed action repeated");
        }
        Mock edge=new Mock(); JackyunSaleClient ec=client(edge); List<Stock> eb=ec.baseline(ORDER);
        edge.fault="warehouse-offset-only"; fails(() -> ec.createOnce(ORDER,eb),"SCOPE_PAGE"); check(edge.creates==0,"offset dispatched"); edge.fault="warehouse-offset-zero"; fails(() -> ec.createOnce(ORDER,eb),"SCOPE_PAGE");
        edge.fault=""; ec.createOnce(ORDER,eb); edge.fault="bad-trade-id"; expect(State.UNKNOWN,ec.inspect(ORDER,eb,null,null)); check(edge.secondaryLookups==0,"invalid trade used in secondary lookup");
        edge.fault="sale-outer-page"; fails(() -> ec.inspect(ORDER,eb,TRADE,TRADE_ID),"ERP_PAGE_POSITION");
        edge.fault="wms-missing-dispatch"; edge.status=4112; Result missingDispatch=ec.confirmWarehouse(ORDER,eb,TRADE,TRADE_ID).result();
        check(missingDispatch.state()==State.UNKNOWN && "WMS_IDENTITY_OR_STATUS".equals(missingDispatch.diagnostic()),"missing dispatch diagnostic");
        edge.fault="wms-conflicting-status"; expect(State.UNKNOWN,ec.confirmWarehouse(ORDER,eb,TRADE,TRADE_ID).result());
        edge.fault="wms-position"; edge.status=4112; expect(State.UNKNOWN,ec.confirmWarehouse(ORDER,eb,TRADE,TRADE_ID).result()); edge.fault="wms-zero-total"; expect(State.UNKNOWN,ec.confirmWarehouse(ORDER,eb,TRADE,TRADE_ID).result());
        Mock error=new Mock(); JackyunSaleClient er=client(error); List<Stock> rb=er.baseline(ORDER); er.createOnce(ORDER,rb); error.status=1050; error.fault="reaudit-error"; writeFails(() -> er.reauditOnce(ORDER,rb,TRADE,TRADE_ID),Action.REAUDIT,WriteOutcome.UNCERTAIN);
        Mock conflict=new Mock(); JackyunSaleClient conflictClient=client(conflict); List<Stock> conflictBase=conflictClient.baseline(ORDER); conflictClient.createOnce(ORDER,conflictBase); conflict.fault="cancel-conflict"; writeFails(() -> conflictClient.cancelOnce(ORDER,conflictBase,TRADE,TRADE_ID),Action.CANCEL,WriteOutcome.UNCERTAIN);
        String dir=System.getenv("JKY_PROJECTIONS");
        if (dir != null && !dir.isBlank()) {
            java.nio.file.Path root=java.nio.file.Path.of(dir); Mock raw=new Mock();
            JsonNode wh=J.readTree(root.resolve("warehouse.json").toFile()), ch=J.readTree(root.resolve("channel.json").toFile()), log=J.readTree(root.resolve("logistic.json").toFile());
            JsonNode mw=raw.raw("erp.warehouse.get",J.createObjectNode().put("pageIndex",0)).at("/result/data/warehouseInfo/0");
            JsonNode ms=raw.raw("erp.sales.get",J.createObjectNode().put("pageIndex",0)).at("/result/data/salesChannelInfo/0");
            JsonNode ml=raw.raw("erp.logistic.get",J.createObjectNode().put("pageIndex",0)).at("/result/data/logisticInfo/0");
            for (String k : List.of("warehouseCode","warehouseId","warehouseCompanyCode","warehouseDepartCode","isBlockup","isDelete")) check(wh.path(k).equals(mw.path(k)),"warehouse projection "+k);
            for (String k : List.of("channelId","channelCode","channelName","channelType","warehouseCode","companyCode","departCode")) check(ch.path(k).equals(ms.path(k)),"channel projection "+k);
            for (String k : List.of("logisticCode","logisticName","warehouseId","expressCode","interfaceId","interfaceName","printType","isBlockup","isDelete")) check(log.path(k).equals(ml.path(k)),"logistics projection "+k);
            JsonNode sample=J.readTree(root.resolve("extra-stock-0.json").toFile()).at("/result/data/goodsStockQuantity/0");
            JsonNode synthetic=raw.raw("erp.stockquantity.get",J.createObjectNode().put("goodsNo",ITEM2.goodsNo())).at("/result/data/goodsStockQuantity/0");
            for (String k : List.of("quantityId","warehouseId","warehouseCode","goodsId","skuId","goodsNo","skuBarcode","unitName","currentQuantity","useQuantity","lockedQuantity","reserveQuantity")) check(sample.path(k).isNumber() && synthetic.path(k).isNumber() ? sample.path(k).decimalValue().compareTo(synthetic.path(k).decimalValue())==0 : sample.path(k).equals(synthetic.path(k)),"stock projection "+k);
        }
        System.out.println("jky_sale mocked cases passed");
    }
}
