package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.framework.quartz.core.handler.JobHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.*;

/** Bounded original-reference recovery; both the yshop job and local timer use this entry. */
@Component
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class OriginalRecoveryJob implements JobHandler {
    private static final Set<String> ORDER_STATES=Set.of("LOCK_PENDING","LOCK_UNKNOWN","CANCEL_REQUESTED","RELEASE_PENDING","WAIT_PAY","PAYMENT_CHECK_PENDING","CANCEL_PENDING_PAYMENT_CHECK","PAID_PENDING_HANDOFF","REFUND_PENDING");
    private final JdbcTemplate db; private final PurchaseOrderStore store; private final PurchaseOrderService orders;
    private final LocalPaymentService payments; private final OrdinaryAfterSaleService returns;
    private final long tenant; private final boolean timerEnabled;
    public OriginalRecoveryJob(JdbcTemplate db,PurchaseOrderStore store,PurchaseOrderService orders,LocalPaymentService payments,OrdinaryAfterSaleService returns,
         @Value("${cocoflash.catalog.tenant-id}") long tenant,@Value("${cocoflash.recovery.local.enabled:false}") boolean timerEnabled) {
        this.db=db;this.store=store;this.orders=orders;this.payments=payments;this.returns=returns;this.tenant=tenant;this.timerEnabled=timerEnabled;
    }
    @Scheduled(initialDelayString="${cocoflash.recovery.local.initial-delay-ms:5000}",fixedDelayString="${cocoflash.recovery.local.interval-ms:10000}")
    public void timer() {if(timerEnabled) execute("");}
    @Value("${cocoflash.recovery.local.auto-fixture-enabled:false}")
    private boolean autoFixtureEnabled;
    /** Isolated fixture driver: it never selects a staff-authorized manual refund. */
    @Scheduled(initialDelayString="${cocoflash.recovery.local.auto-fixture-initial-delay-ms:500}",fixedDelayString="${cocoflash.recovery.local.auto-fixture-interval-ms:500}")
    public void autoFixtureTimer() {
        if (!autoFixtureEnabled || timerEnabled) return;
        var targets=db.query("SELECT a.after_sale_no,a.member_id FROM cocoflash_after_sale a JOIN cocoflash_retail_auto_claim c ON c.after_sale_no=a.after_sale_no AND c.tenant_id=a.tenant_id AND c.member_id=a.member_id WHERE a.tenant_id=? AND a.refund_actor IS NULL AND a.state IN ('AUTO_STOP_PENDING','REFUND_PENDING') AND c.state='IN_FLIGHT' ORDER BY a.created_at,a.after_sale_no LIMIT 50",(rs,n)->Map.entry(rs.getString(1),rs.getLong(2)),tenant);
        for (var target:targets) if (claim("RETURN",target.getKey())) {
            try { recoverReturn(target.getValue(),target.getKey()); } catch (RuntimeException ignoredFailure) { }
            finally { release("RETURN",target.getKey()); }
        }
    }
    @Override public String execute(String ignored) {
        var orderTargets=db.query("SELECT o.order_no,o.member_id FROM cocoflash_purchase_order o LEFT JOIN cocoflash_recovery_lease l ON l.tenant_id=o.tenant_id AND l.kind='ORDER' AND l.target=o.order_no WHERE o.tenant_id=? AND o.state IN ('LOCK_PENDING','LOCK_UNKNOWN','CANCEL_REQUESTED','RELEASE_PENDING','WAIT_PAY','PAYMENT_CHECK_PENDING','CANCEL_PENDING_PAYMENT_CHECK','PAID_PENDING_HANDOFF','REFUND_PENDING') ORDER BY l.last_attempt IS NOT NULL,l.last_attempt,o.created_at,o.order_no LIMIT 50",(rs,n)->Map.entry(rs.getString(1),rs.getLong(2)),tenant);
        int processed=0;
        for(var target:orderTargets) if(claim("ORDER",target.getKey())) { try {recoverOrder(target.getValue(),target.getKey(),0,"定时按原单补查");processed++;} catch(RuntimeException ignoredFailure) { } finally {release("ORDER",target.getKey());} }
        var caseTargets=db.query("SELECT a.after_sale_no,a.member_id FROM cocoflash_after_sale a LEFT JOIN cocoflash_recovery_lease l ON l.tenant_id=a.tenant_id AND l.kind='RETURN' AND l.target=a.after_sale_no WHERE a.tenant_id=? AND a.state IN ('REFUND_PENDING','AUTO_STOP_PENDING') ORDER BY l.last_attempt IS NOT NULL,l.last_attempt,a.created_at,a.after_sale_no LIMIT 50",(rs,n)->Map.entry(rs.getString(1),rs.getLong(2)),tenant);
        for(var target:caseTargets) if(claim("RETURN",target.getKey())) { try {recoverReturn(target.getValue(),target.getKey());processed++;} catch(RuntimeException ignoredFailure) { } finally {release("RETURN",target.getKey());} }
        return "原单补查 "+processed+" 笔";
    }
    private void recoverReturn(long member,String id) {
        var rows=db.queryForList("SELECT order_no,state FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND after_sale_no=?",tenant,member,id);
        if(rows.size()!=1) return;
        String no=(String)rows.get(0).get("order_no"),before=(String)rows.get(0).get("state"),after=before;
        try {after=(String)returns.recoverAuthorized(tenant,member,id).get("state");}
        finally {db.update("INSERT INTO cocoflash_desk_audit(tenant_id,actor_id,order_no,action,reason,before_state,after_state,created_at) VALUES (?,0,?,'RETURN_RECOVER',?,?,?,NOW(3))",tenant,no,"定时按原售后号补查",before,after);}
    }
    private final ThreadLocal<Map<String,String>> tokens=ThreadLocal.withInitial(HashMap::new);
    private boolean claim(String kind,String target) {
        db.update("INSERT IGNORE INTO cocoflash_recovery_lease(tenant_id,kind,target) VALUES (?,?,?)",tenant,kind,target);
        String token=UUID.randomUUID().toString().replace("-","");
        int claimed=db.update("UPDATE cocoflash_recovery_lease SET token=?,expires_at=DATE_ADD(NOW(3),INTERVAL 2 MINUTE),last_attempt=NOW(3) WHERE tenant_id=? AND kind=? AND target=? AND (expires_at IS NULL OR expires_at<NOW(3))",token,tenant,kind,target);
        if(claimed==1) tokens.get().put(kind+":"+target,token);return claimed==1;
    }
    private void release(String kind,String target) {
        String token=tokens.get().remove(kind+":"+target);
        if(token!=null) db.update("UPDATE cocoflash_recovery_lease SET token=NULL,expires_at=NULL WHERE tenant_id=? AND kind=? AND target=? AND token=?",tenant,kind,target,token);
    }
    public PurchaseOrderStore.OrderView retry(long actor,String no,String reason) {
        if(reason==null || reason.isBlank() || reason.length()>500) throw new IllegalArgumentException("补办原因不完整");
        var owners=db.query("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",(rs,n)->rs.getLong(1),tenant,no);
        if(owners.size()!=1) throw new IllegalArgumentException("原订单不存在");
        if(!claim("ORDER",no)) throw new IllegalArgumentException("原单补查正在进行");
        try{return recoverOrder(owners.get(0),no,actor,reason);}finally{release("ORDER",no);}
    }
    private PurchaseOrderStore.OrderView recoverOrder(long member,String no,long actor,String reason) {
        var before=store.get(tenant,member,no);
        if("HISTORIC_REVIEW".equals(before.state())) throw new IllegalArgumentException("历史原单待人工核实");
        if(!ORDER_STATES.contains(before.state())) throw new IllegalArgumentException("当前状态不需要自动补办");
        String after=before.state();
        try {
            var result=Set.of("LOCK_PENDING","LOCK_UNKNOWN","CANCEL_REQUESTED","RELEASE_PENDING").contains(before.state())?orders.detail(tenant,member,no):payments.refresh(tenant,member,no);
            after=result.state();return result;
        } finally {
            db.update("INSERT INTO cocoflash_desk_audit(tenant_id,actor_id,order_no,action,reason,before_state,after_state,created_at) VALUES (?,?,?,'RECOVER',?,?,?,NOW(3))",tenant,actor,no,reason,before.state(),after);
        }
    }
}
