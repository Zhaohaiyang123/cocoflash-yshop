import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;

public class ParcelFixtureTest {
    static final ObjectMapper J = new ObjectMapper();
    static ObjectNode response(ArrayNode rows) { ObjectNode r=J.createObjectNode().put("code",200); r.putObject("result").put("contextId","receipt").set("data",rows); return r; }
    static ObjectNode oms(String id,String tracking) { return J.createObjectNode().put("tradeNo","SALE").put("packNo",id).put("mainPostid",tracking) .put("logisticName","carrier").put("sellCount",id.equals("P1") ? 1 : 2).put("consignTime","1735689600000"); }
    static ObjectNode wms(String id,String tracking,int qty) { ObjectNode p=J.createObjectNode().put("orderNo","JOB").put("relNo","SALE").put("packNo",id).put("logisticNo",tracking).put("logisticName","carrier").put("finishTime","2025-01-01 08:00:00"); p.putArray("packDetailList").addObject().put("packNo",id).put("skuId","SKU").put("unitName","box").put("packCount",qty).put("batchNo","LOT"); return p; }
    static ObjectNode job() { ObjectNode j = J.createObjectNode().put("orderNo","JOB").put("erporderNo","SALE").put("platOrderNo","SOURCE").put("warehouseId","0002").put("shopId","0001").put("warehouseCode","CF0002W261201").put("packAmount",2).put("orderStatus",7).put("finishTime","2025-01-01 08:00:00"); j.putArray("goodsDetail").addObject().put("skuId","SKU").put("unit","box").put("goodsNo","GOODS").put("skuBarcode","BARCODE").put("skuName","NAME").put("sellCount",3).putNull("actualCount"); return j; }
    static JackyunParcelReader.Scope scope() { return new JackyunParcelReader.Scope("SOURCE","SALE","0002","CF0002W261201","0001","2025-01-01 00:00:00","2025-02-01 00:00:00",Set.of("JOB"),Map.of("SKU",new JackyunParcelReader.Original(3,"box","GOODS","BARCODE","NAME"))); }
    static void check(boolean c, String s) { if(!c) throw new AssertionError(s); }
    static JackyunParcelNormalizer.Result read(ObjectNode oms,ObjectNode jobs,ObjectNode wms) { return new JackyunParcelReader((method, body) -> switch(method) { case "oms.trade.package.querylist" -> oms; case "wms.order.query-info" -> jobs; case "wms.order.packlist" -> wms; default -> throw new AssertionError(method); }).read(scope()); }
    public static void main(String[] args) throws Exception {
        ObjectNode o=response(J.createArrayNode().add(oms("P1","T1")).add(oms("P2","T2")));
        ObjectNode j=response(J.createArrayNode().add(job()));
        ObjectNode w=response(J.createArrayNode().add(wms("P1","T1",1)).add(wms("P2","T2",2)));
        var good=read(o,j,w); check(good.status()==JackyunParcelNormalizer.Status.COMPLETE && good.parcels().size()==2 && good.parcels().stream().allMatch(p -> p.dispatch()==JackyunParcelNormalizer.Dispatch.DISPATCHED),"two waybills");
        ObjectNode badDate=w.deepCopy(); ((ObjectNode)badDate.at("/result/data/0")).put("finishTime","2025-02-30 08:00:00");
        var singleUntrusted=read(o,j,badDate);
        check(singleUntrusted.shipment()==JackyunParcelNormalizer.Shipment.UNKNOWN && singleUntrusted.trustedPacks().equals(Set.of("P2")),"one malformed parcel retains only independently matched peer");
        ObjectNode missing=w.deepCopy(); ((ObjectNode)missing.at("/result/data/1")).remove("packDetailList"); var partial=read(o,j,missing); check(partial.status()==JackyunParcelNormalizer.Status.PARTIAL && partial.parcels().size()==2 && partial.parcels().get(1).tracking().equals("T2"),"preserve missing detail waybill");
        ObjectNode blank=w.deepCopy(); ((ObjectNode)blank.at("/result/data/1")).put("logisticNo","").remove("finishTime"); ObjectNode blankOms=o.deepCopy(); ((ObjectNode)blankOms.at("/result/data/1")).put("mainPostid","").remove("consignTime"); var b=read(blankOms,j,blank); check(b.status()!=JackyunParcelNormalizer.Status.COMPLETE && b.parcels().get(1).dispatch()==JackyunParcelNormalizer.Dispatch.UNKNOWN,"blank package");
        ObjectNode threeO=o.deepCopy(); ((ArrayNode)threeO.at("/result/data")).add(J.createObjectNode().put("tradeNo","SALE").put("packNo","BLANK").put("mainPostid","").put("logisticName","carrier"));
        ObjectNode threeW=w.deepCopy(); ObjectNode emptyPack=J.createObjectNode().put("orderNo","JOB").put("relNo","SALE").put("packNo","BLANK").put("logisticNo","").put("logisticName","carrier");
        emptyPack.putArray("packDetailList"); ((ArrayNode)threeW.at("/result/data")).add(emptyPack);
        var three=read(threeO,j,threeW); check(three.status()==JackyunParcelNormalizer.Status.PARTIAL && three.parcels().size()==3 && three.parcels().get(0).tracking().equals("T1") && three.parcels().get(1).tracking().equals("T2") && three.parcels().get(2).dispatch()==JackyunParcelNormalizer.Dispatch.UNKNOWN,"two waybills and blank");
        ObjectNode e05o=threeO.deepCopy(); ((ObjectNode)e05o.at("/result/data/2")).put("sellCount",0).putNull("consignTime").putNull("goodsList").putNull("packageDetailList");
        ObjectNode e05w=threeW.deepCopy(); ((ObjectNode)e05w.at("/result/data/2")).putNull("finishTime");
        ObjectNode e05j=j.deepCopy(); ((ObjectNode)e05j.at("/result/data/0")).put("packAmount",2);
        var e05=read(e05o,e05j,e05w);
        check(e05.shipment()==JackyunParcelNormalizer.Shipment.SHIPPED && e05.parcels().size()==2 && e05.diagnostics().stream().anyMatch(x -> x.contains("empty prepack")),"verified empty prepack omitted and all boxes shipped");
        ObjectNode wrongCount=e05j.deepCopy(); ((ObjectNode)wrongCount.at("/result/data/0")).put("packAmount",3);
        var uncertain=read(e05o,wrongCount,e05w);
        check(uncertain.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && uncertain.parcels().size()==3,"unproven prepack preserved");
        ObjectNode contradiction=e05o.deepCopy(); ((ObjectNode)contradiction.at("/result/data/2")).put("goodsList","unexpected goods");
        check(read(contradiction,e05j,e05w).parcels().size()==3 && read(contradiction,e05j,e05w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"contradictory prepack preserved");
        ObjectNode pending=e05j.deepCopy(); ((ObjectNode)pending.at("/result/data/0")).put("orderStatus",1);
        var pendingResult=read(e05o,pending,e05w);
        check(pendingResult.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && pendingResult.parcels().stream().filter(x -> x.dispatch()==JackyunParcelNormalizer.Dispatch.DISPATCHED).count()==2 && pendingResult.parcels().size()==3,"actual packages on pending job remain visible");
        var down=new JackyunParcelReader((method, body) -> { if (method.equals("oms.trade.package.querylist")) return o; if (method.equals("wms.order.query-info")) return j; throw new java.io.IOException("unavailable"); }).read(scope());
        check(down.status()==JackyunParcelNormalizer.Status.PARTIAL && down.parcels().size()==2 && down.parcels().get(1).tracking().equals("T2"),"preserve waybills when WMS unavailable");
        ObjectNode foreign=j.deepCopy(); ((ObjectNode)foreign.at("/result/data/0")).put("warehouseId","BAD"); check(read(o,foreign,w).status()!=JackyunParcelNormalizer.Status.COMPLETE,"foreign warehouse");
        ObjectNode bad=o.deepCopy(); ((ObjectNode)bad.at("/result/data/0")).put("tradeNo","OTHER"); check(read(bad,j,w).status()==JackyunParcelNormalizer.Status.CONFLICT,"foreign sale");
        ObjectNode more=w.deepCopy(); ((ObjectNode)more.at("/result/data/1/packDetailList/0")).put("packCount",3); check(read(o,j,more).status()==JackyunParcelNormalizer.Status.CONFLICT,"extra boxes");
        ObjectNode duplicateO=o.deepCopy(); ((ObjectNode)duplicateO.at("/result/data/1")).put("mainPostid","T1"); ObjectNode duplicateW=w.deepCopy(); ((ObjectNode)duplicateW.at("/result/data/1")).put("logisticNo","T1"); check(read(duplicateO,j,duplicateW).status()==JackyunParcelNormalizer.Status.AMBIGUOUS,"repeated waybill");
        ObjectNode page=o.deepCopy(); ((ObjectNode)page.path("result")).putObject("pageInfo").put("total",3).put("hasMore",true); check(read(page,j,w).status()==JackyunParcelNormalizer.Status.PARTIAL,"broken tail");
        ObjectNode developerO=o.deepCopy(), developerJ=j.deepCopy(), developerW=w.deepCopy();
        for (ObjectNode envelope : List.of(developerO,developerJ,developerW)) {
            envelope.putObject("developerInfo").put("private", "fixture");
            ObjectNode result=(ObjectNode)envelope.path("result"); result.putArray("desensitizationItem");
            result.putNull("handlerInfo").putNull("noPrivilegeItem").putNull("pageInfo");
        }
        var developerResult=read(developerO,developerJ,developerW);
        check(developerResult.shipment()==JackyunParcelNormalizer.Shipment.SHIPPED && developerResult.parcels().size()==2 && developerResult.diagnostics().stream().noneMatch(x -> x.contains("fixture")),"informational envelope accepted without exposure");
        ObjectNode nested=e05o.deepCopy(); ((ObjectNode)nested.at("/result/data/2")).putObject("goodsList").put("unexpected",true);
        var nestedResult=read(nested,e05j,e05w); check(nestedResult.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && nestedResult.parcels().size()==3,"structured goods prevent prepack omission");
        ObjectNode emptyObject=e05o.deepCopy(); ((ObjectNode)emptyObject.at("/result/data/2")).putObject("goodsList");
        check(read(emptyObject,e05j,e05w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"malformed empty structured goods rejected");
        ObjectNode absentEmpty=e05o.deepCopy(); ((ObjectNode)absentEmpty.at("/result/data/2")).remove("consignTime");
        check(read(absentEmpty,e05j,e05w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"missing empty prepack evidence rejected");
        ObjectNode invalidIdentity=w.deepCopy(); ((ObjectNode)invalidIdentity.at("/result/data/0/packDetailList/0")).putObject("goodsNo").put("value","GOODS");
        check(read(o,j,invalidIdentity).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"malformed optional identity rejected");
        ObjectNode invalidStatus=j.deepCopy(); ((ObjectNode)invalidStatus.at("/result/data/0")).put("orderStatus","7");
        check(read(o,invalidStatus,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"string job status rejected");
        ObjectNode oneO=o.deepCopy(), oneW=w.deepCopy(); ((ArrayNode)oneO.at("/result/data")).remove(1); ((ArrayNode)oneW.at("/result/data")).remove(1);
        ((ObjectNode)oneO.at("/result/data/0")).put("sellCount",3); ((ObjectNode)oneW.at("/result/data/0/packDetailList/0")).put("packCount",3);
        var missingPackage=read(oneO,j,oneW); check(missingPackage.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && missingPackage.diagnostics().contains("job package count mismatch") && missingPackage.parcels().size()==1,"job count detects omitted parcel even if boxes match");
        ObjectNode huge=j.deepCopy(); ((ObjectNode)huge.path("result")).putObject("pageInfo").put("total",4294967297L);
        check(read(o,huge,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"huge page total rejected");
        ObjectNode stringQuantity=o.deepCopy(); ((ObjectNode)stringQuantity.at("/result/data/1")).put("sellCount","0");
        var stringResult=read(stringQuantity,j,w); check(stringResult.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && stringResult.diagnostics().stream().anyMatch(x -> x.contains("invalid OMS package total")),"string OMS quantity rejected");
        for (JsonNode invalid : List.of(J.getNodeFactory().textNode("2"), J.getNodeFactory().numberNode(2.0), J.getNodeFactory().numberNode(4294967298L), J.getNodeFactory().numberNode(-1))) {
            ObjectNode badCount=j.deepCopy(); ((ObjectNode)badCount.at("/result/data/0")).set("packAmount", invalid);
            check(read(o,badCount,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"invalid job count rejected");
        }
        ObjectNode absentCount=j.deepCopy(); ((ObjectNode)absentCount.at("/result/data/0")).remove("packAmount"); check(read(o,absentCount,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"missing job count rejected");
        ObjectNode overCount=j.deepCopy(); ((ObjectNode)overCount.at("/result/data/0")).put("packAmount",3); check(read(o,overCount,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"declared extra package rejected");
        ObjectNode fewerCount=j.deepCopy(); ((ObjectNode)fewerCount.at("/result/data/0")).put("packAmount",1); check(read(o,fewerCount,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"declared fewer packages rejected");
        for (JsonNode invalid : List.of(J.getNodeFactory().textNode("1"), J.getNodeFactory().numberNode(1.0), J.getNodeFactory().numberNode(4294967297L), J.getNodeFactory().numberNode(-1))) {
            ObjectNode badQty=w.deepCopy(); ((ObjectNode)badQty.at("/result/data/0/packDetailList/0")).set("packCount",invalid);
            check(read(o,j,badQty).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"invalid WMS quantity rejected");
        }
        for (JsonNode invalid : List.of(J.getNodeFactory().textNode("1"), J.getNodeFactory().numberNode(1.0), J.getNodeFactory().numberNode(4294967297L), J.getNodeFactory().numberNode(-1))) {
            ObjectNode badPage=j.deepCopy(); ((ObjectNode)badPage.path("result")).putObject("pageInfo").set("total",invalid);
            check(read(o,badPage,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"invalid total rejected");
        }
        ObjectNode badOffset=j.deepCopy(); ((ObjectNode)badOffset.path("result")).putObject("pageInfo").put("total",1).put("offset","0"); check(read(o,badOffset,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"page offset string rejected");
        ObjectNode badSize=j.deepCopy(); ((ObjectNode)badSize.path("result")).putObject("pageInfo").put("total",1).put("pageSize",0); check(read(o,badSize,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"bad page size rejected");
        ObjectNode moreMetadata=o.deepCopy(); ((ObjectNode)moreMetadata.path("result")).put("total",3); check(read(moreMetadata,j,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"unrecognized total rejected");
        ObjectNode privilege=o.deepCopy(); ((ObjectNode)privilege.path("result")).putArray("noPrivilegeItem").add("waybill"); check(read(privilege,j,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"privilege denial rejected");
        ObjectNode cursor=o.deepCopy(); ((ObjectNode)cursor.path("result")).putObject("scrollId").put("more",true); check(read(cursor,j,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"malformed cursor rejected");
        ObjectNode receipt=o.deepCopy(); ((ObjectNode)receipt.path("result")).remove("contextId"); check(read(receipt,j,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"missing receipt identity rejected");
        ObjectNode absentData=w.deepCopy(); ((ObjectNode)absentData.path("result")).remove("data"); var noData=read(o,j,absentData); check(noData.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && noData.parcels().size()==2,"missing WMS data retains OMS tracking");
        ObjectNode duplicateJob=j.deepCopy(); ((ArrayNode)duplicateJob.at("/result/data")).add(job()); check(read(o,duplicateJob,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"duplicate job rejected");
        ObjectNode missingLine=w.deepCopy(); ((ObjectNode)missingLine.at("/result/data/1")).putArray("packDetailList");
        ((ObjectNode)missingLine.at("/result/data/0/packDetailList/0")).put("packCount",3); ObjectNode matchingO=o.deepCopy(); ((ObjectNode)matchingO.at("/result/data/0")).put("sellCount",3);
        check(read(matchingO,j,missingLine).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"missing dispatched line cannot be masked by other boxes");
        ObjectNode wrongJob=j.deepCopy(); ((ObjectNode)wrongJob.at("/result/data/0")).put("orderNo","OTHER"); check(read(o,wrongJob,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"unauthorized job");
        ObjectNode wrongSku=j.deepCopy(); ((ObjectNode)wrongSku.at("/result/data/0/goodsDetail/0")).put("skuId","FOREIGN"); check(read(o,wrongSku,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"foreign job sku");
        ObjectNode zeroActual=j.deepCopy(); ((ObjectNode)zeroActual.at("/result/data/0/goodsDetail/0")).put("actualCount",0); check(read(o,zeroActual,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"explicit zero conflicts with packed");
        ObjectNode wrongVariety=o.deepCopy(); ((ObjectNode)wrongVariety.at("/result/data/0")).put("breedCount",0); check(read(wrongVariety,j,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"variety count conflict");
        ObjectNode dupJobLine=j.deepCopy(); ((ArrayNode)dupJobLine.at("/result/data/0/goodsDetail")).add(dupJobLine.at("/result/data/0/goodsDetail/0").deepCopy()); check(read(o,dupJobLine,w).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"duplicate job line");
        ObjectNode chronology=w.deepCopy(); ((ObjectNode)chronology.at("/result/data/0")).put("sendTime","2024-12-31 00:00:00"); check(read(o,j,chronology).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"invalid chronology");
        ObjectNode partialO=o.deepCopy(), partialW=w.deepCopy(), partialJ=j.deepCopy(); ((ArrayNode)partialO.at("/result/data")).remove(1); ((ArrayNode)partialW.at("/result/data")).remove(1); ((ObjectNode)partialJ.at("/result/data/0")).put("packAmount",1); var partialShipment=read(partialO,partialJ,partialW); check(partialShipment.shipment()==JackyunParcelNormalizer.Shipment.PARTIAL,"verified partial shipment");
        ObjectNode duplicateLine=w.deepCopy(); ((ArrayNode)duplicateLine.at("/result/data/0/packDetailList")).add(duplicateLine.at("/result/data/0/packDetailList/0").deepCopy()); check(read(o,j,duplicateLine).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"duplicate package line");
        ObjectNode sentinel=w.deepCopy(); ((ObjectNode)sentinel.at("/result/data/0/packDetailList/0")).put("batchNo","null"); check(read(o,j,sentinel).parcels().get(0).lines().get(0).lot()==null,"sentinel lot remains unknown");
        ObjectNode sentinelO=o.deepCopy(), sentinelW=w.deepCopy(); ((ObjectNode)sentinelO.at("/result/data/0")).put("mainPostid","null"); ((ObjectNode)sentinelW.at("/result/data/0")).put("logisticNo","null"); check(read(sentinelO,j,sentinelW).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && read(sentinelO,j,sentinelW).parcels().get(0).dispatch()!=JackyunParcelNormalizer.Dispatch.DISPATCHED,"sentinel tracking rejected");
        JsonNode liveOms=J.readTree(java.nio.file.Files.readString(java.nio.file.Path.of(args[0], "warehouse-oms.json")));
        JsonNode liveJob=J.readTree(java.nio.file.Files.readString(java.nio.file.Path.of(args[0], "warehouse-jobs.json")));
        JsonNode livePack=J.readTree(java.nio.file.Files.readString(java.nio.file.Path.of(args[0], "warehouse-packs.json")));
        var liveScope=new JackyunParcelReader.Scope("ID3","ID2","2625123451488633856","CF0002W261201","2625123664451371264","2026-12-02 00:00:00","2026-12-03 00:00:00",Set.of("ID6"),Map.of("2625772476018492801",new JackyunParcelReader.Original(1,"盒","CFWHGD26191A4","CFWHBD26191A4","仓配联调规格")));
        var live=new JackyunParcelReader((method, body) -> switch(method) {
            case "oms.trade.package.querylist" -> { check(body.path("tradeNos").isArray() && body.path("tradeNos").size()==1 && body.path("tradeNos").get(0).asText().equals("ID2") && body.path("startConsignTime").asText().equals(liveScope.start()),"wire OMS request"); yield liveOms; }
            case "wms.order.query-info" -> { check(body.path("erpOrderNo").asText().equals("ID2"),"wire job request"); yield liveJob; }
            case "wms.order.packlist" -> { check(body.path("orderNo").asText().equals("ID6"),"wire pack request"); yield livePack; }
            default -> throw new AssertionError(method);
        }).read(liveScope);
        check(live.status()==JackyunParcelNormalizer.Status.PARTIAL && live.parcels().size()==1 && live.parcels().get(0).dispatch()==JackyunParcelNormalizer.Dispatch.DISPATCHED && live.parcels().get(0).lines().size()==1 && live.parcels().get(0).lines().get(0).lot()==null && live.parcels().get(0).lines().get(0).boxes().intValueExact()==1,"sanitized source shape and unknown lot");
        var ambiguousScope=new JackyunParcelReader.Scope("ID3","ID2","2625123451488633856","CF0002W261201","2625123664451371264","2026-12-02 00:00:00","2026-12-03 00:00:00",Set.of("ID6"),Map.of("SKU1",new JackyunParcelReader.Original(1,"盒","CFWHGD26191A4","CFWHBD26191A4","仓配联调规格"),"SKU2",new JackyunParcelReader.Original(1,"盒","CFWHGD26191A4","CFWHBD26191A4","仓配联调规格")));
        var ambiguous=JackyunParcelNormalizer.normalize(ambiguousScope,liveOms,liveJob,Map.of("ID6",livePack));
        check(ambiguous.status()!=JackyunParcelNormalizer.Status.COMPLETE && ambiguous.parcels().get(0).lines().isEmpty() && ambiguous.parcels().get(0).tracking()!=null,"ambiguous fallback preserves tracking");
        JsonNode splitO=J.readTree(java.nio.file.Files.readString(java.nio.file.Path.of(args[0], "split-oms.json")));
        JsonNode splitJ=J.readTree(java.nio.file.Files.readString(java.nio.file.Path.of(args[0], "split-jobs.json")));
        JsonNode splitW=J.readTree(java.nio.file.Files.readString(java.nio.file.Path.of(args[0], "split-packs.json")));
        var splitScope=new JackyunParcelReader.Scope("ID3","ID2","2625123451488633856","CF0002W261201","2625123664451371264","2026-12-07 00:00:00","2026-12-08 00:00:00",Set.of("ID10"),Map.of("2629076637729162753",new JackyunParcelReader.Original(2,"盒","CFMT261207D","CFMT261207DB","12 月 7 日分包接续 D 盒"),"2629076637729162755",new JackyunParcelReader.Original(1,"盒","CFMT261207E","CFMT261207EB","12 月 7 日分包接续 E 盒")));
        var split=JackyunParcelNormalizer.normalize(splitScope,splitO,splitJ,Map.of("ID10",splitW));
        check(split.shipment()==JackyunParcelNormalizer.Shipment.SHIPPED && split.parcels().size()==2 && split.parcels().stream().flatMap(p -> p.lines().stream()).allMatch(l -> l.lot()==null),"real split and missing lots: " + split);
        ObjectNode noBlankO=((ObjectNode)splitO).deepCopy(), noBlankW=((ObjectNode)splitW).deepCopy();
        ((ArrayNode)noBlankO.at("/result/data")).remove(1); ((ArrayNode)noBlankW.at("/result/data")).remove(1);
        var noBlank=JackyunParcelNormalizer.normalize(splitScope,noBlankO,splitJ,Map.of("ID10",noBlankW));
        check(noBlank.shipment()==JackyunParcelNormalizer.Shipment.SHIPPED && noBlank.parcels().size()==2,"complete without placeholder");
        ObjectNode pendingSplit=((ObjectNode)splitJ).deepCopy(); ((ObjectNode)pendingSplit.at("/result/data/0")).put("orderStatus",1);
        var pendingNoBlank=JackyunParcelNormalizer.normalize(splitScope,noBlankO,pendingSplit,Map.of("ID10",noBlankW));
        check(pendingNoBlank.shipment()==JackyunParcelNormalizer.Shipment.PARTIAL && pendingNoBlank.parcels().size()==2 && pendingNoBlank.diagnostics().contains("job completion unproven"),"pending cannot prove full shipment without placeholder");
        for (JsonNode badVariety : List.of(J.createArrayNode(), J.createObjectNode(), J.getNodeFactory().textNode(""), J.getNodeFactory().textNode("1"), J.getNodeFactory().numberNode(-1))) {
            ObjectNode malformed=noBlankO.deepCopy(); ((ObjectNode)malformed.at("/result/data/0")).set("breedCount",badVariety);
            var r=JackyunParcelNormalizer.normalize(splitScope,malformed,splitJ,Map.of("ID10",noBlankW));
            check(r.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && r.diagnostics().stream().anyMatch(x -> x.contains("invalid breedCount")),"typed variety required");
        }
        ObjectNode packageLate=noBlankW.deepCopy(); ((ObjectNode)packageLate.at("/result/data/0")).put("gmtCreate","2026-12-07 11:05:00");
        var late=JackyunParcelNormalizer.normalize(splitScope,noBlankO,splitJ,Map.of("ID10",packageLate));
        check(late.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && late.parcels().size()==2 && late.parcels().get(0).dispatch()!=JackyunParcelNormalizer.Dispatch.DISPATCHED && late.diagnostics().stream().anyMatch(x -> x.contains("invalid shipment chronology")),"package creation chronology");
        ObjectNode senderEarly=((ObjectNode)splitJ).deepCopy(); ((ObjectNode)senderEarly.at("/result/data/0")).put("sendTime","2026-12-07 10:47:00");
        var early=JackyunParcelNormalizer.normalize(splitScope,noBlankO,senderEarly,Map.of("ID10",noBlankW));
        check(early.shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED && early.parcels().size()==2 && early.diagnostics().stream().anyMatch(x -> x.contains("invalid shipment chronology")),"job sender chronology");
        ObjectNode missingTimes=((ObjectNode)splitJ).deepCopy(); ((ObjectNode)missingTimes.at("/result/data/0")).remove(List.of("gmtCreate","packTime","finishTime","sendTime"));
        ObjectNode missingPackTimes=noBlankW.deepCopy(); for (JsonNode row : missingPackTimes.at("/result/data")) ((ObjectNode)row).remove("gmtCreate");
        check(JackyunParcelNormalizer.normalize(splitScope,noBlankO,missingTimes,Map.of("ID10",missingPackTimes)).shipment()==JackyunParcelNormalizer.Shipment.SHIPPED,"missing optional times not invented");
        ObjectNode gapTimes=((ObjectNode)splitJ).deepCopy(); ((ObjectNode)gapTimes.at("/result/data/0")).remove("finishTime"); ((ObjectNode)gapTimes.at("/result/data/0")).put("packTime","2026-12-07 11:05:00");
        check(JackyunParcelNormalizer.normalize(splitScope,noBlankO,gapTimes,Map.of("ID10",noBlankW)).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"remaining timestamps compared when intermediate time missing");
        ObjectNode invalidTime=((ObjectNode)splitJ).deepCopy(); ((ObjectNode)invalidTime.at("/result/data/0")).putArray("sendTime");
        check(JackyunParcelNormalizer.normalize(splitScope,noBlankO,invalidTime,Map.of("ID10",noBlankW)).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"malformed supplied time rejected");
        for(String invalid : List.of("2026-02-30 11:04:30", "2026-11-31 10:48:02", "2026-12-07 24:00:00", "1735689600", "999999999999999999999999")) {
            ObjectNode broken=((ObjectNode)splitJ).deepCopy(); ((ObjectNode)broken.at("/result/data/0")).put("gmtCreate",invalid);
            check(JackyunParcelNormalizer.normalize(splitScope,noBlankO,broken,Map.of("ID10",noBlankW)).shipment()!=JackyunParcelNormalizer.Shipment.SHIPPED,"invalid time rejected: "+invalid);
        }
        try { new JackyunParcelReader.Scope("S","T","W","C","H","2026-02-30 00:00:00","2026-03-01 00:00:00",Set.of("J"),Map.of("K",new JackyunParcelReader.Original(1,"box","G","B","N"))); throw new AssertionError("invalid window accepted"); }
        catch(IllegalArgumentException expected) { }
        new JackyunParcelReader.Scope("S","T","W","C","H","2024-02-29 00:00:00","2024-03-01 00:00:00",Set.of("J"),Map.of("K",new JackyunParcelReader.Original(1,"box","G","B","N")));
        System.out.println("parcel original and correction controls passed");
    }
}
