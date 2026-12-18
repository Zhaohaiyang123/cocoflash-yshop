package co.yixiang.yshop.module.order.service.cocoflash;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
public class PurchaseOrderStore {
    public record Shortage(long skuId, int requestedBoxes, int lockedBoxes, int missingBoxes) {}
    public record OrderLine(String lineId, long skuId, long productId, String displayName, Map<String,String> values,
                            String erpInstance, String erpSkuId, int boxes, Integer unitFen, Long lineFen,
                            Long availableBoxes, boolean buyable, String reason) {}
    public record OrderView(boolean orderCreated, String orderNo, String state,
                            @com.fasterxml.jackson.annotation.JsonFormat(shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS") LocalDateTime paymentDeadline,
                            String reason, List<Shortage> shortages, List<OrderLine> lines,
                            CheckoutQuoteService.Snapshot snapshot, boolean canPay, Long paidAt, long serverNow,
                            String refundState, String inventoryReleaseState, String handoffNo, Long warehouseAcceptedAt,
                            String originalState, String originalReason, boolean cancelRequested, Map<String,Object> retailLensConsent) {}
    public record SubmitResult(String code, boolean orderCreated, String orderNo) {}
    public record Decision(String action, OrderView order) {}

    private final JdbcTemplate db;
    private final CheckoutQuoteService quotes;
    private final co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi buyers;
    private final ObjectMapper json;
    private final SupplierPort supplier;

    public PurchaseOrderStore(JdbcTemplate db, CheckoutQuoteService quotes, ObjectMapper json, co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi buyers, SupplierPort supplier) {
        this.db = db;
        this.quotes = quotes;
        this.buyers = buyers;
        this.json = json;
        this.supplier = supplier;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public SubmitResult create(long tenant, long member, String quoteId, String submissionKey, Boolean noticeAccepted, String noticeVersion) {
        if (submissionKey == null || !submissionKey.matches("[A-Za-z0-9_-]{8,128}") || quoteId == null || !quoteId.matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException("下单信息不完整");
        var members = db.queryForList("SELECT id FROM yshop_user WHERE id=? AND tenant_id=? AND status=0 AND deleted=0 FOR UPDATE", member, tenant);
        if (members.size() != 1) throw new IllegalArgumentException("会员身份不可用");
        var existing = db.queryForList("SELECT quote_id,outcome,order_no FROM cocoflash_order_intent WHERE tenant_id=? AND member_id=? AND submission_key=? FOR UPDATE",
                tenant, member, submissionKey);
        if (!existing.isEmpty()) {
            var intent = existing.get(0);
            if (!quoteId.equals(intent.get("quote_id"))) throw new IllegalArgumentException("该提交编号已用于其他报价");
            return switch ((String) intent.get("outcome")) {
                case "STALE" -> new SubmitResult("QUOTE_CHANGED_BEFORE_ORDER",false,null);
                case "AMBIGUOUS" -> new SubmitResult("QUOTE_ORDER_AMBIGUOUS",false,null);
                case "CREATED" -> {
                    String original = (String) intent.get("order_no");
                    if (!validOrderNo(original)) throw new IllegalStateException("原单编号待核实");
                    yield new SubmitResult(null,true,original);
                }
                default -> throw new IllegalStateException("原下单意图待核实");
            };
        }
        Integer owned = db.queryForObject("SELECT COUNT(*) FROM cocoflash_checkout_quote WHERE id=? AND tenant_id=? AND member_id=?",
                Integer.class, quoteId, tenant, member);
        if (!Integer.valueOf(1).equals(owned)) throw new IllegalArgumentException("报价不存在");
        var bindings = db.queryForList("SELECT state,order_no FROM cocoflash_quote_order_binding WHERE tenant_id=? AND member_id=? AND quote_id=? FOR UPDATE", tenant,member,quoteId);
        var originals = db.query("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND quote_id=? ORDER BY order_no LIMIT 2 FOR UPDATE", (rs,n) -> rs.getString(1), tenant,member,quoteId);
        if (!bindings.isEmpty() && "STALE".equals(bindings.get(0).get("state")) && originals.isEmpty()) {
            db.update("INSERT INTO cocoflash_order_intent(tenant_id,member_id,submission_key,quote_id,outcome,created_at) VALUES (?,?,?,?,'STALE',?)",tenant,member,submissionKey,quoteId,LocalDateTime.now());
            return new SubmitResult("QUOTE_CHANGED_BEFORE_ORDER",false,null);
        }
        boolean ambiguous = originals.size() > 1 || (!bindings.isEmpty() && (!"SINGLE".equals(bindings.get(0).get("state")) || originals.size() != 1 || !Objects.equals(bindings.get(0).get("order_no"), originals.get(0))));
        if (ambiguous) {
            db.update("INSERT INTO cocoflash_quote_order_binding(tenant_id,member_id,quote_id,state,order_no) VALUES (?,?,?,'AMBIGUOUS',NULL) ON DUPLICATE KEY UPDATE state='AMBIGUOUS',order_no=NULL",tenant,member,quoteId);
            db.update("INSERT INTO cocoflash_order_intent(tenant_id,member_id,submission_key,quote_id,outcome,created_at) VALUES (?,?,?,?,'AMBIGUOUS',?)",tenant,member,submissionKey,quoteId,LocalDateTime.now());
            return new SubmitResult("QUOTE_ORDER_AMBIGUOUS",false,null);
        }
        if (originals.size() == 1) {
            String original = originals.get(0);
            if (!validOrderNo(original)) throw new IllegalStateException("原单编号待核实");
            db.update("INSERT IGNORE INTO cocoflash_quote_order_binding(tenant_id,member_id,quote_id,state,order_no) VALUES (?,?,?,'SINGLE',?)",tenant,member,quoteId,original);
            db.update("INSERT INTO cocoflash_order_intent(tenant_id,member_id,submission_key,quote_id,outcome,order_no,created_at) VALUES (?,?,?,?,'CREATED',?,?)",tenant,member,submissionKey,quoteId,original,LocalDateTime.now());
            return new SubmitResult(null,true,original);
        }
        CheckoutQuoteService.Snapshot snapshot;
        try {
            snapshot = quotes.requireCurrent(tenant, member, quoteId);
        } catch (IllegalArgumentException stale) {
            db.update("INSERT INTO cocoflash_quote_order_binding(tenant_id,member_id,quote_id,state,order_no) VALUES (?,?,?,'STALE',NULL)",tenant,member,quoteId);
            db.update("INSERT INTO cocoflash_order_intent(tenant_id,member_id,submission_key,quote_id,outcome,created_at) VALUES (?,?,?,?,'STALE',?)",
                    tenant, member, submissionKey, quoteId, LocalDateTime.now());
            return new SubmitResult("QUOTE_CHANGED_BEFORE_ORDER",false,null);
        }
        String policy = quotes.noticePolicy(tenant,snapshot);
        if ("UNKNOWN".equals(policy)) throw new IllegalArgumentException("商品类型尚未核实，请联系商家确认后再下单");
        if ("REQUIRED".equals(policy) && (!Boolean.TRUE.equals(noticeAccepted) || !CheckoutQuoteService.NOTICE_VERSION.equals(noticeVersion)))
            throw new IllegalArgumentException("请先阅读并确认镜片拆封与退货提醒");
        String orderNo = cn.hutool.core.util.IdUtil.getSnowflake(0, 0).nextIdStr();
        LocalDateTime now = LocalDateTime.now();
        db.update("INSERT INTO cocoflash_purchase_order(order_no,tenant_id,member_id,quote_id,snapshot_json,state,shortages_json,created_at,updated_at) VALUES (?,?,?,?,?,'LOCK_PENDING','[]',?,?)",
                orderNo, tenant, member, quoteId, write(snapshot), now, now);
        if ("REQUIRED".equals(policy)) db.update("INSERT INTO cocoflash_retail_lens_consent(order_no,tenant_id,member_id,quote_id,notice_version,notice_text,accepted_at) VALUES (?,?,?,?,?,?,?)",orderNo,tenant,member,quoteId,CheckoutQuoteService.NOTICE_VERSION,CheckoutQuoteService.NOTICE_TEXT,now);
        db.update("INSERT INTO cocoflash_quote_order_binding(tenant_id,member_id,quote_id,state,order_no) VALUES (?,?,?,'SINGLE',?)",tenant,member,quoteId,orderNo);
        for (var line : snapshot.lines()) {
            String lineId = UUID.randomUUID().toString().replace("-", "");
            db.update("INSERT INTO cocoflash_purchase_order_line(line_id,order_no,sku_id,line_json) VALUES (?,?,?,?)",
                    lineId, orderNo, line.skuId(), write(line));
        }
        db.update("INSERT INTO cocoflash_order_intent(tenant_id,member_id,submission_key,quote_id,outcome,order_no,created_at) VALUES (?,?,?,?,'CREATED',?,?)",
                tenant, member, submissionKey, quoteId, orderNo, now);
        return new SubmitResult(null,true,orderNo);
    }

    @Transactional(readOnly = true)
    public OrderView get(long tenant, long member, String orderNo) {
        try { return view(tenant,member,orderNo,false); }
        catch (IllegalStateException e) {
            if (!supplier.isNative() || !("订单原明细不完整".equals(e.getMessage()) || "订单原明细不一致".equals(e.getMessage()) || "订单缺货资料无法读取".equals(e.getMessage()))) throw e;
            var rows=db.queryForList("SELECT state,reason,payment_deadline,snapshot_json,cancel_requested FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=?",tenant,member,orderNo);
            if (rows.size()!=1) throw new IllegalArgumentException("订单不存在");
            var r=rows.get(0); CheckoutQuoteService.Snapshot snapshot;
            snapshot=null;
            Object d=r.get("payment_deadline"); LocalDateTime deadline=d==null?null:d instanceof LocalDateTime t?t:((Timestamp)d).toLocalDateTime();
            boolean cancelled=Boolean.TRUE.equals(r.get("cancel_requested")) || r.get("cancel_requested") instanceof Number n && n.intValue()!=0;
            return new OrderView(true,orderNo,"HISTORIC_REVIEW",deadline,"原订单明细待核实",List.of(),List.of(),snapshot,false,null,java.time.Instant.now().toEpochMilli(),null,null,null,null,(String)r.get("state"),(String)r.get("reason"),cancelled,retailLensConsent(tenant,member,orderNo));
        }
    }
    // Keep a malformed historical row visible without returning its untrusted snapshot.
    OrderView centerView(long tenant,long member,String no) {
        try {
            OrderView order=view(tenant,member,no,false);
            if (!supplier.isNative()) {
                var row=db.queryForMap("SELECT quote_id,snapshot_json FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=?",tenant,member,no);
                if (!validOriginal(tenant,member,no,(String)row.get("quote_id"),(String)row.get("snapshot_json"),order.snapshot()))
                    throw new IllegalStateException("订单原明细不一致");
            }
            return order;
        } catch (IllegalStateException | NullPointerException invalid) {
            return new OrderView(true,no,"HISTORIC_REVIEW",null,"原订单明细待核实",List.of(),List.of(),null,false,null,
                    System.currentTimeMillis(),null,null,null,null,null,null,false,null);
        }
    }
    OrderView getStrict(long tenant,long member,String orderNo) { return view(tenant,member,orderNo,false); }

    @Transactional(readOnly = true)
    public List<OrderView> list(long tenant, long member, int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("页码不正确");
        var numbers = db.query("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? ORDER BY created_at DESC,order_no DESC LIMIT ? OFFSET ?",
                (rs,n) -> rs.getString(1), tenant, member, pageSize, (long)(page - 1) * pageSize);
        return numbers.stream().map(number -> get(tenant,member,number)).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public OrderView requestCancel(long tenant, long member, String orderNo) {
        OrderView order = view(tenant,member,orderNo,true);
        if (!Set.of("LOCK_PENDING", "LOCK_UNKNOWN", "CANCEL_REQUESTED", "WAIT_PAY", "PAYMENT_CHECK_PENDING", "CANCEL_PENDING_PAYMENT_CHECK").contains(order.state())) return order;
        Boolean sent = db.queryForObject("SELECT send_started FROM cocoflash_purchase_order WHERE order_no=?", Boolean.class, orderNo);
        boolean nativeLedgerExists = supplier.isNative() && !db.queryForList(
                "SELECT source_no FROM cocoflash_jky_sale WHERE source_no=?", orderNo).isEmpty();
        String state = order.paymentDeadline() != null ? "CANCEL_PENDING_PAYMENT_CHECK" :
                Boolean.TRUE.equals(sent) || nativeLedgerExists || (supplier.isNative() && !"LOCK_PENDING".equals(order.state())) ? "CANCEL_REQUESTED" : "CANCELLED";
        db.update("UPDATE cocoflash_purchase_order SET cancel_requested=1,state=?,reason=?,updated_at=? WHERE order_no=? AND tenant_id=? AND member_id=?",
                state, "CANCELLED".equals(state) ? "已取消" : "取消处理中，正在核对原单", LocalDateTime.now(), orderNo, tenant, member);
        return view(tenant,member,orderNo,false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public boolean claimSend(long tenant, long member, String orderNo) {
        OrderView order = view(tenant, member, orderNo, true);
        if (!Set.of("LOCK_PENDING", "LOCK_UNKNOWN").contains(order.state()) || order.paymentDeadline() != null) return false;
        db.update("UPDATE cocoflash_purchase_order SET send_started=1,updated_at=? WHERE order_no=?", LocalDateTime.now(), orderNo);
        return true;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public OrderView confirmCancelledBeforeSale(long tenant, long member, String orderNo) {
        OrderView order = view(tenant,member,orderNo,true);
        if (!"CANCEL_REQUESTED".equals(order.state()) || order.paymentDeadline() != null) return order;
        if (supplier.isNative()) throw new IllegalStateException("原生货源取消证据待核实");
        Integer blocked = db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_sale_barrier WHERE order_no=? AND blocked=1",Integer.class,orderNo);
        Integer sales = db.queryForObject("SELECT COUNT(*) FROM cocoflash_mock_sale WHERE order_no=?",Integer.class,orderNo);
        if (Integer.valueOf(1).equals(blocked) && Integer.valueOf(0).equals(sales))
            db.update("UPDATE cocoflash_purchase_order SET state='CANCELLED',reason='已取消',updated_at=? WHERE order_no=? AND payment_deadline IS NULL",LocalDateTime.now(),orderNo);
        return view(tenant,member,orderNo,false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public OrderView uncertain(long tenant, long member, String orderNo, String reason) {
        OrderView order = view(tenant,member,orderNo,true);
        if (Set.of("LOCK_PENDING", "LOCK_UNKNOWN").contains(order.state()))
            db.update("UPDATE cocoflash_purchase_order SET state='LOCK_UNKNOWN',reason=?,updated_at=? WHERE order_no=?", reason, LocalDateTime.now(), orderNo);
        return view(tenant,member,orderNo,false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public Decision decide(long tenant, long member, String orderNo, SupplierPort.Sale sale) {
        OrderView order = view(tenant,member,orderNo,true);
        if (Set.of("WAIT_PAY", "PAYMENT_CHECK_PENDING", "SHORTAGE", "CANCELLED", "CANCEL_PENDING_PAYMENT_CHECK", "HISTORIC_REVIEW").contains(order.state())
                || order.paymentDeadline() != null) return new Decision("DONE",order);
        if (sale == null || !consistent(order,sale)) return new Decision("UNKNOWN",order);
        boolean cancel = "CANCEL_REQUESTED".equals(order.state());
        if ("UNKNOWN".equals(sale.state())) return new Decision("UNKNOWN",order);
        if ("RELEASED".equals(sale.state())) {
            String state = cancel ? "CANCELLED" : "SHORTAGE";
            db.update("UPDATE cocoflash_purchase_order SET state=?,reason=?,updated_at=? WHERE order_no=? AND payment_deadline IS NULL",
                    state, cancel ? "已取消" : "库存不足，已释放确认锁定的货品", LocalDateTime.now(), orderNo);
            return new Decision("DONE",view(tenant,member,orderNo,false));
        }
        if ("PARTIAL".equals(sale.state()) || cancel || "RELEASE_PENDING".equals(order.state())) {
            var shortages = shortages(sale);
            db.update("UPDATE cocoflash_purchase_order SET state=?,shortages_json=?,reason=?,updated_at=? WHERE order_no=? AND payment_deadline IS NULL",
                    cancel ? "CANCEL_REQUESTED" : "RELEASE_PENDING", write(shortages), "正在释放已确认锁定的货品", LocalDateTime.now(), orderNo);
            return new Decision("RELEASE",view(tenant,member,orderNo,false));
        }
        if (!"LOCKED".equals(sale.state()) || sale.lockedAt() == null) return new Decision("UNKNOWN",order);
        LocalDateTime deadline = sale.lockedAt().plusMinutes(15);
        db.update("UPDATE cocoflash_purchase_order SET state='WAIT_PAY',payment_deadline=?,reason='',updated_at=? WHERE order_no=? AND payment_deadline IS NULL",
                deadline, LocalDateTime.now(), orderNo);
        return new Decision("DONE",view(tenant,member,orderNo,false));
    }

    public boolean consistent(OrderView order, SupplierPort.Sale sale) {
        if (!order.orderNo().equals(sale.orderNo()) || order.lines().size() != sale.lines().size()
                || !Objects.equals(order.snapshot().role(), sale.buyerRole())
                || !Objects.equals(order.snapshot().subjectId(), sale.buyerSubject())
                || order.snapshot().totalFen() == null || !Objects.equals(order.snapshot().totalFen(),sale.amountFen())) return false;
        var expected = new HashMap<Long,OrderLine>();
        for (var line : order.lines()) expected.put(line.skuId(),line);
        var found = new HashSet<Long>();
        for (var line : sale.lines()) {
            var want = expected.get(line.skuId());
            if (want == null || !found.add(line.skuId()) || !Objects.equals(want.erpInstance(),line.erpInstance()) ||
                    !Objects.equals(want.erpSkuId(),line.erpSkuId()) || !Objects.equals(want.lineId(),line.orderLineId()) ||
                    want.boxes()!=line.requestedBoxes() ||
                    want.unitFen() == null || !Objects.equals(want.unitFen(),line.unitFen()) ||
                    line.lockedBoxes()<0 || line.lockedBoxes()>line.requestedBoxes() ||
                    line.releasedBoxes()<0 || line.releasedBoxes()>line.lockedBoxes()) return false;
            if ("LOCKED".equals(sale.state()) && (line.lockedBoxes()!=line.requestedBoxes() || line.releasedBoxes()!=0)) return false;
            if ("RELEASED".equals(sale.state()) && line.releasedBoxes()!=line.lockedBoxes()) return false;
        }
        return found.size()==expected.size();
    }

    private List<Shortage> shortages(SupplierPort.Sale sale) {
        return sale.lines().stream().filter(line -> line.requestedBoxes()>line.lockedBoxes())
                .map(line -> new Shortage(line.skuId(),line.requestedBoxes(),line.lockedBoxes(),line.requestedBoxes()-line.lockedBoxes())).toList();
    }

    public static boolean validOrderNo(String orderNo) {
        return orderNo != null && orderNo.matches("(?:[0-9a-f]{32}|[1-9][0-9]{0,18})");
    }

    private boolean validOriginal(long tenant, long member, String no, String quote, String snapshotJson, CheckoutQuoteService.Snapshot snapshot) {
        if (snapshot==null || snapshot.lines()==null || snapshot.lines().isEmpty() || snapshot.totalFen()==null || snapshot.totalFen()<=0 || snapshot.freightFen()==null || snapshot.freightFen()<0 || !snapshot.canSubmit() || snapshot.missingBoxes()!=0) return false;
        long boxes=0, goods=0;
        try {
            for (var line:snapshot.lines()) { if (line==null || line.skuId()<=0 || line.boxes()<=0 || line.unitFen()==null || line.unitFen()<=0 || line.lineFen()==null || !line.buyable() || line.lineFen()!=Math.multiplyExact((long)line.boxes(),line.unitFen().longValue())) return false; boxes=Math.addExact(boxes,line.boxes()); goods=Math.addExact(goods,line.lineFen()); }
            if (boxes!=snapshot.boxes() || goods!=snapshot.goodsFen() || Math.addExact(goods,snapshot.freightFen())!=snapshot.totalFen()) return false;
            var bindings=db.queryForList("SELECT state,order_no FROM cocoflash_quote_order_binding WHERE tenant_id=? AND member_id=? AND quote_id=?",tenant,member,quote);
            var quotes=db.queryForList("SELECT snapshot_json FROM cocoflash_checkout_quote WHERE tenant_id=? AND member_id=? AND id=?",tenant,member,quote);
            return bindings.size()==1 && "SINGLE".equals(bindings.get(0).get("state")) && no.equals(bindings.get(0).get("order_no")) && quotes.size()==1 && json.readTree(snapshotJson).equals(json.readTree((String)quotes.get(0).get("snapshot_json")));
        } catch (Exception invalid) { return false; }
    }
    private boolean enabledMember(long tenant,long member) {
        var users=db.query("SELECT (status=0 AND deleted=0) AS enabled FROM yshop_user WHERE id=? AND tenant_id=?",(rs,n)->rs.getBoolean(1),member,tenant);
        return users.size()==1 && Boolean.TRUE.equals(users.get(0));
    }

    private boolean isAmbiguous(long tenant, long member, String quoteId) {
        Integer count = db.queryForObject("SELECT COUNT(*) FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND quote_id=?", Integer.class, tenant, member, quoteId);
        if (count != null && count > 1) return true;
        Integer flagged = db.queryForObject("SELECT COUNT(*) FROM cocoflash_quote_order_binding WHERE tenant_id=? AND member_id=? AND quote_id=? AND state='AMBIGUOUS'", Integer.class, tenant, member, quoteId);
        return flagged != null && flagged > 0;
    }

    private OrderView view(long tenant, long member, String orderNo, boolean lock) {
        if (!validOrderNo(orderNo)) throw new IllegalArgumentException("订单不存在");
        var rows = db.queryForList("SELECT order_no,state,payment_deadline,reason,shortages_json,snapshot_json,quote_id,cancel_requested,send_started FROM cocoflash_purchase_order WHERE tenant_id=? AND member_id=? AND order_no=?" + (lock ? " FOR UPDATE" : ""), tenant,member,orderNo);
        if (rows.size()!=1) throw new IllegalArgumentException("订单不存在");
        var row = rows.get(0);
        CheckoutQuoteService.Snapshot snapshot;
        try { snapshot=read((String)row.get("snapshot_json"),CheckoutQuoteService.Snapshot.class); } catch (RuntimeException bad) { if (supplier.isNative()) throw new IllegalStateException("订单原明细不一致",bad); throw bad; }
        var shortage = readList((String)row.get("shortages_json"));
        if (supplier.isNative() && (shortage==null || shortage.stream().anyMatch(x -> x==null || x.skuId()<=0 || x.requestedBoxes()<=0 || x.lockedBoxes()<0 || x.missingBoxes()<=0 || ((long)x.lockedBoxes()+x.missingBoxes()>x.requestedBoxes())))) throw new IllegalStateException("订单缺货资料无法读取");
        if (supplier.isNative() && (snapshot==null || snapshot.lines()==null || snapshot.role()==null)) throw new IllegalStateException("订单原明细不一致");
        if (supplier.isNative() && !validOriginal(tenant,member,orderNo,(String)row.get("quote_id"),(String)row.get("snapshot_json"),snapshot)) throw new IllegalStateException("订单原明细不一致");
        Object value = row.get("payment_deadline");
        LocalDateTime deadline = value == null ? null : value instanceof LocalDateTime time ? time : ((Timestamp) value).toLocalDateTime();
        String originalState = (String)row.get("state");
        String originalReason = (String)row.get("reason");
        boolean ambiguous = isAmbiguous(tenant, member, (String) row.get("quote_id"));
        String state = ambiguous ? "HISTORIC_REVIEW" : originalState;
        boolean canPay = "WAIT_PAY".equals(state) && deadline != null && LocalDateTime.now().isBefore(deadline);
        if (canPay && !"RETAIL".equals(snapshot.role())) {
            var buyer = buyers.effectiveBuyer(tenant, member);
            canPay = Objects.equals(snapshot.role(), buyer.role()) && Objects.equals(snapshot.subjectId(), buyer.subjectId());
        }
        var lines = db.query("SELECT line_id,line_json,sku_id FROM cocoflash_purchase_order_line WHERE order_no=? ORDER BY sku_id", (rs,n) -> {
            CheckoutQuoteService.QuoteLine line;
            try { line=read(rs.getString(2), CheckoutQuoteService.QuoteLine.class); } catch (RuntimeException bad) { if (supplier.isNative()) throw new IllegalStateException("订单原明细不一致",bad); throw bad; }
            if (line==null || rs.getLong(3)!=line.skuId()) throw new IllegalStateException("订单原明细不一致");
            return new OrderLine(rs.getString(1),line.skuId(),line.productId(),line.displayName(),line.values(),
                    line.erpInstance(),line.erpSkuId(),line.boxes(),line.unitFen(),line.lineFen(),line.availableBoxes(),line.buyable(),line.reason());
        }, orderNo);
        if (lines.size() != snapshot.lines().size()) throw new IllegalStateException("订单原明细不完整");
        var expected = new HashMap<Long,CheckoutQuoteService.QuoteLine>();
        for (var line : snapshot.lines()) if (expected.put(line.skuId(),line)!=null) throw new IllegalStateException("订单原明细不一致");
        var seenSkus = new HashSet<Long>(); var seenLines = new HashSet<String>();
        for (var line : lines) {
            if (!seenSkus.add(line.skuId()) || line.lineId()==null || !seenLines.add(line.lineId())) throw new IllegalStateException("订单原明细不一致");
            var actual = new CheckoutQuoteService.QuoteLine(line.skuId(),line.productId(),line.displayName(),line.values(),
                    line.erpInstance(),line.erpSkuId(),line.boxes(),line.unitFen(),line.lineFen(),line.availableBoxes(),line.buyable(),line.reason());
            if (!actual.equals(expected.get(line.skuId()))) throw new IllegalStateException("订单原明细不一致");
        }
        if (supplier.isNative() && ("SHORTAGE".equals(originalState) || !shortage.isEmpty())) {
            var projectedLines=lines.stream().map(l->new JackyunSupplierProjection.Line(l.lineId(),l.erpInstance(),l.erpSkuId(),l.boxes(),l.unitFen(),l.lineFen(),l.skuId())).toList();
            try {
                var proof=new JackyunSupplierProjection(db.getDataSource());
                var expectedShortages=proof.baselineShortages(orderNo,projectedLines,snapshot.totalFen());
                if (expectedShortages==null) expectedShortages=proof.partialShortages(orderNo,projectedLines,snapshot.totalFen());
                if (!shortage.equals(expectedShortages)) throw new IllegalStateException("订单缺货资料无法读取");
            } catch (java.io.IOException bad) { throw new IllegalStateException("订单缺货资料无法读取",bad); }
        }
        OriginalPaymentFacts.Facts payment = supplier.isNative() ? new OriginalPaymentFacts(db).read(orderNo, snapshot.totalFen()) : null;
        var paid = supplier.isNative() ? List.<LocalDateTime>of() : db.query("SELECT paid_at FROM cocoflash_payment_receipt WHERE order_no=?", (rs,n) -> rs.getTimestamp(1).toLocalDateTime(), orderNo);
        Long paidAt = supplier.isNative() ? payment.paidMillis() : paid.isEmpty() ? null : paid.get(0).atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
        long serverNow = java.time.Instant.now().toEpochMilli();
        var refund = supplier.isNative() ? List.<Map<String,Object>>of() : db.queryForList("SELECT state FROM cocoflash_mock_refund WHERE order_no=? AND purpose='CANCEL_FULL'", orderNo);
        String refundState = supplier.isNative() ? payment.refundState() : refund.isEmpty() ? null : (String) refund.get(0).get("state");
        if (supplier.isNative() && !ambiguous && ((Set.of("PAID_PENDING_HANDOFF", "PAID_WAIT_WAREHOUSE", "PAID", "SHIPPED", "COMPLETED").contains(state) && !payment.paid()) || ("REFUNDED".equals(state) && !"SUCCESS".equals(refundState)))) {
            state = "PAYMENT_CHECK_PENDING"; canPay = false;
        }
        String releaseState = null, handoffNo = null;
        JackyunSupplierProjection.Facts nativeFacts = null;
        Long warehouseAcceptedAt = null;
        if (supplier.isNative()) {
            try {
                nativeFacts = new JackyunSupplierProjection(db.getDataSource()).read(orderNo,lines.stream().map(l -> new JackyunSupplierProjection.Line(l.lineId(),l.erpInstance(),l.erpSkuId(),l.boxes(),l.unitFen(),l.lineFen(),l.skuId())).toList(),snapshot.totalFen());
                releaseState = nativeFacts.releaseState(); handoffNo = nativeFacts.warehouseJob();
                if (handoffNo!=null) {
                    var times=db.query("SELECT wms_observed_at FROM cocoflash_jky_sale WHERE source_no=? AND wms_job_no=?", (rs,n) -> rs.getTimestamp(1),orderNo,handoffNo);
                    if (times.size()==1 && times.get(0)!=null && !times.get(0).toLocalDateTime().isAfter(LocalDateTime.now())) warehouseAcceptedAt=times.get(0).toInstant().toEpochMilli();
                    else handoffNo=null;
                }
            } catch (java.io.IOException ignored) { /* unknown remains unknown */ }
        } else {
            var sale = db.queryForList("SELECT state FROM cocoflash_mock_sale WHERE order_no=?", orderNo);
            releaseState = sale.isEmpty() ? null : (String) sale.get(0).get("state");
            var handoff = db.queryForList("SELECT handoff_no,accepted_at FROM cocoflash_mock_handoff WHERE order_no=? AND state='ACCEPTED'", orderNo);
            handoffNo = handoff.isEmpty() ? null : (String) handoff.get(0).get("handoff_no");
            Object accepted = handoff.isEmpty() ? null : handoff.get(0).get("accepted_at");
            LocalDateTime acceptedTime = accepted == null ? null : accepted instanceof LocalDateTime t ? t : ((Timestamp) accepted).toLocalDateTime();
            warehouseAcceptedAt = acceptedTime == null ? null : acceptedTime.atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
        }
        if (supplier.isNative() && "WAIT_PAY".equals(state) && (nativeFacts==null || !"HELD".equals(nativeFacts.saleState()))) { state="PAYMENT_CHECK_PENDING"; canPay=false; }
        if (supplier.isNative() && canPay) {
            boolean cancelled=Boolean.TRUE.equals(row.get("cancel_requested")) || row.get("cancel_requested") instanceof Number n && n.intValue()!=0;
            canPay = !cancelled && enabledMember(tenant,member) && nativeFacts!=null && "HELD".equals(nativeFacts.saleState()) && (!payment.attempted() || payment.unpaid());
            if (canPay) {
                var heldTimes=db.query("SELECT held_observed_at FROM cocoflash_jky_sale WHERE source_no=?",(rs,n)->rs.getTimestamp(1),orderNo);
                canPay=heldTimes.size()==1 && heldTimes.get(0)!=null && deadline.equals(heldTimes.get(0).toLocalDateTime().plusMinutes(15));
            }
            if (canPay && buyers!=null) { var buyer=buyers.effectiveBuyer(tenant,member); canPay=buyer!=null && Objects.equals(snapshot.role(),buyer.role()) && Objects.equals(snapshot.subjectId(),buyer.subjectId()); }
            else if (canPay) canPay=false;
        }
        if (supplier.isNative() && "PAID_WAIT_WAREHOUSE".equals(state) && handoffNo == null) {
            state = "PAID_PENDING_HANDOFF"; canPay = false;
        }
        if (supplier.isNative() && !ambiguous && Set.of("CANCELLED", "REFUNDED").contains(state)) {
            boolean released = "RELEASED".equals(releaseState);
            boolean sent = Boolean.TRUE.equals(row.get("send_started")) || (row.get("send_started") instanceof Number n && n.intValue()!=0);
            boolean noSale = !sent && deadline == null && !payment.attempted() && db.queryForList("SELECT source_no FROM cocoflash_jky_sale WHERE source_no=?", orderNo).isEmpty();
            boolean refundComplete = "SUCCESS".equals(refundState);
            boolean abandoned=false;
            if (deadline==null && !payment.attempted() && (Boolean.TRUE.equals(row.get("cancel_requested")) || row.get("cancel_requested") instanceof Number n && n.intValue()!=0)) {
                try { abandoned=new JackyunSupplierProjection(db.getDataSource()).abandoned(orderNo,lines.stream().map(l -> new JackyunSupplierProjection.Line(l.lineId(),l.erpInstance(),l.erpSkuId(),l.boxes(),l.unitFen(),l.lineFen(),l.skuId())).toList(),snapshot.totalFen()); }
                catch (java.io.IOException ignored) { }
            }
            if (("CANCELLED".equals(state) && !(noSale || abandoned || released && (!payment.attempted() || payment.closedUnpaid() || refundComplete))) || ("REFUNDED".equals(state) && !(refundComplete && released))) {
                state = "CANCEL_REQUESTED"; canPay = false;
            }
        }
        var consent = retailLensConsent(tenant, member, orderNo);
        return new OrderView(true,orderNo,state,deadline,ambiguous ? "历史报价对应多个原订单，请人工核实" : !Objects.equals(state,originalState) ? "原单证据不一致，待核实" : originalReason,shortage,List.copyOf(lines),snapshot,canPay,paidAt,serverNow,refundState,releaseState,handoffNo,warehouseAcceptedAt,originalState,originalReason,Boolean.TRUE.equals(row.get("cancel_requested")) || (row.get("cancel_requested") instanceof Number n && n.intValue() != 0),consent);
    }

    Map<String, Object> retailLensConsent(long tenant, long member, String orderNo) {
        var consentRows = db.queryForList("SELECT quote_id AS quoteId,notice_version AS version,notice_text AS text,accepted_at AS acceptedAt FROM cocoflash_retail_lens_consent WHERE tenant_id=? AND member_id=? AND order_no=?",tenant,member,orderNo);
        return consentRows.isEmpty() ? null : consentRows.get(0);
    }

    private String write(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException("订单资料无法保存",e); }
    }
    private <T> T read(String value, Class<T> type) {
        try { return json.readValue(value,type); } catch (JsonProcessingException e) { throw new IllegalStateException("订单资料无法读取",e); }
    }
    private List<Shortage> readList(String value) {
        try { return json.readValue(value,new TypeReference<List<Shortage>>(){}); } catch (JsonProcessingException | IllegalArgumentException e) { throw new IllegalStateException("订单缺货资料无法读取",e); }
    }
}
