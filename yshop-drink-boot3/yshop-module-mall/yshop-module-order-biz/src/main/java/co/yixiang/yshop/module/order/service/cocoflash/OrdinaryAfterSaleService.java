package co.yixiang.yshop.module.order.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

/** Ordinary after-sales against frozen original lines. ERP inputs are private local fixture tables only. */
@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class OrdinaryAfterSaleService {
    public static class StrictInt extends com.fasterxml.jackson.databind.JsonDeserializer<Integer> {
        @Override public Integer deserialize(com.fasterxml.jackson.core.JsonParser parser, com.fasterxml.jackson.databind.DeserializationContext context) throws java.io.IOException {
            if (!parser.hasToken(com.fasterxml.jackson.core.JsonToken.VALUE_NUMBER_INT)) throw com.fasterxml.jackson.databind.JsonMappingException.from(parser,"盒数必须是整数");
            return parser.getIntValue();
        }
    }
    public record Line(String lineId, @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=StrictInt.class) int boxes, String parcelId) {}
    public record Apply(String orderNo, String requestKey, String requestedRemedy, String reasonCode,
                        String details, Boolean sealed, List<Line> lines) {}
    public record Identity(String afterSaleNo) {}
    public record Tracking(String afterSaleNo, String trackingNo) {}
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private co.yixiang.yshop.framework.security.core.service.SecurityFrameworkService security;
    private final SupplierPort supplier;
    private final JdbcTemplate db; private final PurchaseOrderStore orders; private final ShipmentReadback shipments;
    private final LocalWechatLedger merchant; private final RetailAutoRefund auto; private final TransactionTemplate tx; private final ObjectMapper json; private final String faultFile;
    public OrdinaryAfterSaleService(JdbcTemplate db, PurchaseOrderStore orders, ShipmentReadback shipments,
                                    LocalWechatLedger merchant, RetailAutoRefund auto, TransactionTemplate tx, ObjectMapper json, SupplierPort supplier, @Value("${cocoflash.payment.mock.fault-file:}") String faultFile) {
        this.supplier=supplier;this.db=db;this.orders=orders;this.shipments=shipments;this.merchant=merchant;this.auto=auto;
        this.tx=tx==null ? null : new TransactionTemplate(tx.getTransactionManager(),tx);
        if (this.tx!=null) this.tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.json=json;this.faultFile=faultFile;
    }
    private static final ZoneId CHINA=ZoneId.of("Asia/Shanghai");
    private static LocalDate chinaDate(long instant) {
        return Instant.ofEpochMilli(instant).atZone(CHINA).toLocalDate();
    }
    private static Integer procurementDays(PurchaseOrderStore.OrderView order) {
        var snapshot=order.snapshot();
        if ("RETAIL".equals(snapshot.role())) return null;
        if (!"STORE".equals(snapshot.role()) && !"WHOLESALE".equals(snapshot.role()))
            throw new IllegalArgumentException("原订单身份待核实");
        Integer days=snapshot.procurementReturnDays();
        if (days!=null && days<1) throw new IllegalArgumentException("原订单进货期限待核实");
        return days==null ? 7 : days;
    }
    private static boolean dispatched(ShipmentReadback.Parcel parcel,long submitted) {
        return parcel.trackingNo()!=null && !parcel.trackingNo().isBlank() && parcel.dispatchedAt()!=null
                && parcel.dispatchedAt()>0 && parcel.dispatchedAt()<=submitted;
    }
    public Map<String,Object> apply(long tenant,long member,Apply req) {
        if (req==null || req.orderNo()==null || req.requestKey()==null || !req.requestKey().matches("[A-Za-z0-9_-]{8,128}"))
            throw new IllegalArgumentException("订单号或申请编号不正确");
        long submitted=System.currentTimeMillis();
        LocalDate submittedDate=chinaDate(submitted);
        LocalDateTime submittedAt=Instant.ofEpochMilli(submitted).atZone(ZoneId.systemDefault()).toLocalDateTime();
        String hash=hash(req);
        return tx.execute(status -> {
            var owner=db.queryForList("SELECT id FROM yshop_user WHERE tenant_id=? AND id=? AND status=0 AND deleted=0 FOR UPDATE",tenant,member);
            if (owner.size()!=1) throw new IllegalArgumentException("会员身份不可用");
            var locks=db.queryForList("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=? FOR UPDATE",tenant,member,req.orderNo());
            if (locks.size()!=1) throw new IllegalArgumentException("原订单不存在");
            var previous=db.queryForList("SELECT after_sale_no,request_hash FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND request_key=?",tenant,member,req.requestKey());
            if (!previous.isEmpty()) {
                if (!hash.equals(previous.get(0).get("request_hash"))) throw new IllegalArgumentException("申请编号已用于其他内容");
                return detail(tenant,member,(String)previous.get(0).get("after_sale_no"));
            }
            var rejected=db.queryForList("SELECT order_no,request_hash,reason FROM cocoflash_after_sale_rejection WHERE tenant_id=? AND member_id=? AND request_key=?",tenant,member,req.requestKey());
            if (!rejected.isEmpty()) {
                var prior=rejected.get(0);
                if (!Objects.equals(req.orderNo(),prior.get("order_no")) || !hash.equals(prior.get("request_hash"))) throw new IllegalArgumentException("申请编号已用于其他内容");
                return Map.of("_rejected",prior.get("reason"));
            }
            try {
                if (req.requestedRemedy()==null || !Set.of("REFUND_ONLY","RETURN_REFUND").contains(req.requestedRemedy())
                        || req.reasonCode()==null || !Set.of("QUALITY","WRONG_ITEM","DAMAGED","MISSING","LOST","SELLER_UNABLE","PERSONAL").contains(req.reasonCode())
                        || req.details()==null || req.details().length()>500 || req.lines()==null || req.lines().isEmpty())
                    throw new ValidationRejection("售后申请资料不完整");
            var order=orders.get(tenant,member,req.orderNo());
            ensureOriginal(order);
            Integer days=procurementDays(order);
            var intakeParcels=new LinkedHashMap<String,ShipmentReadback.Parcel>();
            Map<String,Signature> prior=days==null ? Map.of() : priorSignatures(tenant,member,order.orderNo());
            if (days!=null && !"QUALITY".equals(req.reasonCode())) throw new ValidationRejection("进货订单仅受理质量问题");
            if ("PERSONAL".equals(req.reasonCode()) && req.lines().stream().anyMatch(l -> l != null && l.parcelId()!=null && !l.parcelId().isBlank()) && (req.sealed()==null || !"RETURN_REFUND".equals(req.requestedRemedy()))) throw new ValidationRejection("已签收的个人原因退货需要说明密封情况并选择退货退款");
            var originals=new HashMap<String,PurchaseOrderStore.OrderLine>(); for (var line:order.lines()) originals.put(line.lineId(),line);
            var seen=new HashSet<String>(); var requested=new HashMap<String,Integer>(); long amount=0; int selected=0;
            ShipmentReadback.Result shipped=null;
            boolean dateRequired=("PERSONAL".equals(req.reasonCode()) && req.lines().stream().anyMatch(l -> l != null && l.parcelId()!=null && !l.parcelId().isBlank())) || (!"RETAIL".equals(order.snapshot().role()) && "QUALITY".equals(req.reasonCode()));
            if (dateRequired || req.lines().stream().anyMatch(l -> l != null && l.parcelId()!=null && !l.parcelId().isBlank())) { shipped=shipments.memberReadOnly(tenant,member,req.orderNo()); if (shipped.incompleteReason()!=null || "UNKNOWN".equals(shipped.state())) throw new IllegalArgumentException("签收包裹资料待核实"); }
            for (var line:req.lines()) {
                if (line==null || line.lineId()==null || line.boxes()<=0 || !seen.add(line.lineId()+":"+(line.parcelId()==null?"":line.parcelId()))) throw new ValidationRejection("原订单行或盒数不正确");
                var original=originals.get(line.lineId()); if (original==null) throw new ValidationRejection("原订单行不存在"); if (original.unitFen()==null) throw new IllegalArgumentException("原订单价格待核实");
                long reserved=reservedBoxes(tenant,member,req.orderNo(),line.lineId(),null);
                int requestedBoxes=Math.addExact(requested.getOrDefault(line.lineId(),0),line.boxes());
                if (requestedBoxes>original.boxes()-reserved) throw new ValidationRejection("申请盒数超过原订单可退盒数");
                requested.put(line.lineId(),requestedBoxes);
                if (dateRequired || (line.parcelId()!=null && !line.parcelId().isBlank())) {
                    if (line.parcelId()==null || line.parcelId().isBlank()) throw new ValidationRejection("请选择原订单包裹");
                    var pkg=shipped.packages().stream().filter(p -> line.parcelId().equals(p.parcelId())).findFirst().orElseThrow(() -> new ValidationRejection("包裹不存在"));
                    var count=pkg.lines().stream().filter(l -> line.lineId().equals(l.lineId())).mapToInt(ShipmentReadback.Line::boxes).sum();
                    long used=reservedBoxes(tenant,member,req.orderNo(),line.lineId(),line.parcelId());
                    if ((days==null && pkg.signedAt()==null) || count-used<line.boxes()) throw new ValidationRejection("包裹尚未签收或可申请盒数不足");
                    if (days!=null && !dispatched(pkg,submitted)) throw new IllegalArgumentException("包裹发货资料待核实");
                    LocalDate signed=knownDate(pkg,prior.get(pkg.parcelId()));
                    if (days!=null) intakeParcels.putIfAbsent(pkg.parcelId(),pkg);
                    if (dateRequired && signed!=null) {
                        if (submittedDate.isBefore(signed)) throw new IllegalArgumentException("签收日期待核实");
                        if (submittedDate.isAfter(signed.plusDays(days==null ? 7 : days))) throw new ValidationRejection("已超过申请期限");
                    }
                }
                amount=Math.addExact(amount,Math.multiplyExact((long)original.unitFen(),line.boxes())); selected=Math.addExact(selected,line.boxes());
            }
            if ("SELLER_UNABLE".equals(req.reasonCode()) && selected==order.snapshot().boxes()) amount=Math.addExact(amount,order.snapshot().freightFen());
            long active=reservedAmount(tenant,member,req.orderNo());
            Long other=db.queryForObject("SELECT COALESCE(SUM(amount_fen),0) FROM cocoflash_mock_refund WHERE order_no=? AND purpose='CANCEL_FULL' AND state IN ('SUCCESS','PENDING')",Long.class,req.orderNo());
            if (Math.addExact(Math.addExact(active,other),amount)>order.snapshot().totalFen()) throw new IllegalArgumentException("申请金额超过原付款余额");
            String id=id(), refund=id(); LocalDateTime now=submittedAt;
            db.update("INSERT INTO cocoflash_after_sale(after_sale_no,order_no,tenant_id,member_id,request_key,request_hash,remedy,reason_code,details,sealed,state,reserved_fen,refund_no,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,'WAIT_STAFF',?,?,?,?)",id,req.orderNo(),tenant,member,req.requestKey(),hash,req.requestedRemedy(),req.reasonCode(),req.details(),req.sealed(),amount,refund,now,now);
            for (var line:req.lines()) db.update("INSERT INTO cocoflash_after_sale_line(after_sale_no,line_id,parcel_id,boxes,unit_fen) VALUES (?,?,?,?,?)",id,line.lineId(),line.parcelId()==null?"":line.parcelId(),line.boxes(),originals.get(line.lineId()).unitFen());
            for (var parcel:intakeParcels.values()) {
                LocalDate signed=parcel.signedAt()==null ? null : chinaDate(parcel.signedAt());
                db.update("INSERT INTO cocoflash_after_sale_signature(after_sale_no,parcel_id,order_no,tracking_no,dispatched_ms,submitted_ms,submitted_date,return_days,signed_date,proof_type) VALUES (?,?,?,?,?,?,?,?,?,?)",
                        id,parcel.parcelId(),order.orderNo(),parcel.trackingNo(),parcel.dispatchedAt(),submitted,submittedDate,days,
                        signed,signed==null ? null : "ORIGINAL_SHIPMENT");
            }
            db.update("UPDATE cocoflash_after_sale SET binding_hash=? WHERE after_sale_no=?",binding(id),id);
            ensureCapacity(tenant,member,order);
            if (days==null) auto.choose(tenant,member,order,id,submittedAt);
            return detail(tenant,member,id);
            } catch (ValidationRejection rejection) {
                db.update("INSERT INTO cocoflash_after_sale_rejection(tenant_id,member_id,request_key,order_no,request_hash,reason,created_at) VALUES (?,?,?,?,?,?,?)",tenant,member,req.requestKey(),req.orderNo(),hash,rejection.getMessage(),LocalDateTime.now());
                return Map.of("_rejected",rejection.getMessage());
            }
        });
    }
    private static final class ValidationRejection extends RuntimeException {
        ValidationRejection(String message) { super(message); }
    }
    public Map<String,Object> detail(long tenant,long member,String id) {
        if (tx==null) throw new IllegalArgumentException("售后资料待核实");
        return tx.execute(status -> {
            locked(tenant,member,id);
            var result=detailLocked(tenant,member,id);
            var staff=staffDetailLocked(tenant,id,result);
            @SuppressWarnings("unchecked") var shared=(Map<String,Object>)staff.get("decision");
            var customer=new LinkedHashMap<String,Object>(shared);
            if (staff.get("signatureChecks") instanceof List<?> checks && !checks.isEmpty() && "VERIFY".equals(customer.get("status"))) {
                customer.put("reason",customer.get("statusText"));
            }
            var actions=new ArrayList<String>();
            actions.add("CHECK");
            if ("AWAIT_RETURN".equals(customer.get("status"))) actions.add("TRACK");
            customer.put("actions",actions);
            result.put("decision",customer);
            return result;
        });
    }
    private Map<String,Object> detailLocked(long tenant,long member,String id) {
        var rows=db.queryForList("SELECT request_key AS requestKey,after_sale_no AS afterSaleNo,order_no AS orderNo,remedy,reason_code AS reasonCode,details,sealed,state,decision_reason AS decisionReason,reserved_fen AS reservedFen,approved_fen AS approvedFen,approved_remedy AS approvedRemedy,refund_no AS refundNo,tracking_no AS trackingNo,return_address AS returnAddress,receipt_reason AS receiptReason,refund_reason AS refundReason,created_at AS createdAt,updated_at AS updatedAt FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND after_sale_no=?",tenant,member,id);
        if (rows.size()!=1) throw new IllegalArgumentException("售后单不存在");
        Map<String,Object> result=new LinkedHashMap<>(rows.get(0));
        if ("WAIT_ERP".equals(result.get("state"))) result.put("state","WAIT_STAFF");
        result.put("simulated",true);
        var lines=db.queryForList("SELECT l.line_id AS lineId,l.parcel_id AS parcelId,l.boxes,l.unit_fen AS unitFen,e.boxes AS effectiveBoxes FROM cocoflash_after_sale_line l LEFT JOIN cocoflash_return_effective_line e ON e.after_sale_no=l.after_sale_no AND e.line_id=l.line_id AND e.parcel_id=l.parcel_id WHERE l.after_sale_no=? ORDER BY l.line_id,l.parcel_id",id);
        var row=staffRow(tenant,(String)result.get("orderNo"),id,false);
        RefundFact fact=refundFact(tenant,member,id,row);
        WaitingHistory waiting=waitingHistory(id,row);
        boolean recordedConflict=recordedInstructionConflict(id,row);
        if (recordedConflict) {
            result.put("state","REFUND_PENDING");
            result.put("refundReason","历史退款记录待核实");
        }
        if (!waiting.pristine()) result.put("refundReason","历史处理记录待核实");
        if (waiting.pending()) {
            result.put("state","REFUND_PENDING");
            result.put("refundReason","历史处理记录待核实");
        }
        boolean refundConflict=fact==null && merchantRecordCount(id,row)>0;
        boolean receiptVerified=effectiveReceiptValid(tenant,member,id,row);
        result.put("receiptVerified",receiptVerified);
        for (var line:lines) {
            line.put("occupiedBoxes",(recordedConflict || (refundConflict && "DECLINED".equals(row.get("state")))) ? ((Number)line.get("boxes")).longValue() : occupiedBoxes(row,fact,receiptVerified,line.get("boxes"),line.get("effectiveBoxes")));
        }
        result.put("lines",lines);
        result.put("refund",fact==null?null:Map.of("state",fact.state(),"amountFen",fact.amount(),"simulated",true));
        if (("REFUNDED".equals(result.get("state")) && (fact==null || !"SUCCESS".equals(fact.state())))
                || ("REFUND_FAILED".equals(result.get("state")) && (fact==null || !"FAILED".equals(fact.state())))) {
            result.put("state","REFUND_PENDING");
            result.put("refundReason","退款记录待核实");
        }
        String blocked=null;
        try { verifyBinding(row,id); } catch (IllegalArgumentException invalid) { blocked="历史申请原始资料待核实，暂不能审核或退款"; }
        if (!waiting.pristine() || recordedConflict) blocked="历史审核或退款记录待核实，暂不能审核或退款";
        if (refundConflict) {
            blocked="退款记录待核实，暂不能审核或退款";
            result.put("refundReason","退款记录待核实");
        }
        if (blocked==null && Set.of("WAIT_STAFF","WAIT_ERP","WAIT_RETURN","READY_REFUND","REFUND_PENDING","AUTO_STOP_PENDING").contains(row.get("state")) && fact==null) {
            try {
                var order=orders.get(tenant,member,(String)row.get("order_no"));
                if (capacityOverrun(tenant,member,order)) blocked="原订单售后数量或金额待核实，暂不能同意或退款";
            } catch (IllegalArgumentException | IllegalStateException invalid) { blocked="原订单售后资料待核实，暂不能审核或退款"; }
        }
        result.put("reviewBlockedReason",blocked);
        String remedy=result.get("approvedRemedy")!=null?(String)result.get("approvedRemedy"):(String)result.get("remedy"), reason=(String)result.get("reasonCode");
        result.put("returnPostage",!"RETURN_REFUND".equals(remedy)?"NONE":"PERSONAL".equals(reason)?"BUYER":Set.of("QUALITY","WRONG_ITEM","DAMAGED").contains(reason)?"SELLER":"PENDING_REVIEW");
        result.put("warehouseReceipts",supplier.isNative()?List.of():db.queryForList("SELECT line_id AS lineId,parcel_id AS parcelId,boxes,lot,result FROM cocoflash_mock_after_sale_receipt WHERE after_sale_no=? ORDER BY line_id,parcel_id",id));
        result.put("warehouseReceiptItems",supplier.isNative()?List.of():db.queryForList("SELECT line_id AS lineId,parcel_id AS parcelId,CONVERT(erp_instance USING utf8mb4) AS erpInstance,CONVERT(erp_sku_id USING utf8mb4) AS erpSkuId,boxes,lot,result FROM cocoflash_mock_return_receipt_item WHERE after_sale_no=? ORDER BY id",id));
        result.put("receiptEvidence",supplier.isNative()?List.of():db.queryForList("SELECT evidence_hash AS evidenceHash,observed_at AS observedAt FROM cocoflash_return_receipt_evidence WHERE after_sale_no=? ORDER BY observed_at,evidence_hash",id));
        var automatic=supplier.isNative()?List.<Map<String,Object>>of():db.queryForList("SELECT rule_name AS ruleName,state FROM cocoflash_retail_auto_claim WHERE after_sale_no=?",id);
        result.put("automaticRefund",automatic.isEmpty()?null:automatic.get(0));
        result.put("fulfilmentActions",supplier.isNative()?List.of():db.queryForList("SELECT line_id AS lineId,boxes,outcome FROM cocoflash_mock_retail_stop WHERE after_sale_no=? ORDER BY line_id",id));
        return result;
    }
    public List<Map<String,Object>> list(long tenant,long member,String orderNo) {
        orders.get(tenant,member,orderNo);
        return db.query("SELECT after_sale_no FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND order_no=? ORDER BY created_at DESC",(rs,n)->detail(tenant,member,rs.getString(1)),tenant,member,orderNo);
    }
    public Map<String,Object> overview(long tenant,long member,String orderNo) {
        return tx.execute(status -> {
            lockOrder(tenant,orderNo);
            var order=orders.get(tenant,member,orderNo);
            var cases=list(tenant,member,orderNo);
            var remaining=new ArrayList<Map<String,Object>>();
            boolean valid=true;
            try { ensureOriginal(order); if (capacityOverrun(tenant,member,order)) valid=false; }
            catch (IllegalArgumentException | IllegalStateException invalid) { valid=false; }
            var shipment=shipments.memberReadOnly(tenant,member,orderNo);
            Long cancel=db.queryForObject("SELECT COALESCE(SUM(amount_fen),0) FROM cocoflash_mock_refund WHERE order_no=? AND purpose='CANCEL_FULL' AND state IN ('SUCCESS','PENDING')",Long.class,orderNo);
            long budget=cancel==null || order.snapshot().totalFen()==null ? 0 : Math.max(0,order.snapshot().totalFen()-reservedAmount(tenant,member,orderNo)-cancel);
            boolean retail="RETAIL".equals(order.snapshot().role()), eligible=false;
            Integer days=procurementDays(order);
            Map<String,Signature> prior=Map.of();
            if (!retail) {
                try { prior=priorSignatures(tenant,member,orderNo); }
                catch (IllegalArgumentException invalid) { valid=false; }
            }
            long now=System.currentTimeMillis();
            LocalDate today=chinaDate(now);
            for (var line:order.lines()) {
                long left=Math.max(0,line.boxes()-reservedBoxes(tenant,member,orderNo,line.lineId(),null));
                long affordable=line.unitFen()==null || line.unitFen()<=0 ? 0 : budget/line.unitFen();
                long cap=Math.min(left,affordable), eligibleTotal=0;
                var parcels=new ArrayList<Map<String,Object>>();
                if (shipment.incompleteReason()==null && !"UNKNOWN".equals(shipment.state())) for (var parcel:shipment.packages()) {
                    if ((retail && parcel.signedAt()==null) || (!retail && !dispatched(parcel,now))) continue;
                    LocalDate signed;
                    try { signed=knownDate(parcel,prior.get(parcel.parcelId())); }
                    catch (IllegalArgumentException conflict) { continue; }
                    LocalDate deadline=retail || signed==null ? null : signed.plusDays(days);
                    if (deadline!=null && (today.isBefore(signed) || today.isAfter(deadline))) continue;
                    long count=parcel.lines().stream().filter(l -> line.lineId().equals(l.lineId())).mapToLong(ShipmentReadback.Line::boxes).sum();
                    long available=Math.min(cap,Math.max(0,count-reservedBoxes(tenant,member,orderNo,line.lineId(),parcel.parcelId())));
                    if (available>0) {
                        var item=new LinkedHashMap<String,Object>();
                        item.put("lineId",line.lineId()); item.put("parcelId",parcel.parcelId());
                        item.put("boxes",available); item.put("selectable",true); item.put("signatureRequired",parcel.signedAt()==null);
                        if (deadline!=null) item.put("deadline",deadline.toString());
                        parcels.add(item);
                        eligibleTotal=Math.addExact(eligibleTotal,available);
                    }
                }
                long aggregate=retail?cap:Math.min(cap,eligibleTotal);
                if (aggregate>0) {
                    remaining.add(Map.of("lineId",line.lineId(),"parcelId","","boxes",aggregate,"selectable",retail,"signatureRequired",false));
                    remaining.addAll(parcels);
                    eligible=true;
                }
            }
            var result=new LinkedHashMap<String,Object>();
            result.put("cases",cases); result.put("canApply",valid && eligible); result.put("remaining",remaining);
            result.put("procurementReturnDays",days);
            return result;
        });
    }
    public Map<String,Object> tracking(long tenant,long member,Tracking req) {
        if (req==null || req.trackingNo()==null || !req.trackingNo().matches("[A-Za-z0-9-]{4,128}")) throw new IllegalArgumentException("寄回运单号不正确");
        return tx.execute(status->{var a=locked(tenant,member,req.afterSaleNo()); if (recordedInstructionConflict(req.afterSaleNo(),a)) throw new IllegalArgumentException("历史退款记录待核实"); if (!"WAIT_RETURN".equals(a.get("state"))) throw new IllegalArgumentException("当前无需填写寄回运单"); db.update("UPDATE cocoflash_after_sale SET tracking_no=?,updated_at=? WHERE after_sale_no=?",req.trackingNo(),LocalDateTime.now(),req.afterSaleNo()); return detail(tenant,member,req.afterSaleNo());});
    }
    public Map<String,Object> refresh(long tenant,long member,String id) {
        return tx.execute(status -> {
            var row=locked(tenant,member,id);
            if ("REFUND_PENDING".equals(row.get("state")) && !Set.of("REFUND_UNAVAILABLE","PAYMENT_READ_UNAVAILABLE").contains(fault())) {
                RefundFact fact=refundFact(tenant,member,id,row);
                if (fact!=null && Set.of("SUCCESS","FAILED").contains(fact.state())) {
                    db.update("UPDATE cocoflash_after_sale SET state=?,updated_at=? WHERE after_sale_no=? AND state='REFUND_PENDING'", "SUCCESS".equals(fact.state())?"REFUNDED":"REFUND_FAILED",LocalDateTime.now(),id);
                    auto.refundResult(id,fact.state());
                }
            }
            return reconcile(tenant,member,id);
        });
    }
    public Map<String,Object> recoverAuthorized(long tenant,long member,String id) {
        var result=tx.execute(status -> { var row=locked(tenant,member,id); if ("AUTO_STOP_PENDING".equals(row.get("state"))) { verifyBinding(row,id); var original=orders.get(tenant,member,(String)row.get("order_no")); ensureOriginal(original); ensureCase(original,id); try { if (!capacityOverrun(tenant,member,original)) auto.stop(tenant,member,id); } catch (IllegalArgumentException | IllegalStateException invalid) { /* Keep the automatic request pending until its original is clear. */ } } return reconcile(tenant,member,id); });
        if ("REFUND_PENDING".equals(result.get("state"))) {
            String fault=fault(); if (Set.of("REFUND_UNAVAILABLE","PAYMENT_READ_UNAVAILABLE").contains(fault)) return result;
            if (result.get("approvedFen")!=null && refundAuthorized(tenant,member,id,result)) {
                var row=staffRow(tenant,(String)result.get("orderNo"),id,false);
                if (!"REFUND_PENDING".equals(row.get("state"))) return detail(tenant,member,id);
                verifyBinding(row,id); var original=orders.get(tenant,member,(String)result.get("orderNo")); ensureOriginal(original); ensureCase(original,id);
                RefundFact existing=refundFact(tenant,member,id,row);
                Integer records=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no=? OR purpose=?",Integer.class,result.get("refundNo"),"AFTER_SALE:"+id);
                if (existing==null && records!=null && records>0) return detail(tenant,member,id);
                if (existing==null && !submitPendingRefund(tenant,member,id)) return detail(tenant,member,id);
                if ("AFTER_REFUND_COMMIT".equals(fault)) return detail(tenant,member,id);
                tx.executeWithoutResult(status -> {
                    var current=locked(tenant,member,id);
                    RefundFact fact=refundFact(tenant,member,id,current);
                    if (fact==null) return;
                    if ("SUCCESS".equals(fact.state())) {
                        db.update("UPDATE cocoflash_after_sale SET state='REFUNDED',updated_at=? WHERE after_sale_no=? AND state='REFUND_PENDING'",LocalDateTime.now(),id);
                        auto.refundResult(id,"SUCCESS");
                    } else if ("FAILED".equals(fact.state())) {
                        db.update("UPDATE cocoflash_after_sale SET state='REFUND_FAILED',updated_at=? WHERE after_sale_no=? AND state='REFUND_PENDING'",LocalDateTime.now(),id);
                        auto.refundResult(id,"FAILED");
                    }
                });
            }
        }
        return detail(tenant,member,id);
    }
    private boolean submitPendingRefund(long tenant,long member,String id) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            var a=locked(tenant,member,id);
            if (!"REFUND_PENDING".equals(a.get("state"))) return false;
            String no=(String)a.get("order_no");
            try {
                verifyBinding(a,id);
                var original=orders.get(tenant,member,no);
                ensureOriginal(original); ensureCase(original,id);
                if (!(a.get("approved_fen") instanceof Number amount) || !refundAuthorized(tenant,member,id,Map.of("approvedFen",amount.longValue()))) throw new IllegalArgumentException("退款授权待核实");
                RefundFact existing=refundFact(tenant,member,id,a);
                if (existing!=null) { db.update("UPDATE cocoflash_after_sale_decision_revision SET merchant_observed=TRUE WHERE after_sale_no=?",id); return true; }
                Integer observed=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_decision_revision WHERE after_sale_no=? AND merchant_observed=TRUE",Integer.class,id);
                Integer terminalObserved=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_terminal_observation WHERE after_sale_no=?",Integer.class,id);
                if (!Integer.valueOf(0).equals(observed) || !Integer.valueOf(0).equals(terminalObserved)) throw new IllegalArgumentException("已有退款结果待核实");
                Integer records=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no=? OR purpose=?",Integer.class,a.get("refund_no"),"AFTER_SALE:"+id);
                if (!Integer.valueOf(0).equals(records)) throw new IllegalArgumentException("退款记录待核实");
                ensureCapacity(tenant,member,original);
                if ("RETURN_REFUND".equals(a.get("approved_remedy"))) {
                    if (!(a.get("active_receipt_event_id") instanceof Number eventId)) throw new IllegalArgumentException("收货记录待核实");
                    Integer bound=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no=? AND action='REFUND_REQUEST' AND actor_id=? AND amount_fen=? AND created_at=? AND receipt_event_id=?",Integer.class,id,a.get("refund_actor"),amount.longValue(),a.get("refund_requested_at"),eventId.longValue());
                    if (!Integer.valueOf(1).equals(bound) || !validReview(id) || !authorizedDecisionAmount(id,a)) throw new IllegalArgumentException("退款与收货记录不一致");
                    verifyReceiptForRefund(tenant,member,id,original,a);
                } else if (a.get("refund_actor")==null) {
                    Integer inFlight=db.queryForObject("SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE after_sale_no=? AND tenant_id=? AND member_id=? AND state='IN_FLIGHT'",Integer.class,id,tenant,member);
                    if (!Integer.valueOf(1).equals(inFlight)) throw new IllegalArgumentException("退款授权待核实");
                }
                merchant.refund(no,(String)a.get("refund_no"),"AFTER_SALE:"+id,amount.longValue());
                db.update("UPDATE cocoflash_after_sale_decision_revision SET merchant_observed=TRUE WHERE after_sale_no=?",id);
                db.update("UPDATE cocoflash_after_sale SET refund_reason=NULL WHERE after_sale_no=? AND state='REFUND_PENDING'",id);
                return true;
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                db.update("UPDATE cocoflash_after_sale SET refund_reason=?,updated_at=? WHERE after_sale_no=? AND state='REFUND_PENDING'","退款或收货记录待核实",LocalDateTime.now(),id);
                return false;
            }
        }));
    }
    private record RefundFact(String state,long amount) {}
    private static LocalDateTime localTime(Object value) {
        if (value instanceof LocalDateTime time) return time;
        if (value instanceof java.sql.Timestamp time) return time.toLocalDateTime();
        return null;
    }
    private int merchantRecordCount(String id,Map<String,Object> a) {
        Integer count=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no=? OR purpose=?",Integer.class,a.get("refund_no"),"AFTER_SALE:"+id);
        return count==null ? 1 : count;
    }
    private RefundFact refundFact(long tenant,long member,String id,Map<String,Object> a) {
        if (!(a.get("approved_fen") instanceof Number amount) || amount.longValue()<=0 || a.get("refund_no")==null) return null;
        String no=(String)a.get("order_no");
        var found=db.queryForList("SELECT order_no,refund_no,purpose,transaction_id,amount_fen,state,completed_at FROM cocoflash_mock_refund WHERE refund_no=? OR purpose=?",a.get("refund_no"),"AFTER_SALE:"+id);
        if (found.size()!=1) return null;
        var r=found.get(0);
        if (!Objects.equals(no,r.get("order_no")) || !Objects.equals(a.get("refund_no"),r.get("refund_no"))
                || !Objects.equals("AFTER_SALE:"+id,r.get("purpose")) || !(r.get("amount_fen") instanceof Number paid)
                || paid.longValue()!=amount.longValue()) return null;
        var order=orders.get(tenant,member,no);
        try {
            ensureCase(order,id);
            if (a.get("binding_hash")!=null || a.get("refund_actor")!=null) verifyBinding(a,id);
        } catch (IllegalArgumentException invalid) { return null; }
        var original=new OriginalPaymentFacts(db).read(no,order.snapshot().totalFen());
        if (!original.paid() || !Objects.equals(original.trade().transaction(),r.get("transaction_id"))) return null;
        LocalDateTime applied=localTime(a.get("created_at"));
        if (applied==null || applied.isBefore(original.trade().paid()) || applied.isAfter(LocalDateTime.now())) return null;
        if (!refundAuthorized(tenant,member,id,Map.of("approvedFen",amount.longValue()))) return null;
        LocalDateTime initiated=localTime(a.get("refund_requested_at"));
        if (initiated==null) {
            var claims=db.queryForList("SELECT created_at FROM cocoflash_retail_auto_claim WHERE after_sale_no=? AND tenant_id=? AND member_id=?",id,tenant,member);
            if (claims.size()!=1) return null;
            initiated=localTime(claims.get(0).get("created_at"));
        }
        if (initiated==null || initiated.isBefore(original.trade().paid()) || initiated.isAfter(LocalDateTime.now())) return null;
        String state=(String)r.get("state");
        LocalDateTime completed=localTime(r.get("completed_at"));
        boolean terminal=Set.of("SUCCESS","FAILED").contains(state) && completed!=null && !completed.isBefore(initiated) && !completed.isBefore(original.trade().paid()) && !completed.isAfter(LocalDateTime.now());
        boolean pending="PENDING".equals(state) && completed==null;
        if (!terminal && !pending) return null;
        if (("REFUNDED".equals(a.get("state")) && !"SUCCESS".equals(state)) || ("REFUND_FAILED".equals(a.get("state")) && !"FAILED".equals(state))) return null;
        if (terminal) db.update("INSERT IGNORE INTO cocoflash_after_sale_terminal_observation(after_sale_no,refund_no,amount_fen,outcome) VALUES (?,?,?,?)",id,a.get("refund_no"),amount.longValue(),state);
        var observed=db.queryForList("SELECT refund_no,amount_fen,outcome FROM cocoflash_after_sale_terminal_observation WHERE after_sale_no=?",id);
        if (!observed.isEmpty()) {
            var first=observed.get(0);
            if (!Objects.equals(first.get("refund_no"),a.get("refund_no")) || !(first.get("amount_fen") instanceof Number stored) || stored.longValue()!=amount.longValue() || !Objects.equals(first.get("outcome"),state)) return null;
        }
        return new RefundFact(state,amount.longValue());
    }
    private boolean confirmedFailure(long tenant,long member,String id,Map<String,Object> row) {
        if (!"REFUND_FAILED".equals(row.get("state"))) return false;
        RefundFact fact=refundFact(tenant,member,id,row);
        return fact!=null && "FAILED".equals(fact.state());
    }
    private long occupiedBoxes(Map<String,Object> row,RefundFact fact,boolean receiptVerified,Object boxes,Object effective) {
        return projectOccupiedBoxes((String)row.get("state"),fact==null?null:fact.state(),"RETURN_REFUND".equals(row.get("approved_remedy")),receiptVerified,
                ((Number)boxes).longValue(),effective==null?null:((Number)effective).longValue());
    }
    static long projectOccupiedBoxes(String caseState,String merchantState,boolean returnRequired,boolean receiptVerified,long boxes,Long effective) {
        if (boxes<0) throw new IllegalArgumentException("历史申请盒数待核实");
        if ("DECLINED".equals(caseState) || ("REFUND_FAILED".equals(caseState) && "FAILED".equals(merchantState) && (!returnRequired || receiptVerified))) return 0;
        if ("REFUNDED".equals(caseState) && "SUCCESS".equals(merchantState) && receiptVerified
                && effective!=null && effective>=0 && effective<=boxes) return effective;
        return boxes;
    }
    private boolean effectiveReceiptValid(long tenant,long member,String id,Map<String,Object> row) {
        try {
            if (supplier.isNative() || !"RETURN_REFUND".equals(row.get("approved_remedy")) || row.get("receipt_verified_at")==null || !validReview(id)) return false;
            var receipts=receiptItems(id);
            if (receipts.isEmpty() || receipts.stream().anyMatch(r -> r.parcelId()==null)) return false;
            var order=orders.get(tenant,member,(String)row.get("order_no"));
            verifyReceiptForRefund(tenant,member,id,order,row);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
    private long reservedBoxes(long tenant,long member,String orderNo,String lineId,String parcelId) {
        var rows=db.queryForList("SELECT a.*,l.boxes,l.parcel_id,e.boxes AS effective_boxes FROM cocoflash_after_sale a JOIN cocoflash_after_sale_line l ON l.after_sale_no=a.after_sale_no LEFT JOIN cocoflash_return_effective_line e ON e.after_sale_no=l.after_sale_no AND e.line_id=l.line_id AND e.parcel_id=l.parcel_id WHERE a.tenant_id=? AND a.member_id=? AND a.order_no=? AND l.line_id=?",tenant,member,orderNo,lineId);
        long total=0;
        for (var row:rows) {
            if (parcelId!=null && !parcelId.equals(row.get("parcel_id")) && !Objects.equals("",row.get("parcel_id"))) continue;
            String id=(String)row.get("after_sale_no");
            RefundFact fact=Set.of("REFUND_FAILED","REFUNDED").contains(row.get("state")) ? refundFact(tenant,member,id,row) : null;
            if (recordedInstructionConflict(id,row) || ("DECLINED".equals(row.get("state")) && merchantRecordCount(id,row)>0)) { total=Math.addExact(total,((Number)row.get("boxes")).longValue()); continue; }
            boolean verified=fact!=null && Set.of("SUCCESS","FAILED").contains(fact.state()) && effectiveReceiptValid(tenant,member,id,row);
            long count=occupiedBoxes(row,fact,verified,row.get("boxes"),row.get("effective_boxes"));
            if (parcelId!=null && Objects.equals("",row.get("parcel_id")) && count>0 && confirmedPreShipmentStop(tenant,member,orderNo,lineId,row,fact)) continue;
            total=Math.addExact(total,count);
        }
        return total;
    }
    /** Only a fully corroborated released automatic stop can be assigned outside every shipment. */
    private boolean confirmedPreShipmentStop(long tenant,long member,String orderNo,String lineId,Map<String,Object> row,RefundFact fact) {
        if (supplier.isNative() || !"REFUNDED".equals(row.get("state")) || !"REFUND_ONLY".equals(row.get("approved_remedy")) || row.get("refund_actor")!=null || fact==null || !"SUCCESS".equals(fact.state()) || !(row.get("boxes") instanceof Number boxes) || boxes.longValue()<=0) return false;
        String id=(String)row.get("after_sale_no");
        Integer claim=db.queryForObject("SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE after_sale_no=? AND tenant_id=? AND member_id=? AND state='SUCCESS'",Integer.class,id,tenant,member);
        if (!Integer.valueOf(1).equals(claim)) return false;
        var stops=db.queryForList("SELECT boxes,created_at FROM cocoflash_mock_retail_stop WHERE after_sale_no=? AND order_no=? AND line_id=? AND outcome='STOPPED_RELEASED'",id,orderNo,lineId);
        if (stops.size()!=1 || !(stops.get(0).get("boxes") instanceof Number stopped) || stopped.longValue()!=boxes.longValue() || localTime(stops.get(0).get("created_at"))==null) return false;
        var lines=db.queryForList("SELECT locked_boxes,released_boxes,requested_boxes,erp_instance,erp_sku_id FROM cocoflash_mock_sale_line WHERE order_no=? AND order_line_id=?",orderNo,lineId);
        if (lines.size()!=1 || !(lines.get(0).get("locked_boxes") instanceof Number locked) || !(lines.get(0).get("released_boxes") instanceof Number released) || !(lines.get(0).get("requested_boxes") instanceof Number requested) || released.longValue()<boxes.longValue() || released.longValue()>locked.longValue() || locked.longValue()!=requested.longValue()) return false;
        Integer source=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_retail_source r JOIN cocoflash_mock_sale_line l ON l.order_no=r.order_no AND l.order_line_id=r.line_id AND l.erp_instance=r.erp_instance AND l.erp_sku_id=r.erp_sku_id AND l.requested_boxes=r.boxes JOIN cocoflash_mock_handoff h ON h.order_no=r.order_no AND h.handoff_no=r.handoff_no WHERE r.order_no=? AND r.line_id=? AND r.read_complete=1 AND r.stop_available=1",Integer.class,orderNo,lineId);
        if (!Integer.valueOf(1).equals(source)) return false;
        Long allStops=db.queryForObject("SELECT COALESCE(SUM(boxes),0) FROM cocoflash_mock_retail_stop WHERE order_no=? AND line_id=? AND outcome='STOPPED_RELEASED'",Long.class,orderNo,lineId);
        Long shipped=db.queryForObject("SELECT COALESCE(SUM(l.boxes),0) FROM cocoflash_mock_parcel p JOIN cocoflash_mock_parcel_line l ON l.parcel_id=p.parcel_id WHERE p.order_no=? AND l.line_id=?",Long.class,orderNo,lineId);
        Integer earlier=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_parcel p JOIN cocoflash_mock_parcel_line l ON l.parcel_id=p.parcel_id WHERE p.order_no=? AND l.line_id=? AND (p.dispatched_at IS NULL OR p.dispatched_at<?)",Integer.class,orderNo,lineId,stops.get(0).get("created_at"));
        return allStops!=null && shipped!=null && Integer.valueOf(0).equals(earlier) && allStops<=released.longValue() && shipped<=locked.longValue()-released.longValue();
    }
    boolean inactiveDecline(Map<String,Object> row) {
        String id=(String)row.get("after_sale_no");
        return "DECLINED".equals(row.get("state")) && merchantRecordCount(id,row)==0 && !recordedInstructionConflict(id,row);
    }
    private long reservedAmount(long tenant,long member,String orderNo) {
        var rows=db.queryForList("SELECT * FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND order_no=?",tenant,member,orderNo);
        long total=0;
        for (var row:rows) {
            String id=(String)row.get("after_sale_no");
            if (inactiveDecline(row)) continue;
            if (confirmedFailure(tenant,member,id,row)) continue;
            RefundFact fact="REFUNDED".equals(row.get("state")) ? refundFact(tenant,member,id,row) : null;
            Integer effective=db.queryForObject("SELECT COUNT(*) FROM cocoflash_return_effective_line WHERE after_sale_no=?",Integer.class,id);
            Object amount=fact!=null && "SUCCESS".equals(fact.state()) && effective!=null && effective>0 && effectiveReceiptValid(tenant,member,id,row) ? row.get("approved_fen") : row.get("reserved_fen");
            long value=((Number)amount).longValue();
            if (value<0) throw new IllegalArgumentException("历史申请金额待核实");
            total=Math.addExact(total,value);
        }
        return total;
    }
    private void ensureCapacity(long tenant,long member,PurchaseOrderStore.OrderView order) {
        if (capacityOverrun(tenant,member,order)) throw new IllegalArgumentException("原订单售后数量或金额待核实，暂不能同意或退款");
    }
    private boolean capacityOverrun(long tenant,long member,PurchaseOrderStore.OrderView order) {
        if (order.snapshot().totalFen()==null) throw new IllegalArgumentException("原付款金额待核实");
        var cases=db.queryForList("SELECT * FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND order_no=? ORDER BY after_sale_no",tenant,member,order.orderNo());
        for (var row:cases) {
            String caseId=(String)row.get("after_sale_no");
            if (inactiveDecline(row)) continue;
            verifyBinding(row,caseId); ensureCase(order,caseId);
        }
        Long cancel=db.queryForObject("SELECT COALESCE(SUM(amount_fen),0) FROM cocoflash_mock_refund WHERE order_no=? AND purpose='CANCEL_FULL' AND state IN ('SUCCESS','PENDING')",Long.class,order.orderNo());
        if (cancel==null || Math.addExact(reservedAmount(tenant,member,order.orderNo()),cancel)>order.snapshot().totalFen()) return true;
        for (var line:order.lines()) if (reservedBoxes(tenant,member,order.orderNo(),line.lineId(),null)>line.boxes()) return true;
        var assigned=db.queryForList("SELECT DISTINCT l.line_id,l.parcel_id FROM cocoflash_after_sale_line l JOIN cocoflash_after_sale a ON a.after_sale_no=l.after_sale_no WHERE a.tenant_id=? AND a.member_id=? AND a.order_no=? AND l.parcel_id<>''",tenant,member,order.orderNo());
        if (!assigned.isEmpty()) {
            var shipment=shipments.memberReadOnly(tenant,member,order.orderNo());
            if (shipment.incompleteReason()!=null || "UNKNOWN".equals(shipment.state())) throw new IllegalArgumentException("原包裹资料待核实");
            for (var row:cases) {
                if (!"DECLINED".equals(row.get("state"))) checkSignatureSources(order,signatures((String)row.get("after_sale_no")),shipment);
            }
            for (var item:assigned) {
                String line=(String)item.get("line_id"), parcel=(String)item.get("parcel_id");
                long used=reservedBoxes(tenant,member,order.orderNo(),line,parcel);
                if (used==0) continue;
                var original=shipment.packages().stream().filter(x->parcel.equals(x.parcelId())).findFirst().orElseThrow(()->new IllegalArgumentException("原包裹资料待核实"));
                long shipped=original.lines().stream().filter(x->line.equals(x.lineId())).mapToLong(ShipmentReadback.Line::boxes).sum();
                if (used>shipped) return true;
            }
        }
        return false;
    }
    private void ensureOriginal(PurchaseOrderStore.OrderView order) {
        var facts=new OriginalPaymentFacts(db).read(order.orderNo(),order.snapshot().totalFen());
        Integer cancels=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE order_no=? AND purpose='CANCEL_FULL'",Integer.class,order.orderNo());
        if (!"PAID_WAIT_WAREHOUSE".equals(order.state()) || order.cancelRequested() || order.paidAt()==null || !facts.paid() || !Integer.valueOf(0).equals(cancels) || (supplier.isNative() && (order.handoffNo()==null || order.warehouseAcceptedAt()==null))) throw new IllegalArgumentException("原付款、取消或交仓状态待核实");
    }
    private void ensureCase(PurchaseOrderStore.OrderView order,String id) {
        var lines=db.queryForList("SELECT line_id,SUM(boxes) AS boxes,MIN(boxes) AS min_boxes,COUNT(*) AS entries,COUNT(boxes) AS box_entries,COUNT(unit_fen) AS price_entries,MIN(unit_fen) AS low,MAX(unit_fen) AS high FROM cocoflash_after_sale_line WHERE after_sale_no=? GROUP BY line_id",id);
        if(lines.isEmpty()) throw new IllegalArgumentException("申请商品待核实");
        for(var line:lines) {
            var original=order.lines().stream().filter(x->x.lineId().equals(line.get("line_id"))).findFirst().orElseThrow(()->new IllegalArgumentException("原订单商品待核实"));
            if(original.unitFen()==null || !Objects.equals(line.get("entries"),line.get("box_entries")) || !Objects.equals(line.get("entries"),line.get("price_entries")) || !(line.get("min_boxes") instanceof Number minimum) || minimum.longValue()<=0 || !(line.get("low") instanceof Number) || !(line.get("high") instanceof Number) || (((Number)line.get("boxes")).longValue()<=0 || ((Number)line.get("boxes")).longValue()>original.boxes()) || ((Number)line.get("low")).longValue()!=original.unitFen() || ((Number)line.get("high")).longValue()!=original.unitFen()) throw new IllegalArgumentException("申请商品或价格与原单不符");
        }
    }
    private record Signature(String orderNo,String parcelId,String trackingNo,long dispatchedMs,long submittedMs,
                             String submittedDate,int returnDays,String signedDate,String proofType,String reason,
                             String actorId,String verifiedAt,String decisionVersion) {
        boolean fromShipment() { return "ORIGINAL_SHIPMENT".equals(proofType); }
        String deadline() {
            return signedDate==null ? null : LocalDate.parse(signedDate).plusDays(returnDays).toString();
        }
        String status() {
            if (signedDate==null) return "PENDING";
            return LocalDate.parse(submittedDate).isAfter(LocalDate.parse(deadline())) ? "EXPIRED" : "IN_TIME";
        }
        Map<String,Object> staffView() {
            var fields=new LinkedHashMap<String,Object>();
            fields.put("parcelId",parcelId); fields.put("trackingNo",trackingNo); fields.put("submittedDate",submittedDate);
            fields.put("returnDays",returnDays); fields.put("signedDate",signedDate); fields.put("deadline",deadline());
            fields.put("status",status()); fields.put("proofType",fromShipment() ? "DELIVERY_RECORD" : proofType); fields.put("reason",reason);
            if (fromShipment()) fields.put("source","ORIGINAL_SHIPMENT");
            fields.put("actorId",actorId); fields.put("verifiedAt",verifiedAt);
            return fields;
        }
    }
    private List<Signature> signatures(String id) {
        return db.query("SELECT order_no,parcel_id,tracking_no,dispatched_ms,submitted_ms,submitted_date,return_days,signed_date,proof_type,reason,actor_id,verified_at,decision_version FROM cocoflash_after_sale_signature WHERE after_sale_no=? ORDER BY parcel_id",
                (rs,n)->new Signature(rs.getString("order_no"),rs.getString("parcel_id"),rs.getString("tracking_no"),
                        rs.getLong("dispatched_ms"),rs.getLong("submitted_ms"),rs.getString("submitted_date"),rs.getInt("return_days"),
                        rs.getString("signed_date"),rs.getString("proof_type"),rs.getString("reason"),rs.getString("actor_id"),
                        rs.getString("verified_at"),rs.getString("decision_version")),id);
    }
    // An earlier attestation survives a decline or a separate claim on another box.
    private Map<String,Signature> priorSignatures(long tenant,long member,String orderNo) {
        var known=new HashMap<String,Signature>();
        for (var row:db.queryForList("SELECT * FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND order_no=? AND binding_hash IS NOT NULL",tenant,member,orderNo)) {
            String id=(String)row.get("after_sale_no");
            verifyBinding(row,id);
            for (var check:signatures(id)) {
                if (check.signedDate()==null) continue;
                var previous=known.putIfAbsent(check.parcelId(),check);
                if (previous!=null && (!previous.signedDate().equals(check.signedDate()) ||
                        !previous.trackingNo().equals(check.trackingNo()) || previous.dispatchedMs()!=check.dispatchedMs()))
                    throw new IllegalArgumentException("历史签收记录不一致，待核实");
                // A previously present original date cannot disappear behind a matching staff attestation.
                if (check.fromShipment()) known.put(check.parcelId(),check);
            }
        }
        return known;
    }
    private static LocalDate knownDate(ShipmentReadback.Parcel parcel,Signature prior) {
        LocalDate signed=parcel.signedAt()==null ? null : chinaDate(parcel.signedAt());
        if (prior==null) return signed;
        if (!prior.trackingNo().equals(parcel.trackingNo()) || !Objects.equals(parcel.dispatchedAt(),prior.dispatchedMs())
                || (signed==null && prior.fromShipment())
                || (signed!=null && !prior.signedDate().equals(signed.toString())))
            throw new IllegalArgumentException("历史签收记录与原运单不一致");
        return LocalDate.parse(prior.signedDate());
    }
    private void checkSignatureSources(PurchaseOrderStore.OrderView order, List<Signature> checks, ShipmentReadback.Result shipment) {
        for (var check:checks) {
            var parcel=shipment.packages().stream().filter(p->check.parcelId().equals(p.parcelId())).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("原包裹资料待核实"));
            if (!order.orderNo().equals(check.orderNo()) || !Objects.equals(procurementDays(order),check.returnDays())
                    || !check.trackingNo().equals(parcel.trackingNo()) || !Objects.equals(parcel.dispatchedAt(),check.dispatchedMs())
                    || (check.fromShipment() && parcel.signedAt()==null)
                    || (parcel.signedAt()!=null && check.signedDate()!=null && !chinaDate(parcel.signedAt()).toString().equals(check.signedDate())))
                throw new IllegalArgumentException("签收凭据与原订单或包裹不一致");
        }
    }
    public record VerifySignature(String orderNo,String afterSaleNo,String parcelId,String signedDate,String proofType,
                                  @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=ProofText.class) String reason,
                                  @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=ProofText.class) String decisionVersion) {}
    public static class ProofText extends com.fasterxml.jackson.databind.JsonDeserializer<String> {
        @Override public String deserialize(com.fasterxml.jackson.core.JsonParser parser, com.fasterxml.jackson.databind.DeserializationContext context) throws java.io.IOException {
            if (!parser.hasToken(com.fasterxml.jackson.core.JsonToken.VALUE_STRING))
                throw com.fasterxml.jackson.databind.JsonMappingException.from(parser,"核实说明和版本必须是字符串");
            return parser.getText();
        }
    }
    public Map<String,Object> verifySignature(long tenant,long actor,VerifySignature req) {
        if (req==null || req.parcelId()==null || req.parcelId().isBlank() || req.proofType()==null
                || !Set.of("DELIVERY_RECORD","RECIPIENT_CONFIRMATION","OTHER").contains(req.proofType())
                || req.reason()==null || req.reason().isBlank() || req.reason().length()>500 || req.signedDate()==null
                || !req.signedDate().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || req.decisionVersion()==null
                || !req.decisionVersion().matches("[1-9][0-9]*"))
            throw new IllegalArgumentException("请填写签收日期、凭据来源和核实说明");
        LocalDate signed;
        try { signed=LocalDate.parse(req.signedDate()); }
        catch (DateTimeException invalid) { throw new IllegalArgumentException("签收日期不正确"); }
        return tx.execute(txStatus -> {
            String id=req.afterSaleNo();
            // Serialize separate cases on the same original before reading any previous attestation.
            var row=staffRow(tenant,req.orderNo(),id,true);
            if (!req.orderNo().equals(row.get("order_no")) || !id.equals(row.get("after_sale_no")))
                throw new IllegalArgumentException("订单与售后单不匹配");
            verifyBinding(row,id);
            var checks=signatures(id);
            var check=checks.stream().filter(c->c.parcelId().equals(req.parcelId())).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("该包裹无需核实签收"));
            if (check.signedDate()!=null) {
                if (check.signedDate().equals(req.signedDate()) && req.proofType().equals(check.proofType())
                        && req.reason().equals(check.reason()) && Long.toString(actor).equals(check.actorId())
                        && req.decisionVersion().equals(check.decisionVersion())) return staffDetailLocked(tenant,id);
                throw new IllegalArgumentException("该包裹已核实，不能重复更改");
            }
            var current=staffDetailLocked(tenant,id);
            var decision=(Map<?,?>)current.get("decision");
            if (!req.decisionVersion().equals(decision.get("version"))) throw new IllegalArgumentException("售后决定已变化，请重新核实");
            if (!"WAIT_STAFF".equals(row.get("state")) || !"QUALITY".equals(row.get("reason_code"))
                    || !((List<?>)decision.get("actions")).contains("VERIFY_SIGNATURE"))
                throw new IllegalArgumentException("当前售后单不能核实签收");
            if (signed.isBefore(chinaDate(check.dispatchedMs())) || signed.isAfter(LocalDate.parse(check.submittedDate())))
                throw new IllegalArgumentException("签收日应在发货日与原申请日之间");
            long member=((Number)row.get("member_id")).longValue();
            var shipment=shipments.memberReadOnly(tenant,member,req.orderNo());
            if (shipment.incompleteReason()!=null || "UNKNOWN".equals(shipment.state())) throw new IllegalArgumentException("原包裹资料待核实");
            checkSignatureSources(orders.get(tenant,member,req.orderNo()),checks,shipment);
            var parcel=shipment.packages().stream().filter(p->check.parcelId().equals(p.parcelId())).findFirst().orElseThrow();
            LocalDate known=knownDate(parcel,priorSignatures(tenant,member,req.orderNo()).get(check.parcelId()));
            if (known!=null && !signed.equals(known)) throw new IllegalArgumentException("签收日期与原运单或历史凭据不一致");
            int updated=db.update("UPDATE cocoflash_after_sale_signature SET signed_date=?,proof_type=?,reason=?,actor_id=?,verified_at=?,decision_version=? WHERE after_sale_no=? AND parcel_id=? AND signed_date IS NULL",
                    signed,req.proofType(),req.reason(),actor,LocalDateTime.now(CHINA),Long.valueOf(req.decisionVersion()),id,check.parcelId());
            if (updated!=1) throw new IllegalArgumentException("签收资料已变化，请重新核实");
            db.update("UPDATE cocoflash_after_sale SET binding_hash=?,updated_at=? WHERE after_sale_no=?",binding(id),LocalDateTime.now(),id);
            return staffDetailLocked(tenant,id);
        });
    }
    private String binding(String id) {
        var a=db.queryForList("SELECT after_sale_no,order_no,tenant_id,member_id,request_key,request_hash,remedy,reason_code,details,sealed,reserved_fen,refund_no FROM cocoflash_after_sale WHERE after_sale_no=?",id);
        var lines=db.queryForList("SELECT line_id,parcel_id,boxes,unit_fen FROM cocoflash_after_sale_line WHERE after_sale_no=? ORDER BY line_id,parcel_id",id);
        if(a.size()!=1 || lines.isEmpty()) throw new IllegalArgumentException("申请原始资料待核实");
        var checks=signatures(id);
        // Preserve historical hashes. Only an audited, locked attestation may extend a new binding.
        if (checks.isEmpty()) return hashObject(List.of(a.get(0),lines));
        var created=db.queryForObject("SELECT CAST(created_at AS CHAR) FROM cocoflash_after_sale WHERE after_sale_no=?",String.class,id);
        return hashObject(List.of(a.get(0),lines,created,checks));
    }
    private void verifyBinding(Map<String,Object> a,String id) {
        if(a.get("binding_hash")==null || !Objects.equals(a.get("binding_hash"),binding(id))) throw new IllegalArgumentException("申请原始资料已变化，待核实");
        if (!Set.of("WAIT_STAFF","DECLINED").contains(a.get("state"))
                && signatures(id).stream().anyMatch(c->!"IN_TIME".equals(c.status())))
            throw new IllegalArgumentException("签收凭据未核实或已超过申请期限");
    }
    /** A recorded or partial local instruction cannot be undone by an earlier case label. */
    private boolean recordedInstructionConflict(String id,Map<String,Object> a) {
        if (!Set.of("READY_REFUND","WAIT_RETURN","DECLINED").contains(a.get("state"))) return false;
        if (hasValue(a.get("refund_actor")) || hasValue(a.get("refund_requested_at"))) return true;
        Integer records=db.queryForObject("SELECT (SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no=? AND action='REFUND_REQUEST')+(SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE after_sale_no=?)+(SELECT COUNT(*) FROM cocoflash_mock_retail_stop WHERE after_sale_no=?)",Integer.class,id,id,id);
        return !Integer.valueOf(0).equals(records);
    }
    private record WaitingHistory(boolean pristine,boolean pending,boolean instruction) {}
    private static boolean hasValue(Object value) {
        return value!=null && (!(value instanceof String text) || !text.isBlank());
    }
    /** Waiting is actionable only when no durable decision or refund evidence exists. */
    private WaitingHistory waitingHistory(String id,Map<String,Object> a) {
        if (!Set.of("WAIT_STAFF","WAIT_ERP").contains(a.get("state"))) return new WaitingHistory(true,false,false);
        boolean fields=false;
        for (String key:List.of("decision_reason","approved_remedy","approved_fen","review_amount_fen","return_address","tracking_no","receipt_reason","receipt_hash","receipt_verified_at","active_receipt_event_id","review_actor","reviewed_at","refund_actor","refund_requested_at","refund_reason")) fields|=hasValue(a.get(key));
        var events=db.queryForList("SELECT action FROM cocoflash_after_sale_event WHERE after_sale_no=?",id);
        Integer claims=db.queryForObject("SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE after_sale_no=?",Integer.class,id);
        Integer stops=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_retail_stop WHERE after_sale_no=?",Integer.class,id);
        Integer evidence=db.queryForObject("SELECT (SELECT COUNT(*) FROM cocoflash_after_sale_resolution WHERE after_sale_no=?)+(SELECT COUNT(*) FROM cocoflash_return_effective_line WHERE after_sale_no=?)+(SELECT COUNT(*) FROM cocoflash_return_receipt_evidence WHERE after_sale_no=?)",Integer.class,id,id,id);
        int merchant=merchantRecordCount(id,a);
        boolean instruction=hasValue(a.get("refund_actor")) || hasValue(a.get("refund_requested_at")) || events.stream().anyMatch(e->"REFUND_REQUEST".equals(e.get("action"))) || !Integer.valueOf(0).equals(claims) || !Integer.valueOf(0).equals(stops);
        boolean pristine=!fields && events.isEmpty() && Integer.valueOf(0).equals(claims) && Integer.valueOf(0).equals(stops) && Integer.valueOf(0).equals(evidence) && merchant==0;
        boolean validApproval=a.get("approved_fen") instanceof Number amount && amount.longValue()>0 && ("REFUND_ONLY".equals(a.get("approved_remedy")) || "RETURN_REFUND".equals(a.get("approved_remedy")));
        return new WaitingHistory(pristine,!pristine && validApproval && instruction,instruction);
    }
    private boolean validReview(String id) {
        Integer count=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale a JOIN cocoflash_after_sale_event e ON e.after_sale_no=a.after_sale_no AND e.action=CONCAT('REVIEW_',a.approved_remedy) AND e.actor_id=a.review_actor AND e.reason=a.decision_reason AND e.amount_fen=a.review_amount_fen AND e.created_at=a.reviewed_at WHERE a.after_sale_no=? AND a.created_at<=a.reviewed_at AND a.reviewed_at<=?",Integer.class,id,LocalDateTime.now());
        return Integer.valueOf(1).equals(count);
    }
    private boolean refundAuthorized(long tenant,long member,String id,Map<String,Object> result) {
        var rows=db.queryForList("SELECT review_actor,reviewed_at,refund_actor,refund_requested_at,approved_fen,approved_remedy FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND after_sale_no=?",tenant,member,id);
        if (rows.size()!=1) return false;
        var a=rows.get(0);
        Integer audit=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale a JOIN cocoflash_after_sale_event r ON r.after_sale_no=a.after_sale_no AND r.action=CONCAT('REVIEW_',a.approved_remedy) AND r.actor_id=a.review_actor AND r.reason=a.decision_reason AND r.amount_fen=a.review_amount_fen AND r.created_at=a.reviewed_at JOIN cocoflash_after_sale_event f ON f.after_sale_no=a.after_sale_no AND f.action='REFUND_REQUEST' AND f.actor_id=a.refund_actor AND f.amount_fen=a.approved_fen AND f.created_at=a.refund_requested_at WHERE a.after_sale_no=? AND (a.approved_fen=a.review_amount_fen OR EXISTS (SELECT 1 FROM cocoflash_after_sale_event h WHERE h.id=f.receipt_event_id AND h.after_sale_no=a.after_sale_no AND h.action='RECEIPT_RESOLUTION' AND h.amount_fen=a.approved_fen AND h.receipt_hash IS NOT NULL AND h.receipt_boxes>0) OR (f.receipt_event_id IS NULL AND EXISTS (SELECT 1 FROM cocoflash_after_sale_resolution z JOIN cocoflash_after_sale_event e ON e.after_sale_no=z.after_sale_no AND e.action='RECEIPT_RESOLUTION' AND e.actor_id=z.actor_id AND e.reason=z.reason AND e.amount_fen=z.amount_fen AND e.created_at=z.created_at AND (f.receipt_event_id IS NULL OR e.id=f.receipt_event_id) WHERE z.after_sale_no=a.after_sale_no AND z.amount_fen=a.approved_fen AND z.amount_fen<=a.review_amount_fen AND z.created_at>=a.reviewed_at AND z.created_at<=a.refund_requested_at))) AND a.created_at<=a.reviewed_at AND a.reviewed_at<=a.refund_requested_at AND a.refund_requested_at<=?",Integer.class,id,LocalDateTime.now());
        Integer requests=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no=? AND action='REFUND_REQUEST'",Integer.class,id);
        Integer receiptBinding=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale a JOIN cocoflash_after_sale_event f ON f.after_sale_no=a.after_sale_no AND f.action='REFUND_REQUEST' WHERE a.after_sale_no=? AND (a.approved_remedy<>'RETURN_REFUND' OR (f.receipt_event_id IS NULL AND a.active_receipt_event_id IS NULL AND NOT EXISTS (SELECT 1 FROM cocoflash_after_sale_event h WHERE h.after_sale_no=a.after_sale_no AND h.action IN ('RECEIPT_MATCHED','RECEIPT_RESOLUTION') AND (h.receipt_hash IS NOT NULL OR h.receipt_boxes IS NOT NULL))) OR EXISTS (SELECT 1 FROM cocoflash_after_sale_event h WHERE h.id=f.receipt_event_id AND h.id=a.active_receipt_event_id AND h.after_sale_no=a.after_sale_no AND h.action IN ('RECEIPT_MATCHED','RECEIPT_RESOLUTION') AND h.receipt_hash IS NOT NULL AND h.receipt_hash=a.receipt_hash AND h.receipt_boxes>0 AND h.amount_fen=f.amount_fen))",Integer.class,id);
        boolean manual=Integer.valueOf(1).equals(audit) && Integer.valueOf(1).equals(requests) && Integer.valueOf(1).equals(receiptBinding) && a.get("approved_fen")!=null && ((Number)a.get("approved_fen")).longValue()==((Number)result.get("approvedFen")).longValue();
        Integer automatic=db.queryForObject("SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE after_sale_no=? AND tenant_id=? AND member_id=? AND state IN ('IN_FLIGHT','FAILED','SUCCESS')",Integer.class,id,tenant,member);
        Integer stops=db.queryForObject("SELECT COUNT(*) FROM (SELECT line_id,SUM(boxes) AS boxes FROM cocoflash_after_sale_line WHERE after_sale_no=? GROUP BY line_id) l LEFT JOIN cocoflash_mock_retail_stop s ON s.after_sale_no=? AND s.line_id=l.line_id AND s.boxes=l.boxes AND s.outcome IN ('STOPPED_RELEASED','INTERCEPT_PENDING') WHERE s.line_id IS NULL",Integer.class,id,id);
        var originalRow=staffRow(tenant,(String)db.queryForObject("SELECT order_no FROM cocoflash_after_sale WHERE after_sale_no=?",String.class,id),id,false);
        boolean autoBound;
        try { verifyBinding(originalRow,id); autoBound=true; } catch (IllegalArgumentException invalid) { autoBound=false; }
        boolean autoAmount=autoBound && originalRow.get("reserved_fen") instanceof Number reserved && originalRow.get("approved_fen") instanceof Number approved && reserved.longValue()>0 && reserved.longValue()==approved.longValue() && "REFUND_ONLY".equals(originalRow.get("approved_remedy"));
        return manual || (!supplier.isNative() && autoAmount && Integer.valueOf(1).equals(automatic) && Integer.valueOf(0).equals(stops));
    }
    public record Review(String orderNo,String afterSaleNo,String decision,String reason,BigDecimal approvedFen,String returnAddress) {}
    public static class StrictReceiptEventId extends com.fasterxml.jackson.databind.JsonDeserializer<String> {
        @Override public String deserialize(com.fasterxml.jackson.core.JsonParser parser, com.fasterxml.jackson.databind.DeserializationContext context) throws java.io.IOException {
            if (!parser.hasToken(com.fasterxml.jackson.core.JsonToken.VALUE_STRING)) throw com.fasterxml.jackson.databind.JsonMappingException.from(parser,"收货记录编号必须是字符串");
            return parser.getText();
        }
    }
    public record RefundRequest(String orderNo,String afterSaleNo,BigDecimal approvedFen,
                                @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=StrictReceiptEventId.class) String receiptEventId, String decisionVersion) {}
    public record StaffIdentity(String orderNo,String afterSaleNo) {}
    private Map<String,Object> staffRow(long tenant,String orderNo,String id,boolean lock) {
        if (orderNo==null || id==null) throw new IllegalArgumentException("订单号和售后单号不能为空");
        if (lock) lockOrder(tenant,orderNo);
        var rows=db.queryForList("SELECT * FROM cocoflash_after_sale WHERE tenant_id=? AND order_no=? AND after_sale_no=?"+(lock?" FOR UPDATE":""),tenant,orderNo,id);
        if(rows.size()!=1) throw new IllegalArgumentException("订单与售后单不匹配");
        return rows.get(0);
    }
    public Map<String,Object> staffDetail(long tenant,String id) {
        return tx.execute(status -> staffDetailLocked(tenant,id));
    }
    private Map<String,Object> staffDetailLocked(long tenant,String id) { return staffDetailLocked(tenant,id,null); }
    private Map<String,Object> staffDetailLocked(long tenant,String id,Map<String,Object> sharedDetail) {
        var rows=db.queryForList("SELECT order_no,member_id FROM cocoflash_after_sale WHERE tenant_id=? AND after_sale_no=?",tenant,id);
        if(rows.size()!=1) throw new IllegalArgumentException("售后单不存在");
        var row=rows.get(0); long member=((Number)row.get("member_id")).longValue(); String no=(String)row.get("order_no");
        var a=staffRow(tenant,no,id,true); var order=orders.get(tenant,member,no);
        var out=new LinkedHashMap<>(sharedDetail==null ? detailLocked(tenant,member,id) : sharedDetail); out.remove("requestKey");
        WaitingHistory waiting=waitingHistory(id,a);
        if (Set.of("WAIT_STAFF","WAIT_ERP").contains(a.get("state"))) out.put("waitingHistoryConflict",!waiting.pristine());
        if (recordedInstructionConflict(id,a)) out.put("waitingHistoryConflict",true);
        if (waiting.instruction()) {
            out.put("state","REFUND_PENDING");
            out.put("refundReason","历史处理记录待核实");
        }
        out.put("orderTotalFen",order.snapshot().totalFen()); out.put("role",order.snapshot().role()); out.put("simulated",true);
        out.put("reviewActor",a.get("review_actor")==null?null:a.get("review_actor").toString()); out.put("reviewedAt",a.get("reviewed_at"));
        out.put("refundActor",a.get("refund_actor")==null?null:a.get("refund_actor").toString()); out.put("refundRequestedAt",a.get("refund_requested_at"));
        @SuppressWarnings("unchecked")
        var lines=(List<Map<String,Object>>)out.get("lines");
        for(var line:lines) {var original=order.lines().stream().filter(l->l.lineId().equals(line.get("lineId"))).findFirst().orElse(null); line.put("displayName",original==null?null:original.displayName());line.put("values",original==null?Map.of():original.values());}
        out.put("lines",lines);
        List<Receipt> current = supplier.isNative() ? List.of() : receiptItems(id);
        String receiptHash = current.isEmpty() ? null : hashObject(current);
        out.put("receiptHash",receiptHash);
        boolean canResolve=false;
        if ("WAIT_RETURN".equals(a.get("state")) && !recordedInstructionConflict(id,a) && receiptHash!=null && a.get("review_amount_fen") instanceof Number upper) {
            try {
                var proposed=current.stream().map(r -> new ResolutionLine(r.lineId(),r.parcelId(),r.lot(),r.boxes())).toList();
                validateResolution(tenant,member,id,order,receiptHash,proposed,1,upper.longValue());
                canResolve=true;
            } catch (IllegalArgumentException ignored) { /* Evidence is not eligible for staff resolution. */ }
        }
        out.put("canResolveReceipt",canResolve);
        boolean active=false;
        try {
            if ("RETURN_REFUND".equals(a.get("approved_remedy")) && out.get("reviewBlockedReason")==null && validReview(id)) {
                verifyBinding(a,id); ensureOriginal(order); ensureCase(order,id);
                if (!authorizedDecisionAmount(id,a)) throw new IllegalArgumentException("审核金额待核实");
                verifyReceiptForRefund(tenant,member,id,order,a); active=true;
            }
        } catch (IllegalArgumentException ignored) { /* Do not offer an unverified decision. */ }
        out.put("activeReceiptEventId",active ? a.get("active_receipt_event_id").toString() : null);
        boolean returnCase="RETURN_REFUND".equals(a.get("approved_remedy")) || (a.get("approved_remedy")==null && "RETURN_REFUND".equals(a.get("remedy")));
        out.put("receiptStatus",returnCase ? (active && Boolean.TRUE.equals(out.get("receiptVerified")) ? "VERIFIED" : "PENDING") : "NOT_REQUIRED");
        String issued=null;
        try {
            if ("RETURN_REFUND".equals(a.get("approved_remedy")) && (Set.of("REFUND_PENDING","REFUNDED","REFUND_FAILED").contains(a.get("state")) || recordedInstructionConflict(id,a)) && a.get("refund_actor") instanceof Number && a.get("refund_requested_at")!=null && a.get("active_receipt_event_id") instanceof Number eventId && eventId.longValue()>0 && a.get("approved_fen") instanceof Number amount) {
                verifyBinding(a,id);
                if (refundAuthorized(tenant,member,id,Map.of("approvedFen",amount.longValue()))) issued=eventId.toString();
            }
        } catch (IllegalArgumentException invalid) { /* An uncorroborated instruction has no issued selector. */ }
        out.put("issuedReceiptEventId",issued);
        boolean canDeclineOnly=false, pendingSignature=false, expiredSignature=false;
        var checks=signatures(id);
        out.put("signatureChecks",List.of());
        try {
            verifyBinding(a,id);
            out.put("signatureChecks",checks.stream().map(Signature::staffView).toList());
            if ("WAIT_STAFF".equals(a.get("state")) && waiting.pristine()) {
                ensureOriginal(order); ensureCase(order,id);
                boolean overrun=capacityOverrun(tenant,member,order);
                boolean pending=checks.stream().anyMatch(c->"PENDING".equals(c.status()));
                canDeclineOnly=overrun && !pending;
                if (out.get("reviewBlockedReason")==null && !overrun) {
                    pendingSignature=pending;
                    expiredSignature=!pending && checks.stream().anyMatch(c->"EXPIRED".equals(c.status()));
                    if (pendingSignature) out.put("reviewBlockedReason","已受理，待核实签收");
                    if (expiredSignature) out.put("reviewBlockedReason","按首次申请日判断，已超过原订单申请期限");
                    canDeclineOnly=expiredSignature;
                }
            }
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            if (!checks.isEmpty()) out.put("reviewBlockedReason","原订单或签收资料待核实");
        }
        out.put("canDeclineOnly",canDeclineOnly);
        if (canDeclineOnly) out.put("reviewBlockedReason",out.get("reviewBlockedReason")+"，可拒绝申请");
        out.put("events",db.queryForList("SELECT CAST(id AS CHAR) AS eventId,action,CAST(actor_id AS CHAR) AS actorId,reason,amount_fen AS amountFen,created_at AS createdAt,receipt_hash AS receiptHash,receipt_boxes AS receiptBoxes,CAST(receipt_event_id AS CHAR) AS receiptEventId FROM cocoflash_after_sale_event WHERE after_sale_no=? ORDER BY id",id));
        out.put("unissuedRetiredReceiptEventIds",unissuedRetiredReceiptEventIds(tenant,member,id,order,a,active));
        out.put("decision",decision(tenant,member,id,a,out,pendingSignature,expiredSignature));
        return out;
    }
    private Map<String,Object> decision(long tenant,long member,String id,Map<String,Object> row,Map<String,Object> view,boolean pendingSignature,boolean expiredSignature) {
        String state=(String)view.get("state");
        boolean conflict=view.get("reviewBlockedReason")!=null || Boolean.TRUE.equals(view.get("waitingHistoryConflict"));
        @SuppressWarnings("unchecked") var refund=(Map<String,Object>)view.get("refund");
        Integer observed=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_decision_revision WHERE after_sale_no=? AND merchant_observed=TRUE",Integer.class,id);
        String status=OrdinaryAfterSaleDecisionPolicy.status(state, recordedInstructionConflict(id,row),
                Boolean.TRUE.equals(view.get("waitingHistoryConflict")), conflict, refund==null?null:(String)refund.get("state"));
        Integer terminalObserved=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_terminal_observation WHERE after_sale_no=?",Integer.class,id);
        if (refund==null && (Integer.valueOf(1).equals(observed) || Integer.valueOf(1).equals(terminalObserved))) status="VERIFY";
        if (("REFUNDED".equals(row.get("state")) && (refund==null || !"SUCCESS".equals(refund.get("state")))) ||
                ("REFUND_FAILED".equals(row.get("state")) && (refund==null || !"FAILED".equals(refund.get("state"))))) status="VERIFY";
        if ("READY".equals(status)) {
            try {
                var original=orders.get(tenant,member,(String)row.get("order_no"));
                verifyBinding(row,id); ensureOriginal(original); ensureCase(original,id); ensureCapacity(tenant,member,original);
                if (!validReview(id) || !authorizedDecisionAmount(id,row) || merchantRecordCount(id,row)!=0 ||
                        ("RETURN_REFUND".equals(row.get("approved_remedy")) && view.get("activeReceiptEventId")==null)) status="VERIFY";
            } catch (IllegalArgumentException | IllegalStateException invalid) { status="VERIFY"; }
        }
        String reason=(String)view.get("reviewBlockedReason");
        if ("VERIFY".equals(status) && (reason==null || reason.isBlank())) reason="售后资料待核实";
        String statusText=switch(status) {
            case "PENDING_REVIEW" -> "等待审核"; case "DECLINED" -> "申请未通过";
            case "AWAIT_RETURN" -> "等待退货收货"; case "READY" -> "等待发起退款";
            case "PROCESSING" -> "退款处理中"; case "SUCCESS" -> "退款成功";
            case "FAILED" -> "退款失败"; default -> "资料待核实";
        };
        String refundText=switch(status) { case "SUCCESS" -> "退款成功"; case "FAILED" -> "退款失败"; case "PROCESSING" -> "退款处理中"; case "VERIFY" -> "退款资料待核实"; default -> "尚未发起退款"; };
        boolean signatureHold=pendingSignature || expiredSignature;
        boolean historical=!Integer.valueOf(0).equals(observed) || !Integer.valueOf(0).equals(terminalObserved);
        if (signatureHold && !historical) {
            statusText=pendingSignature ? "已受理，待核实签收" : "已超过原订单申请期限，等待客服处理";
            refundText="尚未发起退款";
        }
        var material=new LinkedHashMap<String,Object>();
        if (view.get("signatureChecks") instanceof List<?> checks && !checks.isEmpty()) material.put("signatureChecks",checks);
        for (String key:List.of("state","refundNo","approvedFen","reservedFen","approvedRemedy","reviewBlockedReason","waitingHistoryConflict","receiptStatus","activeReceiptEventId","issuedReceiptEventId","receiptHash","canResolveReceipt","canDeclineOnly","refund","events","warehouseReceipts","warehouseReceiptItems","automaticRefund","fulfilmentActions")) material.put(key,view.get(key));
        material.put("status",status); material.put("refundRecordCount",merchantRecordCount(id,row));
        String digest=hashObject(material);
        db.update("INSERT IGNORE INTO cocoflash_after_sale_decision_revision(after_sale_no,version,digest) VALUES (?,1,?)",id,digest);
        if (refund!=null) db.update("UPDATE cocoflash_after_sale_decision_revision SET merchant_observed=TRUE WHERE after_sale_no=?",id);
        var revision=db.queryForMap("SELECT version,digest FROM cocoflash_after_sale_decision_revision WHERE after_sale_no=? FOR UPDATE",id);
        long version=((Number)revision.get("version")).longValue();
        if (!digest.equals(revision.get("digest"))) { version=Math.addExact(version,1); db.update("UPDATE cocoflash_after_sale_decision_revision SET version=?,digest=? WHERE after_sale_no=?",version,digest,id); }
        var caller=co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils.getLoginUser();
        boolean staff=caller!=null && co.yixiang.yshop.framework.common.enums.UserTypeEnum.ADMIN.getValue().equals(caller.getUserType());
        boolean review=staff && security!=null && security.hasPermission("cocoflash:after-sale:review");
        boolean issue=staff && security!=null && security.hasPermission("cocoflash:after-sale:refund");
        var actions=OrdinaryAfterSaleDecisionPolicy.actions(status,review,issue,
                Boolean.TRUE.equals(view.get("canDeclineOnly")),Boolean.TRUE.equals(view.get("canResolveReceipt")));
        if (signatureHold) {
            actions=new ArrayList<>(List.of("CHECK"));
            if (review && !historical) actions.add(pendingSignature ? "VERIFY_SIGNATURE" : "REVIEW_DECLINE");
        }
        var decision=new LinkedHashMap<String,Object>();
        decision.put("version",Long.toString(version)); decision.put("status",status); decision.put("statusText",statusText);
        decision.put("refundText",refundText); decision.put("refundNo",view.get("refundNo"));
        decision.put("amountFen",refund!=null?refund.get("amountFen"):view.get("approvedFen")); decision.put("reason",reason);
        decision.put("receiptEventId",view.get("activeReceiptEventId")); decision.put("actions",actions);
        return decision;
    }
    private List<String> unissuedRetiredReceiptEventIds(long tenant,long member,String id,PurchaseOrderStore.OrderView order,Map<String,Object> a,boolean active) {
        if (supplier.isNative() || !"RETURN_REFUND".equals(a.get("approved_remedy")) || a.get("refund_actor")!=null || a.get("refund_requested_at")!=null || a.get("refund_reason")!=null || !(a.get("refund_no") instanceof String refundNo) || refundNo.isBlank()) return List.of();
        String state=(String)a.get("state");
        if ("WAIT_RETURN".equals(state)) {
            if (a.get("active_receipt_event_id")!=null || a.get("receipt_hash")!=null || a.get("receipt_verified_at")!=null || !(a.get("approved_fen") instanceof Number approved) || !(a.get("review_amount_fen") instanceof Number review) || approved.longValue()!=review.longValue()) return List.of();
            Integer projections=db.queryForObject("SELECT (SELECT COUNT(*) FROM cocoflash_after_sale_resolution WHERE after_sale_no=?)+(SELECT COUNT(*) FROM cocoflash_return_effective_line WHERE after_sale_no=?)",Integer.class,id,id);
            if (!Integer.valueOf(0).equals(projections)) return List.of();
        } else if (!"READY_REFUND".equals(state) || !active) return List.of();
        try {
            if (!validReview(id)) return List.of();
            verifyBinding(a,id); ensureOriginal(order); ensureCase(order,id);
            if (!(a.get("review_amount_fen") instanceof Number review) || !(a.get("reserved_fen") instanceof Number reserved) || review.longValue()<=0 || review.longValue()>reserved.longValue() || order.snapshot().totalFen()==null || reserved.longValue()>order.snapshot().totalFen()) return List.of();
            Integer intent=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no=? AND action='REFUND_REQUEST'",Integer.class,id);
            Integer claims=db.queryForObject("SELECT COUNT(*) FROM cocoflash_retail_auto_claim WHERE after_sale_no=?",Integer.class,id);
            Integer conflicts=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale WHERE refund_no=? AND after_sale_no<>?",Integer.class,refundNo,id);
            Integer merchant=db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_refund WHERE refund_no=? OR purpose=?",Integer.class,refundNo,"AFTER_SALE:"+id);
            if (!Integer.valueOf(0).equals(intent) || !Integer.valueOf(0).equals(claims) || !Integer.valueOf(0).equals(conflicts) || !Integer.valueOf(0).equals(merchant)) return List.of();
            var events=db.queryForList("SELECT id,action,actor_id,reason,amount_fen,created_at,receipt_hash,receipt_boxes FROM cocoflash_after_sale_event WHERE after_sale_no=? AND action IN ('RECEIPT_MATCHED','RECEIPT_RESOLUTION') ORDER BY id",id);
            var retired=new ArrayList<String>();
            for (var event:events) {
                if (!(event.get("id") instanceof Number eventId) || eventId.longValue()<=0 || !(event.get("receipt_hash") instanceof String hash) || !hash.matches("[0-9a-f]{64}") || !(event.get("receipt_boxes") instanceof Number boxes) || boxes.longValue()<=0 || !(event.get("amount_fen") instanceof Number amount) || amount.longValue()<=0 || amount.longValue()>review.longValue() || !(event.get("actor_id") instanceof Number actor) || actor.longValue()<0 || !(event.get("reason") instanceof String reason) || reason.isBlank() || localTime(event.get("created_at"))==null) return List.of();
                if (("RECEIPT_MATCHED".equals(event.get("action")) && actor.longValue()!=0) || ("RECEIPT_RESOLUTION".equals(event.get("action")) && actor.longValue()==0)) return List.of();
                var snapshots=db.queryForList("SELECT evidence_json FROM cocoflash_return_receipt_evidence WHERE after_sale_no=? AND evidence_hash=?",id,hash);
                if (snapshots.size()!=1 || snapshots.get(0).get("evidence_json")==null) return List.of();
                List<Receipt> saved=json.readValue(snapshots.get(0).get("evidence_json").toString(),json.getTypeFactory().constructCollectionType(List.class,Receipt.class));
                if (saved==null || saved.isEmpty() || !hash.equals(hashObject(saved)) || saved.stream().anyMatch(r -> r==null || r.boxes()<=0 || r.lineId()==null || r.parcelId()==null || r.erpInstance()==null || r.erpSkuId()==null || r.lot()==null || r.lot().isBlank() || r.result()==null || !Set.of("ACCEPTED","DAMAGED").contains(r.result())) || saved.stream().mapToLong(Receipt::boxes).sum()!=boxes.longValue()) return List.of();
                if (!(a.get("active_receipt_event_id") instanceof Number current) || current.longValue()!=eventId.longValue()) retired.add(eventId.toString());
            }
            return retired;
        } catch (IllegalArgumentException | IllegalStateException | com.fasterxml.jackson.core.JsonProcessingException invalid) { return List.of(); }
    }
    public Map<String,Object> staffPage(long tenant,int page,int pageSize,String state,String keyword) {
        if(page<1 || pageSize<1 || pageSize>100) throw new IllegalArgumentException("分页参数不正确");
        String stateFilter=state==null?"":state.trim(), key=keyword==null?"":keyword.trim();
        String where=" FROM cocoflash_after_sale WHERE tenant_id=? AND (?='' OR state=? OR (?='WAIT_STAFF' AND state='WAIT_ERP') OR (?='REFUND_PENDING' AND state IN ('REFUNDED','REFUND_FAILED','WAIT_STAFF','WAIT_ERP','READY_REFUND','WAIT_RETURN','DECLINED'))) AND (?='' OR order_no=? OR after_sale_no=?)";
        var list=new ArrayList<Map<String,Object>>();
        boolean requiresVerdict=Set.of("REFUND_PENDING","REFUNDED","REFUND_FAILED","WAIT_STAFF","WAIT_ERP","READY_REFUND","WAIT_RETURN","DECLINED").contains(stateFilter);
        long first=(long)(page-1)*pageSize, offset=requiresVerdict?0:first;
        long total=requiresVerdict?0:db.queryForObject("SELECT COUNT(*)"+where,Long.class,tenant,stateFilter,stateFilter,stateFilter,stateFilter,key,key,key);
        final int batchSize=requiresVerdict?200:pageSize;
        while (true) {
            var batch=db.queryForList("SELECT member_id AS memberId,after_sale_no AS afterSaleNo,order_no AS orderNo,CASE WHEN state='WAIT_ERP' THEN 'WAIT_STAFF' ELSE state END AS state,remedy,approved_remedy AS approvedRemedy,refund_no AS refundNo,reason_code AS reasonCode,reserved_fen AS reservedFen,approved_fen AS approvedFen,created_at AS createdAt,updated_at AS updatedAt"+where+" ORDER BY created_at DESC,after_sale_no DESC LIMIT ? OFFSET ?",tenant,stateFilter,stateFilter,stateFilter,stateFilter,key,key,key,batchSize,offset);
            for (var row:batch) {
                row.remove("memberId");
                String id=(String)row.get("afterSaleNo");
                var projection=staffDetail(tenant,id);
                for (String field:List.of("state","remedy","approvedRemedy","refundNo","reasonCode","reservedFen","approvedFen","createdAt","updatedAt","simulated","refund","waitingHistoryConflict","reviewBlockedReason","refundReason","decision")) {
                    if (projection.containsKey(field)) row.put(field,projection.get(field));
                }
                if (requiresVerdict && !stateFilter.equals(row.get("state")) && !("WAIT_ERP".equals(stateFilter) && "WAIT_STAFF".equals(row.get("state")))) continue;
                if (!requiresVerdict) list.add(row);
                else {
                    if (total>=first && list.size()<pageSize) list.add(row);
                    total++;
                }
            }
            if (!requiresVerdict || batch.size()<batchSize) break;
            offset+=batchSize;
        }
        return Map.of("list",list,"total",total);
    }
    private static long fen(BigDecimal amount) {
        if (amount == null) throw new IllegalArgumentException("金额必须是整数分");
        try { return amount.longValueExact(); }
        catch (ArithmeticException ex) { throw new IllegalArgumentException("金额必须是整数分"); }
    }
    public Map<String,Object> review(long tenant, long actor, Review req) {
        if (req == null) throw new IllegalArgumentException("审核资料不完整");
        long amount = fen(req.approvedFen());
        if (req.decision()==null || !Set.of("DECLINED","REFUND_ONLY","RETURN_REFUND").contains(req.decision())
                || req.reason()==null || req.reason().isBlank() || req.reason().length()>500
                || ("DECLINED".equals(req.decision()) ? amount!=0 : amount<=0)
                || ("RETURN_REFUND".equals(req.decision()) && (req.returnAddress()==null || req.returnAddress().isBlank()))
                || (req.returnAddress()!=null && req.returnAddress().length()>500))
            throw new IllegalArgumentException("审核决定、原因或金额不正确");
        return tx.execute(status -> {
            var a = staffRow(tenant, req.orderNo(), req.afterSaleNo(), true);
            long member = ((Number)a.get("member_id")).longValue();
            if (recordedInstructionConflict(req.afterSaleNo(),a)) throw new IllegalArgumentException("历史退款记录待核实");
            if (!Set.of("WAIT_STAFF","WAIT_ERP").contains(a.get("state"))) {
                if (Objects.equals(a.get("approved_remedy"),req.decision()) && Objects.equals(a.get("decision_reason"),req.reason())
                        && a.get("review_amount_fen") instanceof Number prior && prior.longValue()==amount
                        && Objects.equals(a.get("return_address"),req.returnAddress())
                        && a.get("review_actor") instanceof Number reviewer && reviewer.longValue()==actor)
                    return staffDetail(tenant,req.afterSaleNo());
                throw new IllegalArgumentException("售后单已处理或正在自动处理");
            }
            if (!waitingHistory(req.afterSaleNo(),a).pristine()) throw new IllegalArgumentException("历史审核或退款记录待核实，暂不能审核或退款");
            verifyBinding(a,req.afterSaleNo());
            var order=orders.get(tenant,member,req.orderNo());
            ensureOriginal(order); ensureCase(order,req.afterSaleNo());
            var checks=signatures(req.afterSaleNo());
            if (checks.stream().anyMatch(c->"PENDING".equals(c.status()))) throw new IllegalArgumentException("请先核实全部包裹的签收日期");
            if (!checks.isEmpty()) {
                var decision=(Map<?,?>)staffDetailLocked(tenant,req.afterSaleNo()).get("decision");
                if (!"PENDING_REVIEW".equals(decision.get("status")) &&
                        !("DECLINED".equals(req.decision()) && ((List<?>)decision.get("actions")).contains("REVIEW_DECLINE")))
                    throw new IllegalArgumentException("签收凭据待核实或已超过申请期限，不能同意申请");
            }
            if (!"DECLINED".equals(req.decision())) ensureCapacity(tenant,member,order);
            if (amount>((Number)a.get("reserved_fen")).longValue()) throw new IllegalArgumentException("审核金额超过申请金额");
            String next="DECLINED".equals(req.decision()) ? "DECLINED" : "RETURN_REFUND".equals(req.decision()) ? "WAIT_RETURN" : "READY_REFUND";
            var now=LocalDateTime.now();
            db.update("UPDATE cocoflash_after_sale SET state=?,decision_reason=?,approved_remedy=?,approved_fen=?,review_amount_fen=?,return_address=?,receipt_reason=?,review_actor=?,reviewed_at=?,updated_at=? WHERE after_sale_no=?",next,req.reason(),req.decision(),amount,amount,req.returnAddress(),"RETURN_REFUND".equals(req.decision())?"等待仓库登记实际收货":null,actor,now,now,req.afterSaleNo());
            db.update("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,reason,amount_fen,created_at) VALUES (?,?,?,?,?,?)",req.afterSaleNo(),"REVIEW_"+req.decision(),actor,req.reason(),amount,now);
            return staffDetail(tenant,req.afterSaleNo());
        });
    }
    private boolean authorizedDecisionAmount(String id,Map<String,Object> a) {
        if (!(a.get("approved_fen") instanceof Number approved) || !(a.get("review_amount_fen") instanceof Number reviewed)) return false;
        if (approved.longValue()==reviewed.longValue()) return true;
        if (!"RETURN_REFUND".equals(a.get("approved_remedy")) || approved.longValue()<=0 || approved.longValue()>reviewed.longValue()) return false;
        Integer count=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_resolution z JOIN cocoflash_after_sale a ON a.after_sale_no=z.after_sale_no JOIN cocoflash_after_sale_event e ON e.id=a.active_receipt_event_id AND e.after_sale_no=z.after_sale_no AND e.action='RECEIPT_RESOLUTION' AND e.actor_id=z.actor_id AND e.reason=z.reason AND e.amount_fen=z.amount_fen AND e.created_at=z.created_at WHERE z.after_sale_no=? AND z.amount_fen=a.approved_fen AND z.created_at>=a.reviewed_at AND z.created_at<=?",Integer.class,id,LocalDateTime.now());
        return Integer.valueOf(1).equals(count);
    }
    public Map<String,Object> issue(long tenant,long actor,RefundRequest req) {
        if (req==null) throw new IllegalArgumentException("退款资料不完整");
        long amount=fen(req.approvedFen());
        if (amount<=0) throw new IllegalArgumentException("退款金额不正确");
        boolean send=Boolean.TRUE.equals(tx.execute(status -> {
            var a=staffRow(tenant,req.orderNo(),req.afterSaleNo(),true);
            long member=((Number)a.get("member_id")).longValue();
            if (recordedInstructionConflict(req.afterSaleNo(),a)) throw new IllegalArgumentException("历史退款记录待核实");
            if (!(a.get("approved_fen") instanceof Number approved) || approved.longValue()!=amount) throw new IllegalArgumentException("退款金额与审核不一致");
            if (Set.of("REFUND_PENDING","REFUNDED","REFUND_FAILED").contains(a.get("state")) && a.get("refund_actor")!=null) {
                if (req.decisionVersion()==null || !req.decisionVersion().matches("[1-9][0-9]*")) throw new IllegalArgumentException("退款确认版本不正确");
                var versions=db.queryForList("SELECT issued_version,merchant_observed FROM cocoflash_after_sale_decision_revision WHERE after_sale_no=? FOR UPDATE",req.afterSaleNo());
                if (versions.size()!=1 || !(versions.get(0).get("issued_version") instanceof Number originalVersion)) throw new IllegalArgumentException("原退款确认版本待核实");
                RefundFact booked=refundFact(tenant,member,req.afterSaleNo(),a);
                if (booked!=null) db.update("UPDATE cocoflash_after_sale_decision_revision SET merchant_observed=TRUE WHERE after_sale_no=?",req.afterSaleNo());
                boolean original=Long.toString(originalVersion.longValue()).equals(req.decisionVersion());
                if (!original && booked!=null && Set.of("SUCCESS","FAILED").contains(booked.state())) {
                    @SuppressWarnings("unchecked") var latest=(Map<String,Object>)staffDetailLocked(tenant,req.afterSaleNo()).get("decision");
                    if (!booked.state().equals(latest.get("status")) || !req.decisionVersion().equals(latest.get("version"))) throw new IllegalArgumentException("退款确认版本不一致");
                } else if (!original) throw new IllegalArgumentException("退款确认版本不一致");
                verifyBinding(a,req.afterSaleNo());
                if (!refundAuthorized(tenant,member,req.afterSaleNo(),Map.of("approvedFen",amount))) throw new IllegalArgumentException("原退款授权待核实");
                if (!"RETURN_REFUND".equals(a.get("approved_remedy")) && req.receiptEventId()!=null) throw new IllegalArgumentException("退款请求与原收货记录不一致");
                if ("RETURN_REFUND".equals(a.get("approved_remedy"))) {
                    Integer same=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_event WHERE after_sale_no=? AND action='REFUND_REQUEST' AND receipt_event_id=? AND amount_fen=?",Integer.class,req.afterSaleNo(),parseReceiptEventId(req.receiptEventId()),amount);
                    if (!Integer.valueOf(1).equals(same)) throw new IllegalArgumentException("退款请求与原收货记录不一致");
                }
                Integer observed=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_decision_revision WHERE after_sale_no=? AND merchant_observed=TRUE",Integer.class,req.afterSaleNo());
                Integer terminalObserved=db.queryForObject("SELECT COUNT(*) FROM cocoflash_after_sale_terminal_observation WHERE after_sale_no=?",Integer.class,req.afterSaleNo());
                return "REFUND_PENDING".equals(a.get("state")) && booked==null && Integer.valueOf(0).equals(observed) && Integer.valueOf(0).equals(terminalObserved) && merchantRecordCount(req.afterSaleNo(),a)==0;
            }
            @SuppressWarnings("unchecked") var currentDecision=(Map<String,Object>)staffDetailLocked(tenant,req.afterSaleNo()).get("decision");
            if (req.decisionVersion()==null || !req.decisionVersion().matches("[1-9][0-9]*") || !req.decisionVersion().equals(currentDecision.get("version")))
                throw new IllegalArgumentException("售后决定已变化，请重新核实");
            if (!"READY".equals(currentDecision.get("status"))) throw new IllegalArgumentException("退款资料待核实");
            if (!"READY_REFUND".equals(a.get("state")) || !validReview(req.afterSaleNo())
                    || ("RETURN_REFUND".equals(a.get("approved_remedy")) && (supplier.isNative() || a.get("receipt_verified_at")==null)))
                throw new IllegalArgumentException("审核或收货尚未完成");
            if (merchantRecordCount(req.afterSaleNo(),a)>0) throw new IllegalArgumentException("退款记录待核实，暂不能审核或退款");
            verifyBinding(a,req.afterSaleNo());
            if (!authorizedDecisionAmount(req.afterSaleNo(),a)) throw new IllegalArgumentException("退款金额与审核记录不一致");
            var order=orders.get(tenant,member,req.orderNo());
            ensureOriginal(order); ensureCase(order,req.afterSaleNo());
            ensureCapacity(tenant,member,order);
            Long receiptEvent=null;
            if ("REFUND_ONLY".equals(a.get("approved_remedy")) && req.receiptEventId()!=null) throw new IllegalArgumentException("退款请求无需收货记录");
            if ("RETURN_REFUND".equals(a.get("approved_remedy"))) {
                receiptEvent=parseReceiptEventId(req.receiptEventId());
                if (!(a.get("active_receipt_event_id") instanceof Number current) || current.longValue()!=receiptEvent) throw new IllegalArgumentException("收货记录已变化，请重新核实");
                verifyReceiptForRefund(tenant,member,req.afterSaleNo(),order,a);
            }
            var now=LocalDateTime.now();
            db.update("UPDATE cocoflash_after_sale SET state='REFUND_PENDING',refund_actor=?,refund_requested_at=?,updated_at=? WHERE after_sale_no=?",actor,now,now,req.afterSaleNo());
            db.update("UPDATE cocoflash_after_sale_decision_revision SET issued_version=? WHERE after_sale_no=?",Long.valueOf(req.decisionVersion()),req.afterSaleNo());
            db.update("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,reason,amount_fen,created_at,receipt_event_id) VALUES (?,'REFUND_REQUEST',?,'',?,?,?)",req.afterSaleNo(),actor,amount,now,receiptEvent);
            return true;
        }));
        var a=staffRow(tenant,req.orderNo(),req.afterSaleNo(),false);
        if (send) recoverAuthorized(tenant,((Number)a.get("member_id")).longValue(),req.afterSaleNo());
        return staffDetail(tenant,req.afterSaleNo());
    }
    public Map<String,Object> staffRefresh(long tenant,StaffIdentity req) {
        if(req==null) throw new IllegalArgumentException("订单号和售后单号不能为空"); var a=staffRow(tenant,req.orderNo(),req.afterSaleNo(),false); refresh(tenant,((Number)a.get("member_id")).longValue(),req.afterSaleNo()); return staffDetail(tenant,req.afterSaleNo());
    }
    public record ResolutionLine(String lineId,String parcelId,String lot,
            @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=StrictInt.class) int boxes) {}
    public record Resolution(String orderNo,String afterSaleNo,String evidenceHash,String reason,
                             BigDecimal approvedFen,List<ResolutionLine> lines) {}

    public Map<String,Object> resolve(long tenant,long actor,Resolution req) {
        if (req==null || req.reason()==null || req.reason().isBlank() || req.reason().length()>500)
            throw new IllegalArgumentException("收货处理原因不能为空");
        long amount=fen(req.approvedFen());
        return tx.execute(status -> {
            var a=staffRow(tenant,req.orderNo(),req.afterSaleNo(),true);
            if (recordedInstructionConflict(req.afterSaleNo(),a)) throw new IllegalArgumentException("历史退款记录待核实");
            if (supplier.isNative() || !"WAIT_RETURN".equals(a.get("state")) || !"RETURN_REFUND".equals(a.get("approved_remedy")) || !validReview(req.afterSaleNo()) || !(a.get("review_amount_fen") instanceof Number upper))
                throw new IllegalArgumentException("当前收货资料不能处理");
            long member=((Number)a.get("member_id")).longValue();
            verifyBinding(a,req.afterSaleNo());
            var order=orders.get(tenant,member,req.orderNo());
            ensureOriginal(order); ensureCase(order,req.afterSaleNo());
            validateResolution(tenant,member,req.afterSaleNo(),order,req.evidenceHash(),req.lines(),amount,upper.longValue());
            persistReceiptEvidence(req.afterSaleNo(),receiptItems(req.afterSaleNo()));
            LocalDateTime now=LocalDateTime.now();
            try {
                db.update("INSERT INTO cocoflash_after_sale_resolution(after_sale_no,evidence_hash,lines_json,amount_fen,actor_id,reason,created_at) VALUES (?,?,?,?,?,?,?)",req.afterSaleNo(),req.evidenceHash(),json.writeValueAsString(req.lines()),amount,actor,req.reason(),now);
            } catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalArgumentException("收货明细不正确"); }
            for (var line:db.queryForList("SELECT line_id,parcel_id FROM cocoflash_after_sale_line WHERE after_sale_no=?",req.afterSaleNo())) {
                int boxes=req.lines().stream().filter(x->Objects.equals(x.lineId(),line.get("line_id")) && Objects.equals(x.parcelId(),line.get("parcel_id"))).mapToInt(ResolutionLine::boxes).sum();
                db.update("INSERT INTO cocoflash_return_effective_line(after_sale_no,line_id,parcel_id,boxes) VALUES (?,?,?,?)",req.afterSaleNo(),line.get("line_id"),line.get("parcel_id"),boxes);
            }
            db.update("UPDATE cocoflash_after_sale SET state='READY_REFUND',approved_fen=?,receipt_reason=?,receipt_hash=?,receipt_verified_at=?,updated_at=? WHERE after_sale_no=?",amount,req.reason(),req.evidenceHash(),now,now,req.afterSaleNo());
            setReceiptEvent(req.afterSaleNo(),"RECEIPT_RESOLUTION",actor,req.reason(),amount,req.evidenceHash(),now);
            return staffDetail(tenant,req.afterSaleNo());
        });
    }
    private void validateResolution(long tenant,long member,String id,PurchaseOrderStore.OrderView order,String hash,
                                    List<ResolutionLine> proposed,long amount,long upper) {
        if (supplier.isNative() || proposed==null || proposed.isEmpty() || hash==null || amount<=0 || amount>upper)
            throw new IllegalArgumentException("收货证据或金额不正确");
        var receipts=receiptItems(id);
        if (receipts.isEmpty() || !hash.equals(hashObject(receipts)) || receipts.stream().anyMatch(r->r.erpInstance()==null || r.erpSkuId()==null))
            throw new IllegalArgumentException("收货证据已变化或来源不完整");
        var requested=db.queryForList("SELECT line_id,parcel_id,boxes,unit_fen FROM cocoflash_after_sale_line WHERE after_sale_no=?",id);
        var shipment=shipments.memberReadOnly(tenant,member,order.orderNo());
        var received=new HashMap<List<String>,Integer>();
        var selected=new HashMap<List<String>,Integer>();
        long maximum=0;
        boolean discrepancy=false;
        for (var r:receipts) {
            if (r.lineId()==null || r.parcelId()==null || r.lot()==null || r.lot().isBlank() || r.boxes()<=0 || !Set.of("ACCEPTED","DAMAGED").contains(r.result())) throw new IllegalArgumentException("收货明细不完整");
            var line=requested.stream().filter(x->Objects.equals(x.get("line_id"),r.lineId()) && Objects.equals(x.get("parcel_id"),r.parcelId())).findFirst().orElseThrow(()->new IllegalArgumentException("收货商品与申请不符"));
            var original=order.lines().stream().filter(x->x.lineId().equals(r.lineId())).findFirst().orElseThrow(()->new IllegalArgumentException("原商品不存在"));
            if (!Objects.equals(original.erpInstance(),r.erpInstance()) || !Objects.equals(original.erpSkuId(),r.erpSkuId())) throw new IllegalArgumentException("收货规格与原单不符");
            if (r.parcelId().isEmpty()) discrepancy=true;
            if (!r.parcelId().isEmpty()) {
                if (shipment.incompleteReason()!=null || "UNKNOWN".equals(shipment.state())) throw new IllegalArgumentException("原包裹待核实");
                var parcel=shipment.packages().stream().filter(x->r.parcelId().equals(x.parcelId())).findFirst().orElseThrow(()->new IllegalArgumentException("原包裹不存在"));
                int shipped=parcel.lines().stream().filter(x->r.lineId().equals(x.lineId()) && Objects.equals(original.erpInstance(),x.erpInstance()) && Objects.equals(original.erpSkuId(),x.erpSkuId())).mapToInt(ShipmentReadback.Line::boxes).sum();
                if (shipped<=0) throw new IllegalArgumentException("原包裹商品待核实");
                if (parcel.lines().stream().noneMatch(x->r.lineId().equals(x.lineId()) && r.lot().equals(x.lot()))) discrepancy=true;
                int current=receipts.stream().filter(x->r.lineId().equals(x.lineId()) && r.parcelId().equals(x.parcelId())).mapToInt(Receipt::boxes).sum();
                Integer previous=db.queryForObject("SELECT COALESCE(SUM(boxes),0) FROM (SELECT r.boxes FROM cocoflash_mock_return_receipt_item r JOIN cocoflash_after_sale a ON a.after_sale_no=r.after_sale_no WHERE a.order_no=? AND a.after_sale_no<>? AND r.line_id=? AND r.parcel_id=? AND r.result IN ('ACCEPTED','DAMAGED') UNION ALL SELECT r.boxes FROM cocoflash_mock_after_sale_receipt r JOIN cocoflash_after_sale a ON a.after_sale_no=r.after_sale_no WHERE a.order_no=? AND a.after_sale_no<>? AND r.line_id=? AND r.parcel_id=? AND r.result IN ('ACCEPTED','DAMAGED')) receipts",Integer.class,order.orderNo(),id,r.lineId(),r.parcelId(),order.orderNo(),id,r.lineId(),r.parcelId());
                if ((long)current+previous>shipped) throw new IllegalArgumentException("原包裹累计收货超量");
            }
            var key=List.of(r.lineId(),r.parcelId(),r.lot());
            received.merge(key,r.boxes(),Math::addExact);
            maximum=Math.addExact(maximum,Math.multiplyExact((long)r.boxes(),((Number)line.get("unit_fen")).longValue()));
        }
        for (var item:proposed) {
            if (item==null || item.lineId()==null || item.parcelId()==null || item.lot()==null || item.boxes()<=0) throw new IllegalArgumentException("审核明细不正确");
            var key=List.of(item.lineId(),item.parcelId(),item.lot());
            if (selected.putIfAbsent(key,item.boxes())!=null) throw new IllegalArgumentException("审核明细重复");
        }
        if (!selected.equals(received) || amount>maximum) throw new IllegalArgumentException("审核数量或金额与实际收货不符");
        for (var original:order.lines()) {
            int current=receipts.stream().filter(r->original.lineId().equals(r.lineId())).mapToInt(Receipt::boxes).sum();
            Integer priorModern=db.queryForObject("SELECT COALESCE(SUM(r.boxes),0) FROM cocoflash_mock_return_receipt_item r JOIN cocoflash_after_sale a ON a.after_sale_no=r.after_sale_no WHERE a.order_no=? AND a.after_sale_no<>? AND r.line_id=? AND r.result IN ('ACCEPTED','DAMAGED')",Integer.class,order.orderNo(),id,original.lineId());
            Integer priorLegacy=db.queryForObject("SELECT COALESCE(SUM(r.boxes),0) FROM cocoflash_mock_after_sale_receipt r JOIN cocoflash_after_sale a ON a.after_sale_no=r.after_sale_no WHERE a.order_no=? AND a.after_sale_no<>? AND r.line_id=? AND r.result IN ('ACCEPTED','DAMAGED')",Integer.class,order.orderNo(),id,original.lineId());
            if ((long)current+priorModern+priorLegacy>original.boxes()) throw new IllegalArgumentException("原商品累计收货超量");
        }
        for (var line:requested) {
            int boxes=receipts.stream().filter(r->Objects.equals(r.lineId(),line.get("line_id")) && Objects.equals(r.parcelId(),line.get("parcel_id"))).mapToInt(Receipt::boxes).sum();
            if (boxes>((Number)line.get("boxes")).longValue()) throw new IllegalArgumentException("收货数量超过申请");
            if (boxes<((Number)line.get("boxes")).longValue()) discrepancy=true;
        }
        if (!discrepancy) throw new IllegalArgumentException("收货明细一致，无需差异处理");
    }
    private void verifyReceiptForRefund(long tenant,long member,String id,PurchaseOrderStore.OrderView order,Map<String,Object> a) {
        if (!(a.get("approved_fen") instanceof Number approved) || !(a.get("review_amount_fen") instanceof Number review) || !(a.get("reserved_fen") instanceof Number reserved) || approved.longValue()<=0 || approved.longValue()>review.longValue() || review.longValue()>reserved.longValue() || reserved.longValue()>order.snapshot().totalFen()) throw new IllegalArgumentException("退款审核上限待核实");
        LocalDateTime reviewed=localTime(a.get("reviewed_at"));
        LocalDateTime verified=localTime(a.get("receipt_verified_at"));
        if (supplier.isNative() || reviewed==null || verified==null || verified.isBefore(reviewed) || verified.isAfter(LocalDateTime.now())
                || a.get("receipt_hash")==null || !Objects.equals(a.get("receipt_hash"),hashObject(receiptItems(id))))
            throw new IllegalArgumentException("退货收货证据已变化，待重新核实");
        var current=receiptItems(id);
        var snapshots=db.queryForList("SELECT evidence_json FROM cocoflash_return_receipt_evidence WHERE after_sale_no=? AND evidence_hash=?",id,a.get("receipt_hash"));
        try {
            if (snapshots.size()!=1 || snapshots.get(0).get("evidence_json")==null) throw new IllegalArgumentException("收货快照待核实");
            List<Receipt> saved=json.readValue(snapshots.get(0).get("evidence_json").toString(),json.getTypeFactory().constructCollectionType(List.class,Receipt.class));
            if (!current.equals(saved) || !Objects.equals(a.get("receipt_hash"),hashObject(saved))) throw new IllegalArgumentException("收货快照不一致");
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalArgumentException("收货快照不完整"); }
        if (!(a.get("active_receipt_event_id") instanceof Number eventId)) throw new IllegalArgumentException("当前收货记录待核实");
        long boxes=current.stream().mapToLong(Receipt::boxes).sum();
        var events=db.queryForList("SELECT action,receipt_hash,receipt_boxes,amount_fen,actor_id,reason,created_at FROM cocoflash_after_sale_event WHERE id=? AND after_sale_no=?",eventId.longValue(),id);
        if (events.size()!=1 || !Objects.equals(events.get(0).get("receipt_hash"),a.get("receipt_hash")) || !(events.get(0).get("receipt_boxes") instanceof Number eventBoxes) || eventBoxes.longValue()!=boxes || !(events.get(0).get("amount_fen") instanceof Number eventAmount) || eventAmount.longValue()!=((Number)a.get("approved_fen")).longValue()) throw new IllegalArgumentException("当前收货记录不一致");
        var resolved=db.queryForList("SELECT evidence_hash,lines_json,amount_fen,actor_id,reason,created_at FROM cocoflash_after_sale_resolution WHERE after_sale_no=?",id);
        if (resolved.isEmpty() && !"RECEIPT_MATCHED".equals(events.get(0).get("action")) || !resolved.isEmpty() && !"RECEIPT_RESOLUTION".equals(events.get(0).get("action"))) throw new IllegalArgumentException("当前收货记录类型不一致");
        if (resolved.isEmpty()) {
            if (receiptCheck(tenant,member,id,order,((Number)a.get("approved_fen")).longValue(),false).diagnostic()!=null) throw new IllegalArgumentException("退货收货证据待核实");
            return;
        }
        if (resolved.size()!=1 || !Objects.equals(resolved.get(0).get("actor_id"),events.get(0).get("actor_id")) || !Objects.equals(resolved.get(0).get("reason"),events.get(0).get("reason")) || !Objects.equals(localTime(resolved.get(0).get("created_at")),localTime(events.get(0).get("created_at"))) || ((Number)resolved.get(0).get("amount_fen")).longValue()!=((Number)a.get("approved_fen")).longValue()) throw new IllegalArgumentException("收货处理金额不一致");
        try {
            List<ResolutionLine> lines=json.readValue(resolved.get(0).get("lines_json").toString(),json.getTypeFactory().constructCollectionType(List.class,ResolutionLine.class));
            validateResolution(tenant,member,id,order,(String)resolved.get(0).get("evidence_hash"),lines,((Number)a.get("approved_fen")).longValue(),((Number)a.get("review_amount_fen")).longValue());
            var stored=db.queryForList("SELECT line_id,parcel_id,boxes FROM cocoflash_return_effective_line WHERE after_sale_no=?",id);
            var originalLines=db.queryForList("SELECT line_id,parcel_id FROM cocoflash_after_sale_line WHERE after_sale_no=?",id);
            if (stored.size()!=originalLines.size()) throw new IllegalArgumentException("有效收货盒数待核实");
            for (var line:stored) {
                long expected=lines.stream().filter(x->Objects.equals(x.lineId(),line.get("line_id")) && Objects.equals(x.parcelId(),line.get("parcel_id"))).mapToLong(ResolutionLine::boxes).sum();
                if (originalLines.stream().noneMatch(x->Objects.equals(x.get("line_id"),line.get("line_id")) && Objects.equals(x.get("parcel_id"),line.get("parcel_id"))) || ((Number)line.get("boxes")).longValue()!=expected)
                    throw new IllegalArgumentException("有效收货盒数待核实");
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalArgumentException("收货处理记录不完整"); }
    }
    private Map<String,Object> reconcile(long tenant,long member,String id) {
        var a=locked(tenant,member,id);
        var original=orders.get(tenant,member,(String)a.get("order_no"));
        if ("HISTORIC_REVIEW".equals(original.state())) throw new IllegalArgumentException("历史原单待核实");
        if (recordedInstructionConflict(id,a)) return detail(tenant,member,id);
        if (Set.of("DECLINED","REFUNDED","REFUND_PENDING","AUTO_STOP_PENDING","REFUND_FAILED").contains(a.get("state"))) return detail(tenant,member,id);
        if ("READY_REFUND".equals(a.get("state")) && "RETURN_REFUND".equals(a.get("approved_remedy"))
                && (supplier.isNative() || a.get("active_receipt_event_id")==null || a.get("receipt_hash")==null || !Objects.equals(a.get("receipt_hash"),hashObject(receiptItems(id))))) {
            db.update("DELETE FROM cocoflash_after_sale_resolution WHERE after_sale_no=?",id);
            db.update("DELETE FROM cocoflash_return_effective_line WHERE after_sale_no=?",id);
            db.update("UPDATE cocoflash_after_sale SET state='WAIT_RETURN',approved_fen=review_amount_fen,receipt_hash=NULL,receipt_verified_at=NULL,active_receipt_event_id=NULL,receipt_reason=?,updated_at=? WHERE after_sale_no=?","收货资料已变化，请重新核实",LocalDateTime.now(),id);
            return detail(tenant,member,id);
        }
        if ("WAIT_RETURN".equals(a.get("state")) && validReview(id) && a.get("approved_fen")!=null) {
            if (supplier.isNative()) { db.update("UPDATE cocoflash_after_sale SET receipt_reason=? WHERE after_sale_no=?","等待吉客云核实同一退货单及商品的实际收货",id); return detail(tenant,member,id); }
            ReceiptCheck check=receiptCheck(tenant,member,id,original,((Number)a.get("approved_fen")).longValue());
            if (check.diagnostic()==null && check.resolvedFen()==null) {
                var now=LocalDateTime.now(); String currentHash=hashObject(receiptItems(id));
                db.update("UPDATE cocoflash_after_sale SET state='READY_REFUND',receipt_reason=NULL,receipt_hash=?,receipt_verified_at=?,updated_at=? WHERE after_sale_no=? AND state='WAIT_RETURN'",currentHash,now,now,id);
                setReceiptEvent(id,"RECEIPT_MATCHED",0,"System verified full receipt",((Number)a.get("approved_fen")).longValue(),currentHash,now);
            } else {
                db.update("UPDATE cocoflash_after_sale SET receipt_reason=? WHERE after_sale_no=?",check.diagnostic(),id);
            }
        }
        return detail(tenant,member,id);
    }
    private record Receipt(String lineId,String parcelId,String erpInstance,String erpSkuId,int boxes,String lot,String result) {}
    private record ReceiptCheck(String diagnostic,Long resolvedFen,String resolutionReason) {}
    private List<Receipt> receiptItems(String id) {
        var modern=db.query("SELECT line_id,parcel_id,CONVERT(erp_instance USING utf8mb4),CONVERT(erp_sku_id USING utf8mb4),boxes,lot,result FROM cocoflash_mock_return_receipt_item WHERE after_sale_no=? ORDER BY line_id,parcel_id,erp_instance,erp_sku_id,lot,result,boxes FOR UPDATE",(rs,n)->new Receipt(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5),rs.getString(6),rs.getString(7)),id);
        var legacy=db.query("SELECT line_id,parcel_id,boxes,lot,result FROM cocoflash_mock_after_sale_receipt WHERE after_sale_no=? ORDER BY line_id,parcel_id FOR UPDATE",(rs,n)->new Receipt(rs.getString(1),rs.getString(2),null,null,rs.getInt(3),rs.getString(4),rs.getString(5)),id);
        if (!modern.isEmpty() && !legacy.isEmpty()) { var both=new ArrayList<Receipt>(modern); both.addAll(legacy); return both; }
        return modern.isEmpty()?legacy:modern;
    }
    private ReceiptCheck receiptCheck(long tenant,long member,String id,PurchaseOrderStore.OrderView original,long originalApproval) {
        return receiptCheck(tenant,member,id,original,originalApproval,true);
    }
    private ReceiptCheck receiptCheck(long tenant,long member,String id,PurchaseOrderStore.OrderView original,long originalApproval,boolean persist) {
        if (persist) db.queryForList("SELECT order_no FROM cocoflash_purchase_order WHERE order_no=? FOR UPDATE",original.orderNo());
        var lines=db.queryForList("SELECT line_id,parcel_id,boxes,unit_fen FROM cocoflash_after_sale_line WHERE after_sale_no=? ORDER BY line_id,parcel_id",id);
        List<Receipt> receipts;
        try { receipts=receiptItems(id); } catch (IllegalStateException e) { return new ReceiptCheck(e.getMessage(),null,null); }
        if (lines.isEmpty() || receipts.isEmpty()) return new ReceiptCheck("等待仓库登记实际收货",null,null);
        String evidence=hashObject(receipts);
        if (persist) persistReceiptEvidence(id,receipts);
        if (receipts.stream().anyMatch(r -> r.erpInstance()==null) && receipts.stream().anyMatch(r -> r.erpInstance()!=null)) return new ReceiptCheck("多个收货来源待核实",null,null);
        var shipment=persist ? shipments.member(tenant,member,original.orderNo()) : shipments.memberReadOnly(tenant,member,original.orderNo());
        boolean sourceKnown=shipment.incompleteReason()==null && !"UNKNOWN".equals(shipment.state());
        String diagnostic=null;
        var seen=new HashSet<String>(); var received=new HashMap<String,Integer>(); var receivedLots=new HashMap<List<String>,Integer>();
        for (var receipt:receipts) {
            String key=receipt.lineId()+":"+receipt.parcelId();
            var line=lines.stream().filter(l -> receipt.lineId().equals(l.get("line_id")) && receipt.parcelId().equals(l.get("parcel_id"))).findFirst().orElse(null);
            var selected=original.lines().stream().filter(l -> receipt.lineId().equals(l.lineId())).findFirst().orElse(null);
            if (line==null || selected==null || receipt.boxes()<=0 || receipt.lot()==null || receipt.lot().isBlank() || !Set.of("ACCEPTED","DAMAGED").contains(receipt.result())) return new ReceiptCheck("实际收货行、数量、批号或验货结果不完整，待客服核实",null,null);
            if ((receipt.erpInstance()!=null && !Objects.equals(receipt.erpInstance(),selected.erpInstance())) || (receipt.erpSkuId()!=null && !Objects.equals(receipt.erpSkuId(),selected.erpSkuId()))) return new ReceiptCheck("实际收货规格与原单不符，待客服核实",null,null);
            if (receipt.erpInstance()==null || receipt.erpSkuId()==null) diagnostic="实际收货规格来源缺失，待客服核实";
            received.merge(key,receipt.boxes(),Math::addExact);
            if (received.get(key)>((Number)line.get("boxes")).intValue()) return new ReceiptCheck("收货数量超过本次原单申请，待客服核实",null,null);
            if (!sourceKnown || receipt.parcelId()==null || receipt.parcelId().isBlank()) { diagnostic="原发货包裹或批号未知，待客服核实"; continue; }
            var parcel=shipment.packages().stream().filter(p -> receipt.parcelId().equals(p.parcelId())).findFirst().orElse(null);
            if (parcel==null) {diagnostic="原发货包裹待核实";continue;}
            int matched=parcel.lines().stream().filter(l -> receipt.lineId().equals(l.lineId()) && Objects.equals(selected.erpInstance(),l.erpInstance()) && Objects.equals(selected.erpSkuId(),l.erpSkuId()) && receipt.lot().equals(l.lot())).mapToInt(ShipmentReadback.Line::boxes).sum();
            var lotKey=List.of(receipt.lineId(),receipt.parcelId(),receipt.lot());int inCase=receivedLots.merge(lotKey,receipt.boxes(),Math::addExact);
            Integer legacyOther=db.queryForObject("SELECT COALESCE(SUM(r.boxes),0) FROM cocoflash_mock_after_sale_receipt r JOIN cocoflash_after_sale a ON a.after_sale_no=r.after_sale_no WHERE a.order_no=? AND a.after_sale_no<>? AND r.line_id=? AND r.parcel_id=? AND r.lot=? AND r.result IN ('ACCEPTED','DAMAGED')",Integer.class,original.orderNo(),id,receipt.lineId(),receipt.parcelId(),receipt.lot());
            Integer modernOther=db.queryForObject("SELECT COALESCE(SUM(r.boxes),0) FROM cocoflash_mock_return_receipt_item r JOIN cocoflash_after_sale a ON a.after_sale_no=r.after_sale_no WHERE a.order_no=? AND a.after_sale_no<>? AND r.line_id=? AND r.parcel_id=? AND r.lot=? AND r.result IN ('ACCEPTED','DAMAGED')",Integer.class,original.orderNo(),id,receipt.lineId(),receipt.parcelId(),receipt.lot());
            if (matched>0 && matched<inCase+legacyOther+modernOther) return new ReceiptCheck("原包裹同批号累计收货超量，待客服核实",null,null);
            if (matched==0) diagnostic="收货批号或规格与原包裹不符，待客服核实";
        }
        for (var line:lines) {
            String key=line.get("line_id")+":"+line.get("parcel_id");
            if (received.getOrDefault(key,0)!=((Number)line.get("boxes")).intValue()) diagnostic="仓库收货数量不符，待客服核实";
        }
        if (diagnostic==null) return new ReceiptCheck(null,null,null);
        return new ReceiptCheck(diagnostic,null,null);
    }

    private Long parseReceiptEventId(String value) {
        if (value==null || !value.matches("[1-9][0-9]*")) throw new IllegalArgumentException("收货记录编号不正确");
        try { return Long.valueOf(value); } catch (NumberFormatException ex) { throw new IllegalArgumentException("收货记录编号不正确"); }
    }
    private void persistReceiptEvidence(String id,List<Receipt> receipts) {
        try { db.update("INSERT IGNORE INTO cocoflash_return_receipt_evidence(after_sale_no,evidence_hash,evidence_json,observed_at) VALUES (?,?,?,?)",id,hashObject(receipts),json.writeValueAsString(receipts),LocalDateTime.now()); }
        catch (Exception ex) { throw new IllegalStateException("收货证据保存失败",ex); }
    }
    private void setReceiptEvent(String id,String action,long actor,String reason,long amount,String hash,LocalDateTime now) {
        long boxes=receiptItems(id).stream().mapToLong(Receipt::boxes).sum();
        db.update("INSERT INTO cocoflash_after_sale_event(after_sale_no,action,actor_id,reason,amount_fen,created_at,receipt_hash,receipt_boxes) VALUES (?,?,?,?,?,?,?,?)",id,action,actor,reason,amount,now,hash,boxes);
        Long eventId=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        if (eventId==null || eventId<=0) throw new IllegalStateException("收货记录保存失败");
        db.update("UPDATE cocoflash_after_sale SET active_receipt_event_id=? WHERE after_sale_no=?",eventId,id);
    }
    private String hashObject(Object value) { try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));} catch(Exception e) {throw new IllegalStateException("证据计算失败");} }
    private void lockOrder(long tenant,String orderNo) {
        var rows=db.queryForList("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=? FOR UPDATE",tenant,orderNo);
        if (rows.size()!=1) throw new IllegalArgumentException("原订单不存在");
    }
    private Map<String,Object> locked(long tenant,long member,String id) {
        var original=db.queryForList("SELECT order_no FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND after_sale_no=?",tenant,member,id);
        if (original.size()!=1) throw new IllegalArgumentException("售后单不存在");
        lockOrder(tenant,(String)original.get(0).get("order_no"));
        var rows=db.queryForList("SELECT * FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND after_sale_no=? FOR UPDATE",tenant,member,id);
        if (rows.size()!=1) throw new IllegalArgumentException("售后单不存在");return rows.get(0);
    }
    private String fault() { if (faultFile.isBlank()) return "OK"; try { return Files.readString(Path.of(faultFile)).trim(); } catch(Exception e) { return "PAYMENT_READ_UNAVAILABLE"; } }
    private String hash(Apply r) { try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(r)));} catch(Exception e) {throw new IllegalArgumentException("申请资料不正确");} }
    private static String id() {return UUID.randomUUID().toString().replace("-","");}
}
