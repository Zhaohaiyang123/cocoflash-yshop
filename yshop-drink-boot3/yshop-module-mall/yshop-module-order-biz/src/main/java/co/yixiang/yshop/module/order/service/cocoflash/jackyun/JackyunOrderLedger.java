package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/** MySQL-backed synthetic-sale journal. The connection passed to Authorizer is in the claim transaction. */
public final class JackyunOrderLedger {
    public static final String DIRECT_SUBMITTED = "AUDIT_SUBMITTED_READBACK";
    public static final String DIRECT_WAREHOUSE = "AUDIT_SUBMITTED_WMS_READBACK";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final DataSource source;
    public JackyunOrderLedger(DataSource source) { this.source = Objects.requireNonNull(source); }

    public enum Purpose { CREATE, CANCEL, AUDIT, REAUDIT, RECOVER_INTERRUPTED, OBSERVE_INTERRUPTED, ABANDON_PRE_DISPATCH, PROJECT_ABANDONED, PROJECT_RELEASE, PROJECT_WAREHOUSE }
    /** Must lock and inspect the normal purchase/payment records on this connection; never call a network here. */
    @FunctionalInterface public interface Authorizer {
        boolean authorize(Connection connection, Purpose purpose, JackyunSaleClient.Order order, String actorId) throws SQLException;
    }
    public record Snapshot(JackyunSaleClient.Order order, List<JackyunSaleClient.Stock> baseline,
                           JackyunSaleClient.Result observation, String phase, String tradeNo, String tradeId,
                           String isolationMarker, String wmsJobNo) { }
    @FunctionalInterface private interface Work<T> { T run(Connection c) throws Exception; }
    private <T> T transaction(Work<T> work) throws IOException {
        try (Connection c = source.getConnection()) {
            c.setAutoCommit(false);
            try { T value = work.run(c); c.commit(); return value; }
            catch (Exception e) { try { c.rollback(); } catch (SQLException ignored) { } throw e; }
        } catch (Exception e) { if (e instanceof IOException io) throw io; throw new IOException("LEDGER_TRANSACTION_FAILED", e); }
    }
    private static String json(Object o) throws IOException { try { return JSON.writeValueAsString(o); } catch (JsonProcessingException e) { throw new IOException("LEDGER_ENCODE", e); } }
    public static boolean token(String s) { return s != null && s.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"); }
    private static void bind(PreparedStatement p, Object... args) throws SQLException { for (int i=0;i<args.length;i++) p.setObject(i+1,args[i]); }
    private static int update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement p=c.prepareStatement(sql)) { bind(p,args); return p.executeUpdate(); }
    }
    private Snapshot read(Connection c, String sourceNo, boolean lock) throws Exception {
        try (PreparedStatement p=c.prepareStatement("SELECT order_json, baseline_json, observation_json, phase, trade_no, trade_id, isolation_marker, wms_job_no FROM cocoflash_jky_sale WHERE source_no=?"+(lock ? " FOR UPDATE" : ""))) {
            bind(p,sourceNo);
            try (ResultSet r=p.executeQuery()) {
                if (!r.next()) throw new IOException("SALE_NOT_FOUND");
                JackyunSaleClient.Order order=JSON.readValue(r.getString(1),JackyunSaleClient.Order.class);
                if (!sourceNo.equals(order.source())) throw new IOException("SALE_SOURCE_MISMATCH");
                String b=r.getString(2), o=r.getString(3);
                List<JackyunSaleClient.Stock> baseline=b==null ? null : JSON.readValue(b,new TypeReference<List<JackyunSaleClient.Stock>>(){});
                JackyunSaleClient.Result observation=o==null ? null : JSON.readValue(o,JackyunSaleClient.Result.class);
                return new Snapshot(order,baseline,observation,r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getString(8));
            }
        }
    }
    public Snapshot find(String sourceNo) throws IOException {
        if (sourceNo == null || !sourceNo.matches("[1-9][0-9]{0,18}")) throw new IOException("SOURCE_INVALID");
        return transaction(c -> read(c,sourceNo,false));
    }
    /** Acquires all guards in stable order. They are retained over network operations and process restart. */
    String prepare(JackyunSaleClient.Order order, String isolationMarker) throws IOException {
        return prepare(order, isolationMarker, null, null);
    }
    String prepare(JackyunSaleClient.Order order, String isolationMarker, Authorizer authorizer, String actor) throws IOException {
        if (!token(isolationMarker)) throw new IOException("ISOLATION_MARKER_REQUIRED");
        return transaction(c -> {
            String serialized=json(order);
            update(c,"INSERT INTO cocoflash_jky_sale(source_no,order_json,phase,isolation_marker) VALUES (?,?,'PREPARING',?) ON DUPLICATE KEY UPDATE source_no=source_no",order.source(),serialized,isolationMarker);
            Snapshot s=read(c,order.source(),true);
            if (!s.order().equals(order) || !s.isolationMarker().equals(isolationMarker)) throw new IOException("IMMUTABLE_ORDER_CONFLICT");
            if (!"PREPARING".equals(s.phase())) throw new IOException("SALE_ALREADY_STARTED");
            List<String> skus=order.lines().stream().map(JackyunSaleClient.Line::skuId).sorted().toList();
            for (String sku:skus) {
                update(c,"INSERT INTO cocoflash_jky_sale_sku_guard(sku_id,owner_source) VALUES (?,?) ON DUPLICATE KEY UPDATE sku_id=sku_id",sku,order.source());
                try (PreparedStatement p=c.prepareStatement("SELECT owner_source FROM cocoflash_jky_sale_sku_guard WHERE sku_id=? FOR UPDATE")) {
                    bind(p,sku); try (ResultSet r=p.executeQuery()) { if (!r.next() || !order.source().equals(r.getString(1))) throw new IOException("SKU_GUARD_OWNED"); }
                }
            }
            if (authorizer != null) {
                int claimed=update(c,"UPDATE cocoflash_purchase_order SET send_started=1,updated_at=CURRENT_TIMESTAMP(3) WHERE order_no=? AND state IN ('LOCK_PENDING','LOCK_UNKNOWN') AND send_started=0 AND cancel_requested=0 AND payment_deadline IS NULL",order.source());
                if (claimed!=1 || !authorizer.authorize(c,Purpose.CREATE,order,actor)) throw new IOException("PURCHASE_NOT_CLAIMED");
            }
            String owner=UUID.randomUUID().toString().replace("-","");
            update(c,"UPDATE cocoflash_jky_sale SET phase='PREFLIGHT',preflight_owner=? WHERE source_no=?",owner,order.source());
            return owner;
        });
    }
    /** Commit a source-specific barrier before checking whether a historical cancelled sale exists. */
    void fenceAbsentCancellation(JackyunSaleClient.Order order, Authorizer auth, String actor) throws IOException {
        transaction(c -> {
            try (PreparedStatement p=c.prepareStatement("SELECT state,cancel_requested,send_started,payment_deadline FROM cocoflash_purchase_order WHERE order_no=? FOR UPDATE")) {
                p.setString(1,order.source()); try(ResultSet r=p.executeQuery()) {
                    if(!r.next() || !"CANCEL_REQUESTED".equals(r.getString(1)) || !r.getBoolean(2) || !r.getBoolean(3) || r.getTimestamp(4)!=null || r.next()) throw new IOException("CANCEL_BARRIER_DENIED");
                }
            }
            if (!auth.authorize(c,Purpose.ABANDON_PRE_DISPATCH,order,actor)) throw new IOException("CANCEL_IDENTITY_DENIED");
            for (String table : List.of("cocoflash_jky_sale_command","cocoflash_jky_sale_sku_guard","cocoflash_jky_wms_receipt")) {
                String key=table.equals("cocoflash_jky_sale_sku_guard") ? "owner_source" : "source_no";
                try (PreparedStatement p=c.prepareStatement("SELECT "+key+" FROM "+table+" WHERE "+key+"=? FOR UPDATE")) {
                    p.setString(1,order.source()); try(ResultSet r=p.executeQuery()) { if(r.next()) throw new IOException("CANCEL_EVIDENCE_CONFLICT"); }
                }
            }
            update(c,"INSERT INTO cocoflash_jky_sale(source_no,order_json,phase,isolation_marker) VALUES (?,?,'ABSENCE_PENDING','cancel-absence') ON DUPLICATE KEY UPDATE source_no=source_no",order.source(),json(order));
            Snapshot s=read(c,order.source(),true);
            if (!"ABSENCE_PENDING".equals(s.phase()) || !s.order().equals(order) || !"cancel-absence".equals(s.isolationMarker())) throw new IOException("CANCEL_BARRIER_CONFLICT");
            return null;
        });
    }
    void finishAbsentCancellation(JackyunSaleClient.Order order, Authorizer auth, String actor) throws IOException {
        transaction(c -> {
            Snapshot s=read(c,order.source(),true);
            if (!"ABSENCE_PENDING".equals(s.phase()) || !s.order().equals(order)) throw new IOException("CANCEL_BARRIER_CONFLICT");
            if(update(c,"UPDATE cocoflash_jky_sale SET phase='ABANDONED' WHERE source_no=? AND phase='ABSENCE_PENDING'",order.source())!=1 || !auth.authorize(c,Purpose.PROJECT_ABANDONED,order,actor)) throw new IOException("CANCEL_EVIDENCE_CONFLICT");
            return null;
        });
    }
    private static boolean ownsPreflight(Connection c, String source, String owner) throws SQLException {
        if (owner==null) return false;
        try (PreparedStatement p=c.prepareStatement("SELECT preflight_owner FROM cocoflash_jky_sale WHERE source_no=?")) {
            bind(p,source); try (ResultSet r=p.executeQuery()) { return r.next() && owner.equals(r.getString(1)); }
        }
    }
    void abandon(String sourceNo, String owner, String actorId, Authorizer authorizer) throws IOException {
        transaction(c -> {
            Snapshot s=read(c,sourceNo,true);
            if (!"PREFLIGHT".equals(s.phase()) || !ownsPreflight(c,sourceNo,owner) || !authorizer.authorize(c,Purpose.ABANDON_PRE_DISPATCH,s.order(),actorId)) throw new IOException("ABANDON_DENIED");
            try (PreparedStatement p=c.prepareStatement("SELECT COUNT(*) FROM cocoflash_jky_sale_command WHERE source_no=?")) {
                bind(p,sourceNo); try (ResultSet r=p.executeQuery()) { if (!r.next() || r.getInt(1)!=0) throw new IOException("ABANDON_AFTER_CLAIM"); }
            }
            update(c,"DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",sourceNo);
            update(c,"UPDATE cocoflash_jky_sale SET phase='ABANDONED',preflight_owner=NULL WHERE source_no=?",sourceNo);
            return null;
        });
    }
    void baseline(String sourceNo, String owner, List<JackyunSaleClient.Stock> baseline) throws IOException {
        transaction(c -> {
            Snapshot s=read(c,sourceNo,true);
            if (!"PREFLIGHT".equals(s.phase()) || !ownsPreflight(c,sourceNo,owner)) throw new IOException("BASELINE_PHASE");
            if (baseline==null || baseline.size()!=s.order().lines().size()) throw new IOException("BASELINE_INCOMPLETE");
            for (int i=0;i<baseline.size();i++) if (!baseline.get(i).skuId().equals(s.order().lines().get(i).skuId())) throw new IOException("BASELINE_IDENTITY");
            if (s.baseline()!=null && !s.baseline().equals(baseline)) throw new IOException("BASELINE_IMMUTABLE");
            update(c,"UPDATE cocoflash_jky_sale SET baseline_json=? WHERE source_no=?",json(baseline),sourceNo);
            return null;
        });
    }
    boolean claim(JackyunSaleClient.Action action, JackyunSaleClient.Order order, List<JackyunSaleClient.Stock> baseline,
                  String tradeNo, String tradeId, String owner, String actorId, Authorizer authorizer) throws IOException {
        return claimToken(action,order,baseline,tradeNo,tradeId,owner,actorId,authorizer)!=null;
    }
    String claimToken(JackyunSaleClient.Action action, JackyunSaleClient.Order order, List<JackyunSaleClient.Stock> baseline,
                  String tradeNo, String tradeId, String owner, String actorId, Authorizer authorizer) throws IOException {
        return transaction(c -> {
            Snapshot s=read(c,order.source(),true);
            if (!s.order().equals(order) || !Objects.equals(s.baseline(),baseline)) throw new IOException("CLAIM_IMMUTABLE_MISMATCH");
            String expected=switch(action) { case CREATE -> "PREFLIGHT"; case CANCEL -> "HELD_OR_PARTIAL"; case AUDIT -> "HELD"; case REAUDIT -> "REVIEWED"; };
            boolean phaseOk=expected.equals(s.phase()) || action==JackyunSaleClient.Action.CANCEL && "HELD".equals(s.phase());
            if (!phaseOk || action==JackyunSaleClient.Action.CREATE && !ownsPreflight(c,order.source(),owner) || action!=JackyunSaleClient.Action.CREATE && (!Objects.equals(tradeNo,s.tradeNo()) || !Objects.equals(tradeId,s.tradeId()))) throw new IOException("CLAIM_PHASE_OR_IDENTITY");
            if (action!=JackyunSaleClient.Action.CREATE && JackyunActiveEvidence.capture(c,order,s.phase(),actorId,true)==null) throw new IOException("ACTIVE_EVIDENCE_UNRESOLVED");
            if (!token(actorId) || !authorizer.authorize(c,Purpose.valueOf(action.name()),order,actorId)) throw new IOException("LOCAL_AUTHORIZATION_DENIED");
            String commandOwner=UUID.randomUUID().toString().replace("-","");
            int n=update(c,"INSERT IGNORE INTO cocoflash_jky_sale_command(source_no,action,actor_id,owner_token) VALUES (?,?,?,?)",order.source(),action.name(),actorId,commandOwner);
            if (n!=1) throw new IOException("COMMAND_ALREADY_CLAIMED");
            update(c,"UPDATE cocoflash_jky_sale SET phase='DISPATCHING',active_action=? WHERE source_no=?",action.name(),order.source());
            return commandOwner;
        });
    }
    boolean dispatchFinished(String sourceNo,JackyunSaleClient.Action action,String commandOwner) throws IOException {
        return transaction(c -> {
            Snapshot s=read(c,sourceNo,true);
            if (!"DISPATCHING".equals(s.phase())) return false;
            return update(c,"UPDATE cocoflash_jky_sale SET phase='RECONCILE' WHERE source_no=? AND phase='DISPATCHING' AND active_action=? AND EXISTS (SELECT 1 FROM cocoflash_jky_sale_command WHERE source_no=? AND action=? AND owner_token=?)",sourceNo,action.name(),sourceNo,action.name(),commandOwner)==1;
        });
    }
    /** Recovery requires the caller to establish that the original worker/transport has stopped. */
    public void recoverInterrupted(String sourceNo, String actorId, Authorizer authorizer) throws IOException {
        transaction(c -> { Snapshot s=read(c,sourceNo,true); if (!("DISPATCHING".equals(s.phase()) || "PREFLIGHT".equals(s.phase())) || (!token(actorId) || !authorizer.authorize(c,Purpose.RECOVER_INTERRUPTED,s.order(),actorId))) throw new IOException("RECOVERY_NOT_AUTHORIZED"); update(c,"UPDATE cocoflash_jky_sale SET phase=?,preflight_owner=NULL WHERE source_no=?", "PREFLIGHT".equals(s.phase()) ? "PREPARING" : "RECONCILE",sourceNo); return null; });
    }
    record CommandEvidence(String actor,String owner,Timestamp claimedAt) { }
    record RecoveryProof(String preflightOwner,Timestamp heldAt,Timestamp createdAt,String partialJson,Map<String,CommandEvidence> commands,Set<String> guards) { }
    record RecoveryTicket(Snapshot snapshot,JackyunSaleClient.Action action,String ownerToken,Timestamp claimedAt,RecoveryProof proof) { }
    RecoveryTicket recoveryTicket(String sourceNo,String actorId,Authorizer authorizer) throws IOException {
        return transaction(c -> recoveryTicket(c,sourceNo,actorId,authorizer));
    }
    private RecoveryTicket recoveryTicket(Connection c,String sourceNo,String actorId,Authorizer authorizer) throws Exception {
        Snapshot s=read(c,sourceNo,true);
        if (!Set.of("DISPATCHING","RECONCILE").contains(s.phase()) || !token(actorId) || !authorizer.authorize(c,Purpose.OBSERVE_INTERRUPTED,s.order(),actorId)) return null;
        String active,preflight,partialJson; Timestamp held,wms,created;
        try(var p=c.prepareStatement("SELECT active_action,preflight_owner,held_observed_at,wms_observed_at,created_at,partial_observation_json FROM cocoflash_jky_sale WHERE source_no=? FOR UPDATE")) {
            p.setString(1,sourceNo); try(var r=p.executeQuery()) { if(!r.next()) return null; active=r.getString(1); preflight=r.getString(2); held=r.getTimestamp(3); wms=r.getTimestamp(4); created=r.getTimestamp(5); partialJson=r.getString(6); }
        }
        JackyunSaleClient.Action action;
        try { action=JackyunSaleClient.Action.valueOf(active); } catch(RuntimeException bad) { return null; }
        if(preflight==null || !preflight.matches("[0-9a-f]{32}") || wms!=null || s.wmsJobNo()!=null || created==null || created.toLocalDateTime().isAfter(java.time.LocalDateTime.now()) || s.baseline()==null || s.baseline().size()!=s.order().lines().size()) return null;
        for(int i=0;i<s.baseline().size();i++) if(s.baseline().get(i)==null || !s.baseline().get(i).skuId().equals(s.order().lines().get(i).skuId()) || s.baseline().get(i).available()<s.order().lines().get(i).quantity()) return null;
        var expected=switch(action) { case CREATE -> Set.of("CREATE"); case CANCEL -> Set.of("CREATE","CANCEL"); case AUDIT -> Set.of("CREATE","AUDIT"); case REAUDIT -> Set.of("CREATE","AUDIT","REAUDIT"); };
        var commands=new HashMap<String,Timestamp>(); var proofCommands=new HashMap<String,CommandEvidence>(); String selected=null;
        try(var p=c.prepareStatement("SELECT action,actor_id,owner_token,claimed_at FROM cocoflash_jky_sale_command WHERE source_no=? FOR UPDATE")) {
            p.setString(1,sourceNo); try(var r=p.executeQuery()) { while(r.next()) {
                String name=r.getString(1), actor=r.getString(2), owner=r.getString(3); Timestamp at=r.getTimestamp(4);
                if(!actorId.equals(actor) || owner==null || !owner.matches("[0-9a-f]{32}") || at==null || at.before(created) || at.toLocalDateTime().isAfter(java.time.LocalDateTime.now()) || commands.put(name,at)!=null) return null;
                proofCommands.put(name,new CommandEvidence(actor,owner,at));
                if(action.name().equals(name)) selected=owner;
            }}
        }
        if(!commands.keySet().equals(expected) || selected==null || commands.get("CREATE").after(commands.get(action.name())) || (action==JackyunSaleClient.Action.REAUDIT && commands.get("AUDIT").after(commands.get("REAUDIT")))) return null;
        var guards=new HashSet<String>();
        try(var p=c.prepareStatement("SELECT sku_id FROM cocoflash_jky_sale_sku_guard WHERE owner_source=? FOR UPDATE")){p.setString(1,sourceNo);try(var r=p.executeQuery()){while(r.next()) if(!guards.add(r.getString(1))) return null;}}
        if(!guards.equals(new HashSet<>(s.order().lines().stream().map(JackyunSaleClient.Line::skuId).toList()))) return null;
        if(action==JackyunSaleClient.Action.CREATE) { if(s.tradeNo()!=null || s.tradeId()!=null || s.observation()!=null || held!=null || partialJson!=null) return null; }
        else {
            if(!token(s.tradeNo()) || !token(s.tradeId()) || s.observation()==null || !Objects.equals(s.tradeNo(),s.observation().tradeNo()) || !Objects.equals(s.tradeId(),s.observation().tradeId())) return null;
            var previous=s.observation().state();
            if(action==JackyunSaleClient.Action.CANCEL && previous!=JackyunSaleClient.State.HELD && previous!=JackyunSaleClient.State.PARTIAL) return null;
            if(action==JackyunSaleClient.Action.AUDIT && previous!=JackyunSaleClient.State.HELD || action==JackyunSaleClient.Action.REAUDIT && previous!=JackyunSaleClient.State.REVIEWED) return null;
            if(previous==JackyunSaleClient.State.PARTIAL) {
                if(held!=null || partialJson==null || !s.observation().equals(JSON.readValue(partialJson,JackyunSaleClient.Result.class)) || s.observation().deltas()==null || s.observation().deltas().size()!=s.order().lines().size()) return null;
                boolean missing=false;
                for(int i=0;i<s.order().lines().size();i++) { var d=s.observation().deltas().get(i); var line=s.order().lines().get(i); if(d==null || !line.skuId().equals(d.skuId()) || d.locked()<0 || d.locked()>line.quantity()) return null; if(d.locked()<line.quantity()) missing=true; }
                if(!missing) return null;
            } else if(partialJson!=null || held==null || held.before(commands.get("CREATE")) || held.after(commands.get(action.name()))) return null;
        }
        return new RecoveryTicket(s,action,selected,commands.get(action.name()),new RecoveryProof(preflight,held,created,partialJson,Map.copyOf(proofCommands),Set.copyOf(guards)));
    }
    /** Commit only a matching post-effect read while the exact original claim remains current. */
    boolean observeRecovered(RecoveryTicket ticket,JackyunSaleClient.Result observation,String actorId,Authorizer authorizer,boolean directReply) throws IOException {
        if(ticket==null || observation==null) return false;
        return transaction(c -> {
            RecoveryTicket current=recoveryTicket(c,ticket.snapshot().order().source(),actorId,authorizer);
            if(current==null || current.action()!=ticket.action() || !current.ownerToken().equals(ticket.ownerToken()) || !current.claimedAt().equals(ticket.claimedAt()) || !current.proof().equals(ticket.proof()) || !sameOriginal(current.snapshot(),ticket.snapshot())) return false;
            var state=observation.state(); boolean proven=switch(ticket.action()) {
                case CREATE -> state==JackyunSaleClient.State.HELD || state==JackyunSaleClient.State.PARTIAL;
                case CANCEL -> state==JackyunSaleClient.State.RELEASED;
                case AUDIT -> state==JackyunSaleClient.State.REVIEWED || state==JackyunSaleClient.State.SUBMITTED;
                case REAUDIT -> state==JackyunSaleClient.State.SUBMITTED;
            };
            if(ticket.action()==JackyunSaleClient.Action.AUDIT && state==JackyunSaleClient.State.SUBMITTED && !authorizer.authorize(c,Purpose.REAUDIT,current.snapshot().order(),actorId)) return false;
            if(!proven || !token(observation.tradeNo()) || !token(observation.tradeId())) return false;
            Snapshot s=current.snapshot();
            if(s.tradeNo()!=null && (!s.tradeNo().equals(observation.tradeNo()) || !s.tradeId().equals(observation.tradeId()))) return false;
            String phase=switch(state) { case HELD -> "HELD"; case PARTIAL -> "HELD_OR_PARTIAL"; case RELEASED -> "RELEASED"; case REVIEWED -> "REVIEWED"; case SUBMITTED -> "SUBMITTED"; default -> throw new IOException("OBSERVATION_INVALID"); };
            Timestamp heldAt=ticket.claimedAt();
            if (directReply && ticket.action()==JackyunSaleClient.Action.CREATE && "RECONCILE".equals(current.snapshot().phase())) {
                try (Statement q=c.createStatement(); ResultSet r=q.executeQuery("SELECT CURRENT_TIMESTAMP(3)")) { if(!r.next()) return false; heldAt=r.getTimestamp(1); }
            }
            JackyunSaleClient.Result savedObservation=ticket.action()==JackyunSaleClient.Action.AUDIT && state==JackyunSaleClient.State.SUBMITTED ? new JackyunSaleClient.Result(state,observation.tradeNo(),observation.tradeId(),DIRECT_SUBMITTED,observation.deltas()) : observation;
            int changed=update(c,"UPDATE cocoflash_jky_sale SET observation_json=?,phase=?,trade_no=?,trade_id=?,held_observed_at=CASE WHEN ?='HELD' THEN COALESCE(held_observed_at,?) ELSE held_observed_at END,partial_observation_json=CASE WHEN ?='HELD_OR_PARTIAL' THEN COALESCE(partial_observation_json,?) ELSE partial_observation_json END WHERE source_no=? AND phase IN ('DISPATCHING','RECONCILE') AND active_action=? AND EXISTS (SELECT 1 FROM cocoflash_jky_sale_command WHERE source_no=? AND action=? AND owner_token=?)",json(savedObservation),phase,observation.tradeNo(),observation.tradeId(),phase,heldAt,phase,json(observation),s.order().source(),ticket.action().name(),s.order().source(),ticket.action().name(),ticket.ownerToken());
            if(changed!=1) return false;
            if(state==JackyunSaleClient.State.RELEASED) update(c,"DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",s.order().source());
            return true;
        });
    }
    private static boolean sameOriginal(Snapshot a,Snapshot b) {
        return Objects.equals(a.order(),b.order()) && Objects.equals(a.baseline(),b.baseline()) && Objects.equals(a.observation(),b.observation()) && Objects.equals(a.tradeNo(),b.tradeNo()) && Objects.equals(a.tradeId(),b.tradeId()) && Objects.equals(a.isolationMarker(),b.isolationMarker()) && Objects.equals(a.wmsJobNo(),b.wmsJobNo());
    }
    /** Unfenced observations cannot change a durable command. */
    void observe(String sourceNo,JackyunSaleClient.Result observation) throws IOException { throw new IOException("FENCED_OBSERVATION_REQUIRED"); }
    record WarehouseTicket(Snapshot snapshot,JackyunActiveEvidence.Proof proof) { }
    WarehouseTicket warehouseTicket(String sourceNo,String actor,Authorizer authorizer) throws IOException {
        return transaction(c -> {
            Snapshot s=read(c,sourceNo,true);
            if(!"SUBMITTED".equals(s.phase())) return null;
            var proof=JackyunActiveEvidence.capture(c,s.order(),"SUBMITTED",actor,true);
            if(proof==null || !authorizer.authorize(c,Purpose.REAUDIT,s.order(),actor)) return null;
            return new WarehouseTicket(s,proof);
        });
    }
    void warehouseConfirmed(WarehouseTicket ticket,JackyunSaleClient.WarehouseEvidence evidence,String actor,Authorizer authorizer) throws IOException {
        if(ticket==null || evidence==null || evidence.result()==null) throw new IOException("WAREHOUSE_EVIDENCE_INVALID");
        transaction(c -> {
            String sourceNo=ticket.snapshot().order().source(); Snapshot s=read(c,sourceNo,true);
            var proof=JackyunActiveEvidence.capture(c,s.order(),"SUBMITTED",actor,true);
            if (!"SUBMITTED".equals(s.phase()) || !sameOriginal(s,ticket.snapshot()) || proof==null || !proof.equals(ticket.proof()) || !authorizer.authorize(c,Purpose.REAUDIT,s.order(),actor)
                    || evidence.result().state()!=JackyunSaleClient.State.WAREHOUSE_CONFIRMED || !token(evidence.jobNo())
                    || !Objects.equals(s.tradeNo(),evidence.result().tradeNo()) || !Objects.equals(s.tradeId(),evidence.result().tradeId()) || s.wmsJobNo()!=null) throw new IOException("WAREHOUSE_EVIDENCE_INVALID");
            Timestamp observed;
            try (Statement q=c.createStatement(); ResultSet r=q.executeQuery("SELECT CURRENT_TIMESTAMP(3)")) { if (!r.next()) throw new IOException("WAREHOUSE_TIME_UNAVAILABLE"); observed=r.getTimestamp(1); }
            JackyunWarehouseReceipt.record(c,sourceNo,s.tradeNo(),s.tradeId(),evidence.jobNo(),observed);
            if (update(c,"UPDATE cocoflash_jky_sale SET observation_json=?,phase='WAREHOUSE_CONFIRMED',wms_job_no=?,wms_observed_at=? WHERE source_no=? AND wms_observed_at IS NULL",json(DIRECT_SUBMITTED.equals(s.observation().diagnostic()) ? new JackyunSaleClient.Result(evidence.result().state(),evidence.result().tradeNo(),evidence.result().tradeId(),DIRECT_WAREHOUSE,evidence.result().deltas()) : evidence.result()),evidence.jobNo(),observed,sourceNo)!=1) throw new IOException("WAREHOUSE_EVIDENCE_CONFLICT");
            if (update(c,"UPDATE cocoflash_purchase_order SET state='PAID_WAIT_WAREHOUSE',reason=?,updated_at=? WHERE order_no=? AND state IN ('PAID_PENDING_HANDOFF','REVIEW_ALLOWED') AND cancel_requested=0","已付款，原单交仓已确认",observed,sourceNo)!=1) throw new IOException("WAREHOUSE_PURCHASE_CONFLICT");
            update(c,"DELETE FROM cocoflash_jky_sale_sku_guard WHERE owner_source=?",sourceNo);
            return null;
        });
    }
    /** The old unfenced write is deliberately unavailable. */
    void warehouseConfirmed(String sourceNo, JackyunSaleClient.WarehouseEvidence evidence) throws IOException { throw new IOException("WAREHOUSE_AUTHORIZATION_REQUIRED"); }


}
