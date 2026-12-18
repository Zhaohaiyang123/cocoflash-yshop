package co.yixiang.yshop.module.order.service.cocoflash;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Read-only synthetic merchant statement and separate persisted discrepancy observations. */
@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class LedgerFinanceService {
    public record Entry(String kind,String orderNo,String sourceRef,long amountFen,Long expectedFen,String currency,Object occurredAt,String comparison,String explanation) {}
    public record Statement(String source,boolean sourceComplete,String reason,String from,String to,int page,int pageSize,Long total,List<Entry> entries) {}
    private final JdbcTemplate db;private final String faultFile;private final TransactionTemplate tx;private final PurchaseOrderStore orders;
    public LedgerFinanceService(JdbcTemplate db,TransactionTemplate tx,PurchaseOrderStore orders,@Value("${cocoflash.payment.mock.fault-file:}") String faultFile) {this.db=db;this.tx=tx;this.orders=orders;this.faultFile=faultFile;}
    private boolean available() {
        if(faultFile.isBlank()) return true;
        try {String value=Files.readString(Path.of(faultFile)).trim();return Set.of("OK","HANDOFF_UNAVAILABLE","AFTER_MERCHANT_COMMIT","AFTER_RECEIPT_COMMIT").contains(value); }
        catch(Exception e) {return false;}
    }
    public Statement statement(long tenant,String from,String to,int page,int pageSize) {
        return tx.execute(status -> statementSnapshot(tenant,from,to,page,pageSize));
    }
    private Statement statementSnapshot(long tenant,String from,String to,int page,int pageSize) {
        LocalDate start,end;
        try {start=LocalDate.parse(from);end=LocalDate.parse(to);} catch(Exception e) {throw new IllegalArgumentException("账单日期不正确");}
        if(end.isBefore(start) || end.isAfter(start.plusDays(30)) || page<1 || pageSize<1 || pageSize>100) throw new IllegalArgumentException("账单范围或页码不正确");
        if(!available()) return new Statement("LOCAL_SIMULATOR",false,"模拟商户账单暂不可查",from,to,page,pageSize,null,List.of());
        Integer incomplete=db.queryForObject("SELECT (SELECT COUNT(*) FROM cocoflash_mock_wechat_trade t JOIN cocoflash_purchase_order o ON o.order_no=t.order_no WHERE o.tenant_id=? AND t.state='SUCCESS' AND (t.paid_at IS NULL OR t.transaction_id IS NULL)) + (SELECT COUNT(*) FROM cocoflash_mock_refund r JOIN cocoflash_purchase_order o ON o.order_no=r.order_no WHERE o.tenant_id=? AND r.state='SUCCESS' AND (r.completed_at IS NULL OR r.transaction_id IS NULL))",Integer.class,tenant,tenant);
        if(incomplete!=0) return new Statement("LOCAL_SIMULATOR",false,"模拟商户账单缺少时间或原交易号，待核实",from,to,page,pageSize,null,List.of());
        String union="SELECT 'PAYMENT' AS kind,t.order_no,t.transaction_id AS source_ref,t.amount_fen,t.currency,t.paid_at AS occurred_at,t.transaction_id AS original_txn,t.merchant_id,t.app_id FROM cocoflash_mock_wechat_trade t JOIN cocoflash_purchase_order o ON o.order_no=t.order_no WHERE o.tenant_id=? AND t.state='SUCCESS' AND t.paid_at>=? AND t.paid_at<? UNION ALL SELECT 'REFUND',r.order_no,r.refund_no,r.amount_fen,t.currency,r.completed_at,r.transaction_id,t.merchant_id,t.app_id FROM cocoflash_mock_refund r JOIN cocoflash_purchase_order o ON o.order_no=r.order_no LEFT JOIN cocoflash_mock_wechat_trade t ON t.order_no=r.order_no WHERE o.tenant_id=? AND r.state='SUCCESS' AND r.completed_at>=? AND r.completed_at<?";
        Object[] args={tenant,start.atStartOfDay(),end.plusDays(1).atStartOfDay(),tenant,start.atStartOfDay(),end.plusDays(1).atStartOfDay()};
        Long total=db.queryForObject("SELECT COUNT(*) FROM ("+union+") AS merchant_statement",Long.class,args);
        Object[] paged=Arrays.copyOf(args,8);paged[6]=pageSize;paged[7]=(long)(page-1)*pageSize;
        var entries=db.query("SELECT * FROM ("+union+") AS merchant_statement ORDER BY occurred_at DESC,source_ref DESC LIMIT ? OFFSET ?",(rs,n)->compare(tenant,rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getString(5),rs.getObject(6),rs.getString(7),rs.getString(8),rs.getString(9)),paged);
        return new Statement("LOCAL_SIMULATOR",true,"",from,to,page,pageSize,total,List.copyOf(entries));
    }
    private Entry compare(long tenant,String kind,String no,String ref,long amount,String currency,Object occurred,String originalTxn,String merchantId,String appId) {
        String code="MATCH", explanation="商户与商城记录一致";Long expected=null;
        if(ref==null || originalTxn==null || !"LOCAL-MERCHANT".equals(merchantId) || !"LOCAL-APP".equals(appId) || !"CNY".equals(currency)) {code="PROVIDER_INVALID";explanation="商户交易号或币种待核实";}
        else if("PAYMENT".equals(kind)) {
            var receipts=db.queryForList("SELECT transaction_id,amount_fen FROM cocoflash_payment_receipt WHERE order_no=?",no);
            expected=db.queryForObject("SELECT CAST(JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.totalFen')) AS UNSIGNED) FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",Long.class,tenant,no);
            if(expected==null || amount!=expected) {code="PAYMENT_MISMATCH";explanation="商户实收金额与原订单金额不一致";}
            else if(receipts.isEmpty()) {code="PAYMENT_NOT_RECORDED";explanation="商户显示已收款，商城尚未确认";}
            else if(receipts.size()!=1 || !Objects.equals(ref,receipts.get(0).get("transaction_id")) || amount!=((Number)receipts.get(0).get("amount_fen")).longValue()) {code="PAYMENT_MISMATCH";explanation="收款编号或金额不一致";}
        } else {
            var actual=db.queryForList("SELECT transaction_id,amount_fen FROM cocoflash_mock_wechat_trade WHERE order_no=? AND state='SUCCESS'",no);
            var receipts=db.queryForList("SELECT transaction_id,amount_fen FROM cocoflash_payment_receipt WHERE order_no=?",no);
            if(actual.size()!=1 || !Objects.equals(originalTxn,actual.get(0).get("transaction_id")) || receipts.size()!=1 || !Objects.equals(originalTxn,receipts.get(0).get("transaction_id"))) return new Entry(kind,no,ref,amount,null,currency,occurred,"REFUND_REVIEW","退款与商城原付款交易待核实");
            long paid=((Number)receipts.get(0).get("amount_fen")).longValue();
            Long orderTotal=db.queryForObject("SELECT CAST(JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.totalFen')) AS UNSIGNED) FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",Long.class,tenant,no);
            if(orderTotal==null || orderTotal!=paid || ((Number)actual.get(0).get("amount_fen")).longValue()!=paid) return new Entry(kind,no,ref,amount,null,currency,occurred,"REFUND_REVIEW","商城原付款金额或商户实收待核实");
            var cases=db.queryForList("SELECT state,approved_fen FROM cocoflash_after_sale WHERE tenant_id=? AND order_no=? AND refund_no=?",tenant,no,ref);
            if(cases.isEmpty()) {
                var cancel=db.queryForList("SELECT o.state FROM cocoflash_purchase_order o JOIN cocoflash_mock_refund r ON r.order_no=o.order_no WHERE o.tenant_id=? AND o.order_no=? AND r.refund_no=? AND r.purpose='CANCEL_FULL'",tenant,no,ref);
                if(cancel.size()!=1) {code="REFUND_NOT_RECORDED";explanation="商户退款无商城对应意图，待核实";}
                else {
                    var prior=db.queryForList("SELECT state,approved_fen,refund_no,(updated_at<?) AS settled_before FROM cocoflash_after_sale WHERE tenant_id=? AND order_no=? AND state IN ('REFUNDED','REFUND_PENDING','AUTO_STOP_PENDING')",occurred,tenant,no);
                    long settled=0;boolean pending=false;
                    for(var row:prior) {
                        Object timing=row.get("settled_before");boolean before=Boolean.TRUE.equals(timing) || (timing instanceof Number && ((Number)timing).intValue()==1);
                        if(!"REFUNDED".equals(row.get("state")) || row.get("approved_fen")==null || !before) {pending=true;continue;}
                        long approved=((Number)row.get("approved_fen")).longValue();
                        var proven=db.queryForList("SELECT state,amount_fen,transaction_id,(completed_at<?) AS provider_before FROM cocoflash_mock_refund WHERE order_no=? AND refund_no=?",occurred,no,row.get("refund_no"));
                        Object sourceTime=proven.size()==1?proven.get(0).get("provider_before"):null;
                        boolean providerBefore=Boolean.TRUE.equals(sourceTime) || (sourceTime instanceof Number && ((Number)sourceTime).intValue()==1);
                        if(proven.size()!=1 || !providerBefore || !"SUCCESS".equals(proven.get(0).get("state")) || !Objects.equals(originalTxn,proven.get(0).get("transaction_id")) || ((Number)proven.get(0).get("amount_fen")).longValue()!=approved) {pending=true;continue;}
                        settled=Math.addExact(settled,approved);
                    }
                    Integer unlinked=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_refund r LEFT JOIN cocoflash_after_sale a ON a.tenant_id=? AND a.order_no=r.order_no AND a.refund_no=r.refund_no WHERE r.order_no=? AND r.purpose<>'CANCEL_FULL' AND r.state IN ('SUCCESS','PENDING') AND (a.after_sale_no IS NULL OR a.state<>'REFUNDED')",Integer.class,tenant,no);
                    if(pending || unlinked!=0 || settled<0 || settled>paid) {code="REFUND_REVIEW";explanation="已有售后退款结果或原付款余额待核实";}
                    else {
                        expected=paid-settled;
                        if(amount!=expected) {code="REFUND_MISMATCH";explanation="商户退款金额与商城应退余额不一致";}
                        else if(!"REFUNDED".equals(cancel.get(0).get("state"))) {code="REFUND_NOT_RECORDED";explanation="商户退款已完成，商城确认或库存释放待核实";}
                    }
                }
            } else if(cases.size()!=1 || cases.get(0).get("approved_fen")==null) {code="REFUND_REVIEW";explanation="商城售后批准金额待核实";}
            else {
                expected=((Number)cases.get(0).get("approved_fen")).longValue();
                if(amount!=expected || expected<0 || expected>paid) {code="REFUND_MISMATCH";explanation="商户退款金额与商城售后批准金额不一致";}
                else if(!"REFUNDED".equals(cases.get(0).get("state"))) {code="REFUND_NOT_RECORDED";explanation="商户退款已完成，商城售后确认待核实";}
            }
        }
        return new Entry(kind,no,ref,amount,expected,currency,occurred,code,explanation);
    }
    public Map<String,Object> reconcile(long tenant,long actor,String from,String to) {
        return tx.execute(status -> reconcileSnapshot(tenant,actor,from,to));
    }
    private Map<String,Object> reconcileSnapshot(long tenant,long actor,String from,String to) {
        var first=statement(tenant,from,to,1,100);if(!first.sourceComplete()) return Map.of("sourceComplete",false,"reason",first.reason(),"checked",0);
        if(first.total()>1000) throw new IllegalArgumentException("账单过多，请缩短日期范围");
        var entries=new ArrayList<Entry>(first.entries());
        for(int page=2;entries.size()<first.total();page++) {
            var next=statement(tenant,from,to,page,100);
            if(!next.sourceComplete() || next.entries().isEmpty()) return Map.of("sourceComplete",false,"reason","模拟商户账单缺页，待核实","checked",0);
            entries.addAll(next.entries());
        }
        if(!available()) return Map.of("sourceComplete",false,"reason","模拟商户账单暂不可查","checked",0);
        tx.executeWithoutResult(status->{
            for(var e:entries) {
                String kind="PAYMENT".equals(e.kind())?"PAYMENT_DIFFERENCE":"REFUND_DIFFERENCE";
                observe(tenant,actor,e.orderNo(),kind,e.sourceRef(),!"MATCH".equals(e.comparison()),e.explanation(),e.amountFen(),e.expectedFen(),e.currency());
                if("PAYMENT".equals(e.kind()) && "MATCH".equals(e.comparison())) {
                    Integer receipt=db.queryForObject("SELECT COUNT(*) FROM cocoflash_payment_receipt WHERE order_no=?",Integer.class,e.orderNo());
                    Integer handoff=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_handoff WHERE order_no=? AND state='ACCEPTED'",Integer.class,e.orderNo());
                    var owners=db.query("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",(rs,n)->rs.getLong(1),tenant,e.orderNo());
                    if(owners.size()==1) {
                        String state=orders.get(tenant,owners.get(0),e.orderNo()).state();
                        if(!"HISTORIC_REVIEW".equals(state)) {
                            boolean needsHandoff=Set.of("PAID_PENDING_HANDOFF","PAID_WAIT_WAREHOUSE").contains(state);
                            observe(tenant,actor,e.orderNo(),"PAID_NO_WAREHOUSE",e.sourceRef(),receipt==1 && handoff==0 && needsHandoff,"已收款，原单交仓尚待核实",null,null,null);
                        }
                    }
                }
            }
        });
        return Map.of("sourceComplete",true,"reason","","checked",entries.size());
    }
    private void observe(long tenant,long actor,String no,String kind,String reference,boolean open,String reason,Long amount,Long expected,String currency) {
        if(reference==null || reference.isBlank()) reference="UNKNOWN";
        var previous=db.queryForList("SELECT state,reason FROM cocoflash_desk_exception WHERE tenant_id=? AND order_no=? AND kind=? AND issue_key=?",tenant,no,kind,reference);
        String before=previous.isEmpty()?"NONE":(String)previous.get(0).get("state");String after=open?"OPEN":"RESOLVED";
        if (("PAYMENT_DIFFERENCE".equals(kind) || "REFUND_DIFFERENCE".equals(kind)) && (open || !previous.isEmpty()) && (!before.equals(after) || (open && !Objects.equals(reason,previous.get(0).get("reason"))))) {
            db.update("INSERT INTO cocoflash_desk_finance_audit(tenant_id,order_no,kind,issue_key,actor_id,action,reason,before_state,after_state,amount_fen,expected_fen,currency,created_at) VALUES (?,?,?,?,?,'RECONCILE',?,?,?,?,?,?,NOW(3))",tenant,no,kind,reference,actor,reason,before,after,amount,expected,currency);
        }
        if ("PAID_NO_WAREHOUSE".equals(kind) && (open || !previous.isEmpty()) && !before.equals(after)) db.update("INSERT INTO cocoflash_desk_audit(tenant_id,actor_id,order_no,action,reason,before_state,after_state,created_at) VALUES (?,?,?,'WAREHOUSE_RECONCILE',?,?,?,NOW(3))",tenant,actor,no,reason,before,after);
        String next=switch(kind) {case "PAYMENT_DIFFERENCE" -> "按原商户交易号核实收款及商城记录";case "REFUND_DIFFERENCE" -> "按原退款号核实商户结果及商城记录";default -> "按原销售单核实交仓，必要时使用原单补办";};
        if(open) db.update("INSERT INTO cocoflash_desk_exception(tenant_id,order_no,kind,issue_key,state,reason,next_action,source_ref,first_seen,last_checked) VALUES (?,?,?,?,'OPEN',?,?,?,NOW(3),NOW(3)) ON DUPLICATE KEY UPDATE state='OPEN',reason=VALUES(reason),next_action=VALUES(next_action),source_ref=VALUES(source_ref),last_checked=NOW(3)",tenant,no,kind,reference,reason,next,reference);
        else db.update("UPDATE cocoflash_desk_exception SET state='RESOLVED',last_checked=NOW(3) WHERE tenant_id=? AND order_no=? AND kind=? AND issue_key=?",tenant,no,kind,reference);
    }
    public List<Map<String,Object>> exceptions(long tenant,int page,int size) {
        if(page<1 || size<1 || size>100) throw new IllegalArgumentException("页码不正确");
        return db.queryForList("SELECT order_no AS orderNo,kind,issue_key AS issueKey,state,reason,next_action AS nextAction,source_ref AS sourceRef,owner_id AS ownerId,first_seen AS firstSeen,last_checked AS lastChecked FROM cocoflash_desk_exception WHERE tenant_id=? ORDER BY last_checked DESC,order_no LIMIT ? OFFSET ?",tenant,size,(long)(page-1)*size);
    }
    public List<Map<String,Object>> operationsExceptions(long tenant,int page,int size) {
        if(page<1 || size<1 || size>100) throw new IllegalArgumentException("页码不正确");
        return db.queryForList("SELECT order_no AS orderNo,kind,issue_key AS issueKey,state,reason,next_action AS nextAction,source_ref AS sourceRef,owner_id AS ownerId,first_seen AS firstSeen,last_checked AS lastChecked FROM cocoflash_desk_exception WHERE tenant_id=? AND kind='PAID_NO_WAREHOUSE' ORDER BY last_checked DESC,order_no LIMIT ? OFFSET ?",tenant,size,(long)(page-1)*size);
    }
    public List<Map<String,Object>> audit(long tenant,String no,int page,int size) {
        if(no==null || page<1 || size<1 || size>100) throw new IllegalArgumentException("订单或页码不正确");
        Integer count=db.queryForObject("SELECT COUNT(*) FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",Integer.class,tenant,no);
        if(!Integer.valueOf(1).equals(count)) throw new IllegalArgumentException("订单不存在");
        return db.queryForList("SELECT actor_id AS actorId,action,reason,before_state AS beforeState,after_state AS afterState,created_at AS createdAt FROM cocoflash_desk_audit WHERE tenant_id=? AND order_no=? ORDER BY id DESC LIMIT ? OFFSET ?",tenant,no,size,(long)(page-1)*size);
    }
    public Map<String,Object> financeAudit(long tenant,String no,int page,int size) {
        if(no==null || page<1 || size<1 || size>100) throw new IllegalArgumentException("订单或页码不正确");
        Integer owned=db.queryForObject("SELECT COUNT(*) FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",Integer.class,tenant,no);
        if(!Integer.valueOf(1).equals(owned)) throw new IllegalArgumentException("订单不存在");
        var records=db.queryForList("SELECT a.order_no AS orderNo,a.kind,a.issue_key AS issueKey,a.actor_id AS actorId,COALESCE(u.nickname,CASE WHEN a.actor_id=0 THEN '系统' ELSE '未知员工' END) AS actorName,a.action,a.reason,a.before_state AS beforeState,a.after_state AS afterState,a.amount_fen AS amountFen,a.expected_fen AS expectedFen,a.currency,a.created_at AS createdAt FROM cocoflash_desk_finance_audit a LEFT JOIN system_users u ON u.id=a.actor_id AND u.tenant_id=a.tenant_id WHERE a.tenant_id=? AND a.order_no=? AND a.kind IN ('PAYMENT_DIFFERENCE','REFUND_DIFFERENCE') ORDER BY a.id DESC LIMIT ? OFFSET ?",tenant,no,size,(long)(page-1)*size);
        return Map.of("records",records,"legacyHistory","UNKNOWN");
    }
    public void assign(long tenant,long actor,String no,String kind,String key,String reason) {
        if(no==null || kind==null || key==null || reason==null || reason.isBlank() || reason.length()>500) throw new IllegalArgumentException("处理原因不完整");
        tx.executeWithoutResult(status->{
            var rows=db.queryForList("SELECT state,owner_id FROM cocoflash_desk_exception WHERE tenant_id=? AND order_no=? AND kind=? AND issue_key=? FOR UPDATE",tenant,no,kind,key);
            if(rows.size()!=1 || !"OPEN".equals(rows.get(0).get("state"))) throw new IllegalArgumentException("待办不存在或已关闭");
            db.update("UPDATE cocoflash_desk_exception SET owner_id=? WHERE tenant_id=? AND order_no=? AND kind=? AND issue_key=?",actor,tenant,no,kind,key);
            db.update("INSERT INTO cocoflash_desk_audit(tenant_id,actor_id,order_no,action,reason,before_state,after_state,created_at) VALUES (?,?,?,'ASSIGN',?,'OPEN','OPEN',NOW(3))",tenant,actor,no,reason);
            if ("PAYMENT_DIFFERENCE".equals(kind) || "REFUND_DIFFERENCE".equals(kind)) {
                int written=db.update("INSERT INTO cocoflash_desk_finance_audit(tenant_id,order_no,kind,issue_key,actor_id,action,reason,before_state,after_state,amount_fen,expected_fen,currency,created_at) SELECT ?,?,?,?,?,'ASSIGN',?,'OPEN','OPEN',amount_fen,expected_fen,currency,NOW(3) FROM cocoflash_desk_finance_audit WHERE tenant_id=? AND order_no=? AND kind=? AND issue_key=? ORDER BY id DESC LIMIT 1",tenant,no,kind,key,actor,reason,tenant,no,kind,key);
                if(written==0) db.update("INSERT INTO cocoflash_desk_finance_audit(tenant_id,order_no,kind,issue_key,actor_id,action,reason,before_state,after_state,created_at) VALUES (?,?,?,?,?,'ASSIGN',?,'OPEN','OPEN',NOW(3))",tenant,no,kind,key,actor,reason);
            }
        });
    }

}
