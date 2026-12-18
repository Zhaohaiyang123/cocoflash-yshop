package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Entry point for the isolated test-company sale protocol; not a Spring route. */
public final class JackyunTradeService {
    public interface Transport {
        JsonNode call(String method, ObjectNode body) throws IOException;
        JsonNode authorizedCall(String method, ObjectNode body, String originalNumber, String verifiedTradeNo) throws IOException;
    }
    public enum Outcome { RECONCILED, UNKNOWN, SHORTAGE, PRECONDITION_FAILED }
    public record Response(Outcome outcome, JackyunSaleClient.Result observation, String diagnostic) { }
    private final JackyunOrderLedger ledger;
    private final Transport transport;
    private final JackyunSaleClient.Statuses statuses;
    private final JackyunOrderLedger.Authorizer authorizer;
    private final String actorId;
    private final ChannelIdentity channel;
    public JackyunTradeService(JackyunOrderLedger ledger, Transport transport, JackyunSaleClient.Statuses statuses,
                               String actorId, JackyunOrderLedger.Authorizer authorizer) {
        this(ledger,transport,statuses,actorId,authorizer,ChannelIdentity.absent());
    }
    public JackyunTradeService(JackyunOrderLedger ledger, Transport transport, JackyunSaleClient.Statuses statuses, String actorId, JackyunOrderLedger.Authorizer authorizer, ChannelIdentity channel) {
        this.channel=Objects.requireNonNull(channel);
        this.ledger=Objects.requireNonNull(ledger); this.transport=Objects.requireNonNull(transport);
        this.statuses=Objects.requireNonNull(statuses); this.authorizer=Objects.requireNonNull(authorizer);
        if (actorId==null || !actorId.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) throw new IllegalArgumentException("actorId");
        this.actorId=actorId;
    }
    private record Claimed(JackyunSaleClient.Action action,String token) { }
    private JackyunSaleClient client(String source, String trade, String owner, AtomicReference<Claimed> claimed) {
        return new JackyunSaleClient((method,body) -> {
            if (method.equals("oms.trade.ordercreate") || method.equals("oms.trade.ordercancel") || method.equals("oms.trade.audit.pass") || method.equals("oms.trade.order.reAudit"))
                return transport.authorizedCall(method,body,source,trade);
            return transport.call(method,body);
        }, statuses, (action,order,baseline,no,id) -> {
            String token=ledger.claimToken(action,order,baseline,no,id,owner,actorId,authorizer); if(token!=null) claimed.set(new Claimed(action,token)); return token!=null;
        }, channel);
    }
    /** The isolation marker is supplied only after the test operator established exclusive synthetic scope. */
    public Response create(JackyunSaleClient.Order order, String isolationMarker) throws IOException {
        return create(order,isolationMarker,false);
    }
    public Response createClaimed(JackyunSaleClient.Order order, String isolationMarker) throws IOException {
        return create(order,isolationMarker,true);
    }
    private Response create(JackyunSaleClient.Order order, String isolationMarker, boolean claimPurchase) throws IOException {
        order=channel.capture(order);
        final JackyunSaleClient.Order captured=order;
        String owner=claimPurchase ? ledger.prepare(order,isolationMarker,authorizer,actorId) : ledger.prepare(order,isolationMarker);
        AtomicReference<Claimed> claimed=new AtomicReference<>(); JackyunSaleClient client=client(order.source(),null,owner,claimed);
        List<JackyunSaleClient.Stock> baseline;
        try { baseline=client.baseline(order); ledger.baseline(order.source(),owner,baseline); }
        catch (IOException ex) { abandonIfAbsent(client,order,owner); return new Response(Outcome.UNKNOWN,null,"PREFLIGHT_UNRESOLVED"); }
        for (int i=0;i<baseline.size();i++) if (baseline.get(i).available()<order.lines().get(i).quantity())
            {
                try {
                    if (client.findAbsent(order).state()==JackyunSaleClient.State.ABSENT) {
                        ledger.abandon(order.source(),owner,actorId,authorizer);
                        return new Response(Outcome.SHORTAGE,null,"SYNTHETIC_STOCK_SHORTAGE");
                    }
                } catch (IOException ignored) { /* absence is unproven; retain both guards */ }
                return new Response(Outcome.UNKNOWN,null,"SOURCE_ABSENCE_UNPROVEN");
            }
        return execute(order.source(),owner,claimed,client,() -> client.createOnce(captured,baseline));
    }
    /** Check the original twice after a durable local cancellation barrier. */
    public boolean recoverAbsentCancellation(JackyunSaleClient.Order order) throws IOException {
        order=channel.capture(order);
        ledger.fenceAbsentCancellation(order,authorizer,actorId);
        JackyunSaleClient read=client(order.source(),null,null,new AtomicReference<>());
        if(read.findAbsent(order).state()!=JackyunSaleClient.State.ABSENT) return false;
        ledger.finishAbsentCancellation(order,authorizer,actorId);
        return true;
    }
    public Response act(String source, JackyunSaleClient.Action action) throws IOException {
        if (action==JackyunSaleClient.Action.CREATE) throw new IOException("USE_CREATE");
        JackyunOrderLedger.Snapshot s=ledger.find(source);
        AtomicReference<Claimed> claimed=new AtomicReference<>(); JackyunSaleClient client=client(source,s.tradeNo(),null,claimed);
        return execute(source,null,claimed,client,() -> {
            switch(action) {
                case CANCEL -> client.cancelOnce(s.order(),s.baseline(),s.tradeNo(),s.tradeId());
                case AUDIT -> client.auditOnce(s.order(),s.baseline(),s.tradeNo(),s.tradeId());
                case REAUDIT -> client.reauditOnce(s.order(),s.baseline(),s.tradeNo(),s.tradeId());
                default -> throw new IOException("ACTION_INVALID");
            }
        });
    }
    @FunctionalInterface private interface Dispatch { void run() throws IOException; }
    private Response execute(String source, String owner, AtomicReference<Claimed> claimed, JackyunSaleClient client, Dispatch dispatch) throws IOException {
        IOException failure=null;
        try { dispatch.run(); } catch (IOException e) { failure=e; }
        if (claimed.get()!=null) {
            Claimed issued=claimed.get();
            if (!ledger.dispatchFinished(source,issued.action(),issued.token())) return new Response(Outcome.UNKNOWN,null,"CLAIM_ALREADY_ADVANCED");
            Response result=reconcile(source,failure==null ? issued : null);
            String diagnostic = failure instanceof JackyunSaleClient.WriteFailure w ? "WRITE_"+w.outcome().name()+"_RECONCILE" : failure==null ? "WRITE_ACKNOWLEDGED_RECONCILE" : "WRITE_UNKNOWN_RECONCILE";
            return result.outcome()==Outcome.RECONCILED ? result : new Response(Outcome.UNKNOWN,result.observation(),diagnostic);
        }
        // No mutation claim occurred; still inspect the same original after a rejected preflight.
        try { JackyunOrderLedger.Snapshot s=ledger.find(source); if (owner!=null) abandonIfAbsent(client,s.order(),owner); else client.findAbsent(s.order()); } catch (IOException ignored) { }
        if (failure!=null) return new Response(Outcome.PRECONDITION_FAILED,null,"PREFLIGHT_OR_CLAIM_DENIED");
        return new Response(Outcome.UNKNOWN,null,"NO_DURABLE_CLAIM");
    }
    private void abandonIfAbsent(JackyunSaleClient client, JackyunSaleClient.Order order, String owner) {
        try { if (client.findAbsent(order).state()==JackyunSaleClient.State.ABSENT) ledger.abandon(order.source(),owner,actorId,authorizer); }
        catch (IOException ignored) { /* retain the guard until an authorized recovery */ }
    }
    public Response reconcile(String source) throws IOException { return reconcile(source,null); }
    private Response reconcile(String source,Claimed directReply) throws IOException {
        JackyunOrderLedger.RecoveryTicket ticket=ledger.recoveryTicket(source,actorId,authorizer);
        if(ticket==null) return new Response(Outcome.UNKNOWN,null,"CLAIM_EVIDENCE_UNRESOLVED");
        var s=ticket.snapshot();
        JackyunSaleClient client=client(source,s.tradeNo(),null,new AtomicReference<>());
        try {
            JackyunSaleClient.Result result=client.inspect(s.order(),s.baseline(),s.tradeNo(),s.tradeId());
            boolean fresh=directReply!=null && ticket.action()==directReply.action() && ticket.ownerToken().equals(directReply.token()) && "RECONCILE".equals(ticket.snapshot().phase());
            if (!ledger.observeRecovered(ticket,result,actorId,authorizer,fresh)) return new Response(Outcome.UNKNOWN,result,"SAME_ORIGINAL_UNRESOLVED");
            return new Response(Outcome.RECONCILED,result,"SAME_ORIGINAL_READBACK");
        } catch (IOException ex) { return new Response(Outcome.UNKNOWN,null,"SAME_ORIGINAL_UNRESOLVED"); }
    }
    public Response confirmWarehouse(String source) throws IOException {
        JackyunOrderLedger.WarehouseTicket ticket=ledger.warehouseTicket(source,actorId,authorizer);
        if(ticket==null) return new Response(Outcome.UNKNOWN,null,"WAREHOUSE_EVIDENCE_UNRESOLVED");
        JackyunOrderLedger.Snapshot s=ticket.snapshot();
        JackyunSaleClient client=client(source,s.tradeNo(),null,new AtomicReference<>());
        try {
            JackyunSaleClient.WarehouseEvidence evidence=client.confirmWarehouse(s.order(),s.baseline(),s.tradeNo(),s.tradeId());
            if (evidence.result().state()!=JackyunSaleClient.State.WAREHOUSE_CONFIRMED)
                return new Response(Outcome.UNKNOWN,evidence.result(),"WAREHOUSE_UNRESOLVED");
            ledger.warehouseConfirmed(ticket,evidence,actorId,authorizer);
            return new Response(Outcome.RECONCILED,evidence.result(),"WAREHOUSE_READBACK");
        } catch (IOException e) { return new Response(Outcome.UNKNOWN,null,"WAREHOUSE_UNRESOLVED"); }
    }

}
