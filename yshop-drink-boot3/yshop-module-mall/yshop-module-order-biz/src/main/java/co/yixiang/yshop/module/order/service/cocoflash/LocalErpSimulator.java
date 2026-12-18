package co.yixiang.yshop.module.order.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.PostConstruct;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** A separate durable supplier ledger for explicit synthetic local evaluation only. */
@Service
@Profile("cocoflash-order-mock & !jackyun-test-store")
@ConditionalOnProperty(name = {"cocoflash.order.mock.enabled", "cocoflash.catalog.enabled"}, havingValue = "true")
@ConditionalOnExpression("'${cocoflash.catalog.source:}' == 'synthetic'")
public class LocalErpSimulator implements SupplierPort {
    @Override public Kind kind() { return Kind.SYNTHETIC; }
    public record SeedLine(String erpInstance, String erpSkuId, long availableBoxes) {}
    public record Seed(List<SeedLine> items) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final String source;
    private final String fixtureFile;
    private final String faultFile;

    public LocalErpSimulator(JdbcTemplate db, ObjectMapper json,
                             @Value("${cocoflash.catalog.source:}") String source,
                             @Value("${cocoflash.order.mock.fixture-file:}") String fixtureFile,
                             @Value("${cocoflash.order.mock.fault-file:}") String faultFile) {
        this.db = db;
        this.json = json;
        this.source = source;
        this.fixtureFile = fixtureFile;
        this.faultFile = faultFile;
    }

    @PostConstruct
    public void initialize() throws Exception {
        if (!"synthetic".equals(source)) throw new IllegalStateException("Local order simulation requires the synthetic source");
        if (fixtureFile.isBlank()) return;
        Seed seed = json.readValue(Files.readAllBytes(Path.of(fixtureFile)), Seed.class);
        if (seed.items() == null) throw new IllegalArgumentException("Invalid local stock fixture");
        for (SeedLine line : seed.items()) {
            if (line.erpInstance() == null || line.erpInstance().isBlank() || line.erpSkuId() == null || line.erpSkuId().isBlank()
                    || line.availableBoxes() < 0) throw new IllegalArgumentException("Invalid local stock fixture line");
            db.update("INSERT IGNORE INTO cocoflash_mock_inventory (erp_instance,erp_sku_id,available_boxes) VALUES (?,?,?)",
                    line.erpInstance(), line.erpSkuId(), line.availableBoxes());
        }
    }

    public String fault() {
        if (faultFile.isBlank()) return "OK";
        try {
            String value = Files.readString(Path.of(faultFile)).trim();
            return List.of("OK", "LOSE_RESPONSE", "READ_UNAVAILABLE", "HOLD_CREATE").contains(value) ? value : "READ_UNAVAILABLE";
        } catch (Exception e) { return "READ_UNAVAILABLE"; }
    }

    /** A local fixture can delay the simulated response to exercise cancellation races. */
    public void awaitCreateGate() {
        long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while ("HOLD_CREATE".equals(fault()) && System.nanoTime() < until) {
            try { Thread.sleep(50); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("模拟货源暂停"); }
        }
        if ("HOLD_CREATE".equals(fault())) throw new IllegalStateException("模拟货源暂停");
    }

    @Transactional(readOnly = true)
    public Sale read(String orderNo) {
        if ("READ_UNAVAILABLE".equals(fault())) throw new IllegalStateException("模拟货源查询暂不可用");
        return readStored(orderNo);
    }

    /** Atomically reject later creates if the source proves no original sale exists. */
    @Transactional(rollbackFor = Exception.class)
    public CancellationBarrier blockOrRead(String orderNo) {
        if ("READ_UNAVAILABLE".equals(fault())) throw new IllegalStateException("模拟货源查询暂不可用");
        db.update("INSERT IGNORE INTO cocoflash_mock_sale_barrier(order_no,blocked) VALUES (?,0)",orderNo);
        db.queryForList("SELECT order_no FROM cocoflash_mock_sale_barrier WHERE order_no=? FOR UPDATE",orderNo);
        if ("READ_UNAVAILABLE".equals(fault())) throw new IllegalStateException("模拟货源查询暂不可用");
        Sale existing = readStored(orderNo);
        if (existing != null) return new CancellationBarrier(false,existing);
        db.update("UPDATE cocoflash_mock_sale_barrier SET blocked=1 WHERE order_no=?",orderNo);
        return new CancellationBarrier(true,null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Sale createOrRead(String orderNo, CheckoutQuoteService.Snapshot snapshot, List<PurchaseOrderStore.OrderLine> orderLines) {
        db.update("INSERT IGNORE INTO cocoflash_mock_sale_barrier(order_no,blocked) VALUES (?,0)",orderNo);
        Boolean blocked = db.queryForObject("SELECT blocked FROM cocoflash_mock_sale_barrier WHERE order_no=? FOR UPDATE",Boolean.class,orderNo);
        if (Boolean.TRUE.equals(blocked)) return null;
        int inserted = db.update("INSERT IGNORE INTO cocoflash_mock_sale(order_no,state,buyer_role,buyer_subject,amount_fen,created_at) VALUES (?,'NEW',?,?,?,?)", orderNo, snapshot.role(), snapshot.subjectId(), snapshot.totalFen(), LocalDateTime.now());
        db.queryForList("SELECT order_no FROM cocoflash_mock_sale WHERE order_no=? FOR UPDATE", orderNo);
        if (inserted == 0) return readStored(orderNo);
        db.update("INSERT INTO cocoflash_mock_sale_identity(order_no,supplier_sale_id) VALUES (?,?)",
                orderNo, "SIM-" + java.util.UUID.randomUUID());
        boolean complete = true;
        boolean known = true;
        for (var item : orderLines) {
            var rows = db.query("SELECT available_boxes FROM cocoflash_mock_inventory WHERE erp_instance=? AND erp_sku_id=? FOR UPDATE",
                    (rs, n) -> rs.getLong(1), item.erpInstance(), item.erpSkuId());
            int locked = 0;
            if (rows.isEmpty()) {
                known = false;
            } else {
                locked = (int) Math.min((long) item.boxes(), rows.get(0));
                db.update("UPDATE cocoflash_mock_inventory SET available_boxes=available_boxes-? WHERE erp_instance=? AND erp_sku_id=?",
                        locked, item.erpInstance(), item.erpSkuId());
                if (locked != item.boxes()) complete = false;
            }
            db.update("INSERT INTO cocoflash_mock_sale_line(order_no,sku_id,order_line_id,erp_instance,erp_sku_id,requested_boxes,unit_fen,locked_boxes,released_boxes) VALUES (?,?,?,?,?,?,?,?,0)",
                    orderNo, item.skuId(), item.lineId(), item.erpInstance(), item.erpSkuId(), item.boxes(), item.unitFen(), locked);
        }
        String state = !known ? "UNKNOWN" : complete ? "LOCKED" : "PARTIAL";
        LocalDateTime lockedAt = "LOCKED".equals(state) ? LocalDateTime.now() : null;
        db.update("UPDATE cocoflash_mock_sale SET state=?,locked_at=? WHERE order_no=?", state, lockedAt, orderNo);
        return readStored(orderNo);
    }

    @Transactional(rollbackFor = Exception.class)
    public Sale release(String orderNo) {
        var found = db.queryForList("SELECT order_no FROM cocoflash_mock_sale WHERE order_no=? FOR UPDATE", orderNo);
        if (found.size() != 1) throw new IllegalStateException("模拟原单尚未查到");
        Sale sale = readStored(orderNo);
        if ("RELEASED".equals(sale.state())) return sale;
        for (Line line : sale.lines()) {
            int remainder = line.lockedBoxes() - line.releasedBoxes();
            if (remainder < 0) throw new IllegalStateException("模拟原单锁货状态不一致");
            if (remainder == 0) continue;
            int updated = db.update("UPDATE cocoflash_mock_inventory SET available_boxes=available_boxes+? WHERE erp_instance=? AND erp_sku_id=?",
                    remainder, line.erpInstance(), line.erpSkuId());
            if (updated != 1) throw new IllegalStateException("模拟货源库存记录不完整");
            db.update("UPDATE cocoflash_mock_sale_line SET released_boxes=locked_boxes WHERE order_no=? AND sku_id=?", orderNo, line.skuId());
        }
        db.update("UPDATE cocoflash_mock_sale SET state='RELEASED' WHERE order_no=?", orderNo);
        return readStored(orderNo);
    }

    private Sale readStored(String orderNo) {
        var rows = db.query("SELECT s.state,s.buyer_role,s.buyer_subject,s.amount_fen,s.locked_at,i.supplier_sale_id FROM cocoflash_mock_sale s LEFT JOIN cocoflash_mock_sale_identity i ON i.order_no=s.order_no WHERE s.order_no=?", (rs,n) -> {
            Timestamp t = rs.getTimestamp(5);
            return new Sale(orderNo,rs.getString(6),rs.getString(1),rs.getString(2),rs.getString(3),rs.getObject(4, Long.class),t == null ? null : t.toLocalDateTime(),List.of());
        }, orderNo);
        if (rows.isEmpty()) return null;
        var lines = db.query("SELECT sku_id,order_line_id,CONVERT(erp_instance USING utf8mb4),CONVERT(erp_sku_id USING utf8mb4),requested_boxes,unit_fen,locked_boxes,released_boxes FROM cocoflash_mock_sale_line WHERE order_no=? ORDER BY sku_id",
                (rs,n) -> new Line(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5),rs.getObject(6, Integer.class),rs.getInt(7),rs.getInt(8)), orderNo);
        var row = rows.get(0);
        return new Sale(orderNo,row.supplierSaleId(),row.state(),row.buyerRole(),row.buyerSubject(),row.amountFen(),row.lockedAt(),List.copyOf(lines));
    }
}
