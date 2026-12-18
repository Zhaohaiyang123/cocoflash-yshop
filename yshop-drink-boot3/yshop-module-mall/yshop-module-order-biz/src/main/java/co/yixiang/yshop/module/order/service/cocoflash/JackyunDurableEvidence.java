package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

/** Common structural checks for persisted supplier decisions; no supplier calls. */
final class JackyunDurableEvidence {
    private static final ObjectMapper JSON=new ObjectMapper();
    private JackyunDurableEvidence() { }
    static boolean abandoned(Connection c, JackyunSaleClient.Order order) throws SQLException {
        try (var p=c.prepareStatement("SELECT phase,order_json,trade_no,trade_id,observation_json,held_observed_at,wms_job_no,wms_observed_at,active_action,preflight_owner,partial_observation_json,created_at,updated_at FROM cocoflash_jky_sale WHERE source_no=?")) {
            p.setString(1,order.source()); try(var r=p.executeQuery()) {
                if (!r.next() || !"ABANDONED".equals(r.getString(1)) || !order.equals(JSON.readValue(r.getString(2),JackyunSaleClient.Order.class))) return false;
                for(int i=3;i<=11;i++) if(r.getObject(i)!=null) return false;
                var created=r.getTimestamp(12); var updated=r.getTimestamp(13);
                if(created==null || updated==null || updated.before(created) || updated.toLocalDateTime().isAfter(LocalDateTime.now())) return false;
            }
        } catch (java.io.IOException | RuntimeException bad) { return false; }
        return count(c,"SELECT COUNT(*) FROM cocoflash_jky_sale_command WHERE source_no=?",order.source())==0
                && count(c,"SELECT COUNT(*) FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",order.source())==0
                && count(c,"SELECT COUNT(*) FROM cocoflash_jky_wms_receipt WHERE source_no=?",order.source())==0;
    }
    static boolean terminal(Connection c, JackyunSaleClient.Order order, boolean warehouse) throws SQLException {
        try (var p=c.prepareStatement("SELECT phase,order_json,baseline_json,observation_json,trade_no,trade_id,active_action,preflight_owner,held_observed_at,wms_job_no,wms_observed_at,created_at,partial_observation_json FROM cocoflash_jky_sale WHERE source_no=?")) {
            p.setString(1,order.source()); try(var r=p.executeQuery()) {
                if (!r.next() || !(warehouse?"WAREHOUSE_CONFIRMED":"RELEASED").equals(r.getString(1)) || !order.equals(JSON.readValue(r.getString(2),JackyunSaleClient.Order.class))) return false;
                List<JackyunSaleClient.Stock> baseline=JSON.readValue(r.getString(3),new TypeReference<List<JackyunSaleClient.Stock>>(){});
                var obs=JSON.readValue(r.getString(4),JackyunSaleClient.Result.class);
                if (baseline==null || baseline.size()!=order.lines().size() || obs==null || obs.state()!=(warehouse?JackyunSaleClient.State.WAREHOUSE_CONFIRMED:JackyunSaleClient.State.RELEASED) || obs.deltas()!=null || !JackyunOrderLedger.token(r.getString(5)) || !JackyunOrderLedger.token(r.getString(6)) || !Objects.equals(obs.tradeNo(),r.getString(5)) || !Objects.equals(obs.tradeId(),r.getString(6))) return false;
                for(int i=0;i<baseline.size();i++) if(baseline.get(i)==null || !baseline.get(i).skuId().equals(order.lines().get(i).skuId()) || baseline.get(i).available()<order.lines().get(i).quantity()) return false;
                boolean direct=warehouse && JackyunOrderLedger.DIRECT_WAREHOUSE.equals(obs.diagnostic());
                if (!(warehouse?(direct?"AUDIT":"REAUDIT"):"CANCEL").equals(r.getString(7))) return false;
                String owner=r.getString(8); if(owner==null || !owner.matches("[0-9a-f]{32}")) return false;
                Timestamp held=r.getTimestamp(9), wms=r.getTimestamp(11), created=r.getTimestamp(12); LocalDateTime now=LocalDateTime.now();
                if(created==null || created.toLocalDateTime().isAfter(now)) return false;
                String partialJson=r.getString(13);
                if (warehouse && partialJson!=null) return false;
                if (!warehouse && held==null) {
                    if (partialJson==null) return false;
                    var partial=JSON.readValue(partialJson,JackyunSaleClient.Result.class);
                    if (partial.state()!=JackyunSaleClient.State.PARTIAL || !Objects.equals(partial.tradeNo(),r.getString(5)) || !Objects.equals(partial.tradeId(),r.getString(6)) || partial.deltas()==null || partial.deltas().size()!=order.lines().size()) return false;
                    boolean missing=false;
                    for(int i=0;i<partial.deltas().size();i++) { var d=partial.deltas().get(i); var line=order.lines().get(i); if(d==null || !line.skuId().equals(d.skuId()) || d.locked()<0 || d.locked()>line.quantity()) return false; if(d.locked()<line.quantity()) missing=true; }
                    if (!missing) return false;
                } else if (!warehouse && partialJson!=null) return false;
                if (warehouse) { if(!JackyunOrderLedger.token(r.getString(10)) || held==null || wms==null || held.after(wms) || wms.toLocalDateTime().isAfter(now) || !co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunWarehouseReceipt.matches(c,order.source(),r.getString(5),r.getString(6),r.getString(10),wms)) return false; }
                else if(r.getString(10)!=null || wms!=null || count(c,"SELECT COUNT(*) FROM cocoflash_jky_wms_receipt WHERE source_no=?",order.source())!=0) return false;
                var times=new HashMap<String,Timestamp>();
                try(var q=c.prepareStatement("SELECT action,actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=?")) {
                    q.setString(1,order.source()); try(var commands=q.executeQuery()) { while(commands.next()) {
                        String action=commands.getString(1), actor=commands.getString(2), token=commands.getString(3); Timestamp at=commands.getTimestamp(4);
                        if (!"worker".equals(actor) || token==null || !token.matches("[0-9a-f]{32}") || at==null || at.before(created) || at.toLocalDateTime().isAfter(now) || times.put(action,at)!=null) return false;
                    }}
                }
                Set<String> expected=warehouse?(direct?Set.of("CREATE","AUDIT"):Set.of("CREATE","AUDIT","REAUDIT")):Set.of("CREATE","CANCEL");
                if (!times.keySet().equals(expected) || times.get("CREATE").after(times.get(warehouse?"AUDIT":"CANCEL"))) return false;
                if (warehouse && ((!direct && times.get("AUDIT").after(times.get("REAUDIT"))) || held.before(times.get("CREATE")) || wms.before(times.get(direct?"AUDIT":"REAUDIT")))) return false;
                if (!warehouse && held!=null && (held.before(times.get("CREATE")) || held.after(times.get("CANCEL")))) return false;
                return count(c,"SELECT COUNT(*) FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",order.source())==0;
            }
        } catch (java.io.IOException | RuntimeException bad) { return false; }
    }
    private static long count(Connection c,String sql,String no) throws SQLException { try(var p=c.prepareStatement(sql)){p.setString(1,no);try(var r=p.executeQuery()){return r.next()?r.getLong(1):-1;}} }
}
