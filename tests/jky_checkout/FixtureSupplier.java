package co.yixiang.yshop.module.order.service.cocoflash.jackyun;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunTestManifest;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.math.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
/** Test system with no network. Joins server-issued immutable identifiers rather than trusting the client. */
public final class FixtureSupplier implements JackyunTradeService.Transport {
 final ObjectMapper J=new ObjectMapper();
 final Path samples;
 final Map<String,Row> byOriginal=new LinkedHashMap<>();
 final Map<String,Row> bySale=new LinkedHashMap<>();
 final Map<String,Integer> held=new HashMap<>();
 final Map<String,Integer> inventory=new HashMap<>();
 final Map<String,Map<String,Integer>> actions=new LinkedHashMap<>();
 final List<String> methods=new ArrayList<>();
 boolean omitSecondLine,skipLastStockPage,wrongWms,wrongTotal,dropCreate,dropAudit,dropCancel,dropSubmit,carryPending;
 boolean failRead, rejected, noWms, lossBeforeCreate, oneReadLost,partial;
 String failAfterCommit;
 Runnable beforeDispatch;
 record Row(ObjectNode data,String source,String sale,String tradeId,String job){}
 public FixtureSupplier(Path base){samples=base;}
 static void check(boolean x,String msg){if(!x)throw new AssertionError(msg);}
 ObjectNode o(){return J.createObjectNode();}
 ObjectNode file(String name)throws IOException{return (ObjectNode)J.readTree(samples.resolve(name+".json").toFile());}
 ObjectNode result(JsonNode data){var r=o().put("code",200);r.putObject("result").set("data",data);return r;}
 void checkIO(String m){
  check(!TransactionSynchronizationManager.isActualTransactionActive(),"network inside a local transaction "+m);
  methods.add(m);
 }
 String sole(JsonNode x){if(!x.isArray())return x.asText();check(x.size()==1,"single original action");return x.path(0).asText();}
 ObjectNode page(ObjectNode query,String key,ObjectNode row){
   var data=o();var rows=data.putArray(key);if(query.path("pageIndex").asInt(-1)==0)rows.add(row);
   return result(data).put("subCode","0030010042").put("msg","查询成功");
 }
 ObjectNode lookup(ObjectNode query)throws IOException{
  String number=query.path("goodsNo").asText();
  check(Set.of("CFH5NG261202A","CFMT261207A","CFMT261207B").contains(number),"approved published SKU only");
  String f=number.equals("CFH5NG261202A")?"extra":number;
  var sample=file(f+"-stock-0");var row=(ObjectNode)sample.at("/result/data/goodsStockQuantity/0");
  check(row.path("skuBarcode").equals(query.path("skuBarcode"))&&row.path("warehouseCode").equals(query.path("warehouseCode")),"same warehouse and barcode");
  long current=inventory.getOrDefault(number,row.path("currentQuantity").asInt());long reserved=held.getOrDefault(number,0);
  check(current>=reserved,"no negative stock");
  row.put("currentQuantity",current).put("lockedQuantity",reserved).put("useQuantity",current-reserved);
  var p=page(query,"goodsStockQuantity",row);
  if(skipLastStockPage&&query.path("pageIndex").asInt()==1)throw new IOException("FIXTURE_STOCK_PAGE");
  return p;
 }
 public synchronized JsonNode call(String method,ObjectNode body)throws IOException{
   checkIO(method); if(failRead||oneReadLost){oneReadLost=false;throw new IOException("FIXTURE_UNAVAILABLE");}
   switch(method){
   case "erp.warehouse.get":return page(body,"warehouseInfo",file("warehouse"));
   case "erp.sales.get":return page(body,"salesChannelInfo",file("channel"));
   case "erp.logistic.get":return page(body,"logisticInfo",file("logistic"));
   case "erp.stockquantity.get":return lookup(body);
   case "oms.trade.countget":return result(IntNode.valueOf(byOriginal.containsKey(body.path("sourceTradeNos").asText())?1:0)).put("subCode","1000000000").put("msg","success");
   case "oms.trade.fullinfoget":{
      var row=body.has("tradeNo")?bySale.get(body.path("tradeNo").asText()):byOriginal.get(body.path("sourceTradeNos").asText());
      var data=o();var a=data.putArray("trades");if(row!=null){var r=row.data().deepCopy();
        if(omitSecondLine)((ArrayNode)r.path("goodsDetail")).remove(1);
        if(wrongTotal)r.put("payment",new BigDecimal("0.01"));
        a.add(r);}
      data.put("totalResults",a.size());return result(data);
    }
    case "wms.order.query-info":{
     var row=bySale.get(body.path("erpOrderNo").asText());var list=J.createArrayNode();
     if(row!=null&&row.data().path("tradeStatus").asInt()==4112&&!noWms){
      var j=list.addObject().put("erporderNo",row.sale()).put("platOrderNo",row.source()).put("orderNo",row.job())
             .put("shopId","2625123664451371264").put("warehouseId",wrongWms?"WRONG":"2625123451488633856")
             .put("warehouseCode","CF0002W261201").put("orderStatus",1).put("orderStatusName","待配货")
             .putNull("finishTime").putNull("sendTime");
      var details=j.putArray("goodsDetail");
      for(var l:row.data().path("goodsDetail")){
       var s=article(l.path("goodsNo").asText());
       details.addObject().put("skuId",s.skuId()).put("goodsNo",s.goodsCode()).put("skuBarcode",s.barcode()).put("unit","盒").put("sellCount",l.path("sellCount").asInt()).putNull("actualCount");
      }
     }
     return result(list).put("msg","操作成功");
    }
    default:throw new AssertionError("unsupported fixture read "+method);
   }
 }
 JackyunTestManifest.Article article(String code){
   return JackyunTestManifest.articles().stream().filter(a->a.goodsCode().equals(code)).findFirst().orElseThrow();
 }
 public synchronized JsonNode authorizedCall(String method,ObjectNode b,String original,String trade)throws IOException{
  checkIO(method);if(beforeDispatch!=null){Runnable x=beforeDispatch;beforeDispatch=null;x.run();}
  check(actions.computeIfAbsent(original,x->new TreeMap<>()).merge(method,1,Integer::sum)==1,"DUPLICATE "+method);
  if(rejected)return o().put("code",400);
  boolean create=method.equals("oms.trade.ordercreate");Row record=byOriginal.get(original);
  var response=o();
  if(create){
    if(lossBeforeCreate)throw new IOException("FIXTURE_MISSING");
    check(trade==null&&record==null,"must create once");
    var request=(ObjectNode)b.path("tradeOrder");
    check(request.path("onlineTradeNo").asText().equals(original)&&request.path("customerAccount").asText().equals("CFTEST-"+original),"mapped original");
    check(request.path("receiverName").asText().equals("内部样品勿承运")&&request.path("mobile").asText().equals("00000000000")&&request.path("address").asText().equals("内部测试地址，禁止配送"),"no personal data");
    check(request.path("logisticType").asInt()==6&&request.path("logisticName").asText().equals("可可闪电0002合成联调勿承运")&&request.path("payStatus").asInt()==0,"unpaid internal original");
    String sale="JYSIM"+original,id="81"+original.substring(Math.max(0,original.length()-15));
    var data=request.deepCopy().put("tradeStatus",1010).put("shopId","2625123664451371264").put("warehouseId","2625123451488633856").put("chargeCurrencyCode","CNY").put("tradeNo",sale).put("tradeId",id);
    var items=data.putArray("goodsDetail");
    int idx=0;
    for(var x:request.path("tradeOrderDetails")){
      var l=(ObjectNode)x;var a=article(l.path("goodsNo").asText());
      check(l.path("barcode").asText().equals(a.barcode()),"barcode");
      int boxes=l.path("sellCount").intValue();
      items.add(l.deepCopy().put("specId",a.skuId()).put("goodsId",a.goodsId()).put("inventoryWarehouseId","2625123451488633856"));
      if(!partial || idx==0)held.merge(a.goodsCode(),boxes,Integer::sum);
      idx++;
    }
    record=new Row(data,original,sale,id,"S"+id);byOriginal.put(original,record);bySale.put(sale,record);
    response.putObject("tradeOrder").put("tradeNo",sale);
    if(dropCreate)throw new IOException("FIXTURE_LOST_CREATE");
  }else{
    check(record!=null&&trade!=null&&record.sale().equals(trade)&&trade.equals(sole(b.path("tradeNos"))),"same original action "+method);
    var row=record.data(); int previous=row.path("tradeStatus").asInt();
    switch(method){
      case "oms.trade.ordercancel":check(previous==1010,"cancel before approval");row.put("tradeStatus",5010);for(var x:row.path("goodsDetail"))held.computeIfPresent(x.path("goodsNo").asText(),(k,v)->Math.max(0,v-x.path("sellCount").asInt()));
       response.put("succees",true).putArray("failedResults");if(dropCancel)throw new IOException("FIXTURE_LOST_CANCEL");break;
      case "oms.trade.audit.pass":check(previous==1010,"first approval only");if(!carryPending)row.put("tradeStatus",1050);response.put("success",true);if(dropAudit)throw new IOException("FIXTURE_LOST_REVIEW");break;
      case "oms.trade.order.reAudit":check(previous==1050,"second approval in sequence");row.put("tradeStatus",4112);if(dropSubmit)throw new IOException("FIXTURE_LOST_SUBMISSION");break;
      default:throw new AssertionError("unsupported provider act "+method);
    }
  }
  if(method.equals(failAfterCommit)){failAfterCommit=null;oneReadLost=true;throw new IOException("OFFLINE_AFTER_APPLY");}
  return result(response);
 }
}
