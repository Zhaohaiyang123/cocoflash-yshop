package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/** Constructs the single-job scope from the native original and accepted 022 journal. */
public final class JackyunShipmentLedgerScope implements JackyunShipmentBook.ScopeResolver {
    private static final ObjectMapper JSON=new ObjectMapper();
    @FunctionalInterface public interface WmsWitness {
        boolean matches(Connection connection, String sourceNo, String tradeNo, String tradeId, String jobNo, Timestamp observedAt) throws Exception;
    }
    private final String start,end;
    private final WmsWitness witness;
    public JackyunShipmentLedgerScope(String start,String end,WmsWitness witness) { this.start=start; this.end=end; this.witness=Objects.requireNonNull(witness); }
    private static String required(JsonNode node,String field) throws IOException {
        JsonNode n=node.path(field); if(!n.isTextual() || n.asText().isBlank()) throw new IOException("LEDGER_FIELD_"+field); return n.asText();
    }
    private static long number(JsonNode node,String field) throws IOException {
        JsonNode n=node.path(field); if(!n.isIntegralNumber() || !n.canConvertToLong()) throw new IOException("LEDGER_FIELD_"+field); return n.longValue();
    }
    public JackyunParcelReader.Scope resolve(Connection c,long tenant,long member,String order) throws Exception {
        JsonNode sale, snapshot; String trade,job,tradeId; Timestamp observedAt;
        try(PreparedStatement p=c.prepareStatement("SELECT s.order_json,s.trade_no,s.wms_job_no,s.trade_id,s.wms_observed_at,o.snapshot_json FROM cocoflash_purchase_order o JOIN cocoflash_jky_sale s ON s.source_no=o.order_no WHERE o.order_no=? AND o.tenant_id=? AND o.member_id=? AND s.phase='WAREHOUSE_CONFIRMED' FOR UPDATE")) {
            p.setString(1,order); p.setLong(2,tenant); p.setLong(3,member);
            try(ResultSet r=p.executeQuery()) { if(!r.next()) throw new IOException("LEDGER_ORIGINAL_UNAVAILABLE"); sale=JSON.readTree(r.getString(1)); trade=r.getString(2); job=r.getString(3); tradeId=r.getString(4); observedAt=r.getTimestamp(5); snapshot=JSON.readTree(r.getString(6)); }
        }
        if(!order.equals(required(sale,"source")) || trade==null || trade.isBlank() || job==null || job.isBlank()) throw new IOException("LEDGER_IDENTITY_MISMATCH");
        if(tradeId==null || tradeId.isBlank() || observedAt==null || !witness.matches(c,order,trade,tradeId,job,observedAt)) throw new IOException("LEDGER_WMS_WITNESS_MISSING");
        String shop=required(sale,"shopId"),warehouse=required(sale,"warehouseId");
        if(!"2625123664451371264".equals(shop) || !"2625123451488633856".equals(warehouse) || !"可可闪电0002流程联调".equals(required(sale,"shopName"))) throw new IOException("LEDGER_SOURCE_UNAPPROVED");
        JsonNode salesLines=sale.path("lines"); if(!salesLines.isArray() || salesLines.isEmpty()) throw new IOException("LEDGER_LINES_MISSING");
        Map<String,JsonNode> lines=new HashMap<>();
        for(JsonNode line:salesLines) if(lines.put(required(line,"sourceLine"),line)!=null) throw new IOException("LEDGER_LINE_DUPLICATE");
        JsonNode snapshotLines=snapshot.path("lines");
        if(!snapshotLines.isArray() || snapshotLines.isEmpty()) throw new IOException("LEDGER_QUOTE_LINES_MISSING");
        Map<Long,JsonNode> quoteLines=new HashMap<>();
        for(JsonNode quoteLine:snapshotLines) if(quoteLines.put(number(quoteLine,"skuId"),quoteLine)!=null) throw new IOException("LEDGER_QUOTE_LINE_DUPLICATE");
        Map<String,JackyunParcelReader.Original> boxes=new HashMap<>(); int count=0; long goodsFen=0; long boxCount=0;
        try(PreparedStatement p=c.prepareStatement("SELECT line_id,line_json,sku_id FROM cocoflash_purchase_order_line WHERE order_no=? ORDER BY line_id FOR UPDATE")) {
            p.setString(1,order); try(ResultSet r=p.executeQuery()) { while(r.next()) {
                count++; JsonNode original=JSON.readTree(r.getString(2)); JsonNode line=lines.get(r.getString(1));
                if(line==null || r.getObject(3)==null || number(original,"skuId")!=r.getLong(3) || !"jackyun-test-company-0002".equals(required(original,"erpInstance")) || !required(original,"erpSkuId").equals(required(line,"skuId")) || number(original,"boxes")!=number(line,"quantity") || number(original,"unitFen")!=number(line,"unitFen") || number(original,"lineFen")!=Math.multiplyExact(number(line,"quantity"),number(line,"unitFen"))) throw new IOException("LEDGER_LINE_MISMATCH");
                JsonNode quote=quoteLines.get(number(original,"skuId"));
                if(quote==null || !required(original,"erpInstance").equals(required(quote,"erpInstance")) || !required(original,"erpSkuId").equals(required(quote,"erpSkuId")) || number(original,"boxes")!=number(quote,"boxes") || number(original,"unitFen")!=number(quote,"unitFen") || number(original,"lineFen")!=number(quote,"lineFen")) throw new IOException("LEDGER_QUOTE_LINE_MISMATCH");
                boxCount=Math.addExact(boxCount,number(original,"boxes"));
                goodsFen=Math.addExact(goodsFen,number(original,"lineFen"));
                long quantity=number(line,"quantity");
                new JackyunSaleClient.Line(required(line,"sourceLine"),required(line,"goodsId"),required(line,"skuId"),required(line,"goodsNo"),required(line,"barcode"),required(line,"specName"),required(line,"unit"),quantity,number(line,"unitFen"));
                if(quantity<=0 || quantity>Integer.MAX_VALUE) throw new IOException("LEDGER_QUANTITY_INVALID");
                var item=new JackyunParcelReader.Original((int)quantity,required(line,"unit"),required(line,"goodsNo"),required(line,"barcode"),required(line,"specName"));
                if(boxes.put(required(line,"skuId"),item)!=null) throw new IOException("LEDGER_SKU_DUPLICATE");
            }}
        }
        if(count==0 || count!=lines.size() || count!=quoteLines.size() || boxCount!=number(snapshot,"boxes")) throw new IOException("LEDGER_LINES_MISMATCH");
        long freight=number(snapshot,"freightFen");
        if(freight<0 || number(snapshot,"goodsFen")!=goodsFen || number(snapshot,"totalFen")!=Math.addExact(goodsFen,freight)) throw new IOException("LEDGER_AMOUNT_MISMATCH");
        return new JackyunParcelReader.Scope(order,trade,warehouse,"CF0002W261201",shop,start,end,Set.of(job),boxes,tradeId,observedAt.toLocalDateTime().toString());
    }
}
