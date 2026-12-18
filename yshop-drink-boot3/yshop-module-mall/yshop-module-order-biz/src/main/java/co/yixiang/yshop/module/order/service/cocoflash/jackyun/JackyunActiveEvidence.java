package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

/** One local predicate for issued originals, active commands and exclusive SKU guards. */
public final class JackyunActiveEvidence {
    private static final ObjectMapper JSON=new ObjectMapper();
    private JackyunActiveEvidence() { }
    public record Command(String actor,String owner,Timestamp claimedAt) { }
    public record Proof(JackyunSaleClient.Order order,List<JackyunSaleClient.Stock> baseline,
                        JackyunSaleClient.Result observation,String phase,String tradeNo,String tradeId,
                        String preflight,Timestamp created,Timestamp held,String partial,
                        Map<String,Command> commands,Set<String> guards) { }
    public static Proof capture(Connection c,JackyunSaleClient.Order order,String phase,String actor,boolean lock) throws SQLException {
        if(c==null || order==null || phase==null || !JackyunOrderLedger.token(actor) || !Set.of("HELD","HELD_OR_PARTIAL","REVIEWED","SUBMITTED").contains(phase)) return null;
        String suffix=lock?" FOR UPDATE":"";
        try(var p=c.prepareStatement("SELECT phase,order_json,baseline_json,observation_json,trade_no,trade_id,active_action,preflight_owner,held_observed_at,wms_job_no,wms_observed_at,created_at,partial_observation_json FROM cocoflash_jky_sale WHERE source_no=?"+suffix)) {
            p.setString(1,order.source()); try(var r=p.executeQuery()) {
                if(!r.next() || !phase.equals(r.getString(1)) || !order.equals(JSON.readValue(r.getString(2),JackyunSaleClient.Order.class))) return null;
                List<JackyunSaleClient.Stock> baseline=JSON.readValue(r.getString(3),new TypeReference<List<JackyunSaleClient.Stock>>(){});
                var obs=JSON.readValue(r.getString(4),JackyunSaleClient.Result.class); String no=r.getString(5),id=r.getString(6),action=r.getString(7),preflight=r.getString(8),partial=r.getString(13);
                Timestamp held=r.getTimestamp(9),created=r.getTimestamp(12); var now=LocalDateTime.now();
                var expectedState=switch(phase){case "HELD"->JackyunSaleClient.State.HELD;case "HELD_OR_PARTIAL"->JackyunSaleClient.State.PARTIAL;case "REVIEWED"->JackyunSaleClient.State.REVIEWED;default->JackyunSaleClient.State.SUBMITTED;};
                if(baseline==null || baseline.size()!=order.lines().size() || obs==null || obs.state()!=expectedState || !JackyunOrderLedger.token(no) || !JackyunOrderLedger.token(id) || !no.equals(obs.tradeNo()) || !id.equals(obs.tradeId()) || preflight==null || !preflight.matches("[0-9a-f]{32}") || created==null || created.toLocalDateTime().isAfter(now) || r.getObject(10)!=null || r.getObject(11)!=null) return null;
                boolean direct="SUBMITTED".equals(phase) && JackyunOrderLedger.DIRECT_SUBMITTED.equals(obs.diagnostic());
                if(!(switch(phase){case "HELD","HELD_OR_PARTIAL"->"CREATE";case "REVIEWED"->"AUDIT";default->direct?"AUDIT":"REAUDIT";}).equals(action)) return null;
                for(int i=0;i<baseline.size();i++) if(baseline.get(i)==null || !order.lines().get(i).skuId().equals(baseline.get(i).skuId()) || baseline.get(i).available()<order.lines().get(i).quantity()) return null;
                if("HELD_OR_PARTIAL".equals(phase)) {
                    if(held!=null || partial==null || !obs.equals(JSON.readValue(partial,JackyunSaleClient.Result.class)) || obs.deltas()==null || obs.deltas().size()!=order.lines().size()) return null;
                    boolean missing=false; for(int i=0;i<obs.deltas().size();i++){var d=obs.deltas().get(i);var line=order.lines().get(i);if(d==null || !line.skuId().equals(d.skuId()) || d.locked()<0 || d.locked()>line.quantity())return null;if(d.locked()<line.quantity())missing=true;} if(!missing)return null;
                } else if(held==null || held.before(created) || held.toLocalDateTime().isAfter(now) || partial!=null || obs.deltas()!=null) return null;
                Map<String,Command> commands=new HashMap<>();
                try(var q=c.prepareStatement("SELECT action,actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=?"+suffix)){q.setString(1,order.source());try(var rows=q.executeQuery()){while(rows.next()){
                    String name=rows.getString(1),who=rows.getString(2),owner=rows.getString(3); Timestamp at=rows.getTimestamp(4);
                    if(!actor.equals(who) || owner==null || !owner.matches("[0-9a-f]{32}") || at==null || at.before(created) || at.toLocalDateTime().isAfter(now) || commands.put(name,new Command(who,owner,at))!=null) return null;
                }}}
                Set<String> expected=switch(phase){case "HELD","HELD_OR_PARTIAL"->Set.of("CREATE");case "REVIEWED"->Set.of("CREATE","AUDIT");default->direct?Set.of("CREATE","AUDIT"):Set.of("CREATE","AUDIT","REAUDIT");};
                if(!commands.keySet().equals(expected))return null;
                Timestamp first=commands.get("CREATE").claimedAt();
                if(held!=null && held.before(first))return null;
                if(commands.containsKey("AUDIT") && (held==null || commands.get("AUDIT").claimedAt().before(held)))return null;
                if(commands.containsKey("REAUDIT") && commands.get("REAUDIT").claimedAt().before(commands.get("AUDIT").claimedAt()))return null;
                Set<String> guards=new HashSet<>();try(var q=c.prepareStatement("SELECT sku_id FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?"+suffix)){q.setString(1,order.source());try(var rows=q.executeQuery()){while(rows.next())if(!guards.add(rows.getString(1)))return null;}}
                if(!guards.equals(new HashSet<>(order.lines().stream().map(JackyunSaleClient.Line::skuId).toList())))return null;
                try(var q=c.prepareStatement("SELECT COUNT(*) FROM cocoflash_jky_wms_receipt WHERE source_no=?"+suffix)){q.setString(1,order.source());try(var rows=q.executeQuery()){if(!rows.next() || rows.getLong(1)!=0)return null;}}
                return new Proof(order,List.copyOf(baseline),obs,phase,no,id,preflight,created,held,partial,Map.copyOf(commands),Set.copyOf(guards));
            }
        } catch(java.io.IOException | RuntimeException bad){return null;}
    }
}
