package co.yixiang.yshop.module.order.service.cocoflash;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** Local shop-bound desk. The independently queried mock ledgers remain the authorities. */
@Service
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class TransactionDeskService {
    public record Merchant(String state,String transactionId,Long amountFen,String currency,Object paidAt) {}
    public record OrderView(String orderNo,String state,String role,Long totalFen,Object paymentDeadline,
                            List<PurchaseOrderStore.OrderLine> lines,SupplierPort.Sale supplier,String supplierRead,String supplierIdStatus,
                            Merchant merchant,String merchantRead,List<Map<String,Object>> refunds,String refundRead,String warehouseJob,
                            ShipmentReadback.Result shipment,String originalRead,String originalReadReason,Map<String,Object> retailLensConsent) {}
    public record Page(int page,int pageSize,long total,List<OrderView> items) {}
    private final JdbcTemplate db; private final PurchaseOrderStore orders; private final SupplierPort supplier;
    private final ShipmentReadback shipments;private final ObjectMapper json;private final String faultFile;
    private NativeShipmentBridge nativeShipments;
    private OrdinaryAfterSaleService afterSales;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setAfterSales(OrdinaryAfterSaleService service) { this.afterSales=service; }
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setNativeShipments(NativeShipmentBridge bridge) { this.nativeShipments=bridge; }
    public TransactionDeskService(JdbcTemplate db,PurchaseOrderStore orders,SupplierPort supplier,ShipmentReadback shipments,ObjectMapper json,@Value("${cocoflash.payment.mock.fault-file:}") String faultFile) {
        this.db=db;this.orders=orders;this.supplier=supplier;this.shipments=shipments;this.json=json;this.faultFile=faultFile;
    }
    public List<OrderView> search(long tenant,String kind,String value) {
        if (kind==null || value==null || value.isBlank() || value.length()>128 || !value.equals(value.trim())) throw new IllegalArgumentException("查询号码不正确");
        if (("SUPPLIER".equals(kind) || "TRACKING".equals(kind)) && "READ_UNAVAILABLE".equals(supplier.fault())) throw new IllegalArgumentException("供货方资料暂不可查，请稍后按原号补查");
        if ("TRANSACTION".equals(kind) && "PAYMENT_READ_UNAVAILABLE".equals(merchantFault())) throw new IllegalArgumentException("商户流水暂不可查，请稍后按原号补查");
        if (supplier.isNative() && "TRACKING".equals(kind)) {
            if(nativeShipments==null) throw new IllegalArgumentException("物流资料待核实，请稍后重试");
            var shipment=nativeShipments.tracking(tenant,value);
            if(shipment.isEmpty() || shipment.get().packages().stream().noneMatch(p->value.equals(p.trackingNo()))) return List.of();
            return List.of(read(tenant,shipment.get().orderNo()));
        }
        String sql=switch(kind) {
            case "MALL" -> "SELECT o.order_no FROM cocoflash_purchase_order o WHERE o.tenant_id=? AND o.order_no=?";
            case "SUPPLIER" -> supplier.isNative() ? "SELECT o.order_no FROM cocoflash_purchase_order o JOIN cocoflash_jky_sale i ON i.source_no=o.order_no WHERE o.tenant_id=? AND i.trade_no=?" : "SELECT o.order_no FROM cocoflash_purchase_order o JOIN cocoflash_mock_sale_identity i ON i.order_no=o.order_no WHERE o.tenant_id=? AND i.supplier_sale_id=?";
            case "TRANSACTION" -> "SELECT o.order_no FROM cocoflash_purchase_order o JOIN cocoflash_mock_wechat_trade t ON t.order_no=o.order_no WHERE o.tenant_id=? AND t.transaction_id=? AND t.state='SUCCESS'";
            case "TRACKING" -> "SELECT DISTINCT o.order_no FROM cocoflash_purchase_order o JOIN cocoflash_mock_parcel p ON p.order_no=o.order_no JOIN cocoflash_mock_shipment_job j ON j.order_no=o.order_no AND j.handoff_no=p.handoff_no WHERE o.tenant_id=? AND p.tracking_no=? AND p.dispatched_at IS NOT NULL";
            default -> throw new IllegalArgumentException("查询号码类型不正确");
        };
        var numbers=db.query(sql+" ORDER BY o.order_no LIMIT 101",(rs,n)->rs.getString(1),tenant,value);
        if (numbers.size()>100) throw new IllegalArgumentException("查询结果过多，请核实号码");
        var result=new ArrayList<OrderView>();
        for (String no:numbers) {
            var view=read(tenant,no);
            if (supplier.isNative() && "MALL".equals(kind) && !value.equals(view.orderNo())) continue;
            if (supplier.isNative() && "TRANSACTION".equals(kind) && (view.merchant()==null || !"SUCCESS".equals(view.merchant().state()) || !value.equals(view.merchant().transactionId()))) continue;
            if (supplier.isNative() && "SUPPLIER".equals(kind) && (view.supplier()==null || !value.equals(view.supplier().supplierSaleId()))) continue;
            if ("TRACKING".equals(kind) && view.shipment()!=null && view.shipment().packages().stream().noneMatch(p->value.equals(p.trackingNo()))) continue;
            result.add(view);
        }
        return List.copyOf(result);
    }
    public Page page(long tenant,int page,int pageSize) {
        if(page<1 || pageSize<1 || pageSize>50) throw new IllegalArgumentException("页码不正确");
        Long total=db.queryForObject("SELECT COUNT(*) FROM cocoflash_purchase_order WHERE tenant_id=?",Long.class,tenant);
        var numbers=db.query("SELECT order_no FROM cocoflash_purchase_order WHERE tenant_id=? ORDER BY created_at DESC,order_no DESC LIMIT ? OFFSET ?",(rs,n)->rs.getString(1),tenant,pageSize,(long)(page-1)*pageSize);
        return new Page(page,pageSize,total,numbers.stream().map(n->read(tenant,n)).toList());
    }
    public OrderView read(long tenant,String no) {
        var owners=db.query("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",(rs,n)->rs.getLong(1),tenant,no);
        if(owners.size()!=1) throw new IllegalArgumentException("订单不存在");
        PurchaseOrderStore.OrderView order=null;
        try { order=orders.getStrict(tenant,owners.get(0),no); }
        catch (IllegalStateException e) {
            if (!"订单原明细不完整".equals(e.getMessage()) && !"订单原明细不一致".equals(e.getMessage()) && !"订单缺货资料无法读取".equals(e.getMessage())) throw e;
        }
        String state,role,originalRead,originalReadReason; Long totalFen; Object deadline;
        List<PurchaseOrderStore.OrderLine> lines;
        ShipmentReadback.Result shipment;
        if (order!=null) {
            state=order.state();role=order.snapshot().role();totalFen=order.snapshot().totalFen();deadline=order.paymentDeadline();
            lines=order.lines();
            if(supplier.isNative() && nativeShipments!=null) {
                try { shipment=nativeShipments.staffCached(tenant,no); }
                catch(IllegalArgumentException unavailable) { shipment=shipments.staff(tenant,no); }
            } else shipment=shipments.staff(tenant,no);
            originalRead="COMPLETE";originalReadReason=null;
        } else {
            // This is a read-only view of persisted facts. Do not reconstruct the missing lines.
            var stored=db.queryForMap("SELECT state,payment_deadline,snapshot_json FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",tenant,no);
            CheckoutQuoteService.Snapshot snapshot;
            try { snapshot=json.readValue((String)stored.get("snapshot_json"),CheckoutQuoteService.Snapshot.class); }
            catch (Exception e) { if (!supplier.isNative()) throw new IllegalStateException("原订单快照待核实",e); snapshot=null; }
            state=supplier.isNative() ? "HISTORIC_REVIEW" : (String)stored.get("state");role=snapshot==null?null:snapshot.role();totalFen=snapshot==null?null:snapshot.totalFen();deadline=stored.get("payment_deadline");
            lines=List.of();
            shipment=null;originalRead="INCOMPLETE_LINES";originalReadReason="原订单明细不完整，待核实";
        }
        SupplierPort.Sale sale=null;String source="UNKNOWN";
        JackyunSupplierProjection.Facts nativeFacts=null;
        if (supplier.isNative() && order!=null) {
            try {
                nativeFacts=new JackyunSupplierProjection(db.getDataSource()).read(no,lines.stream().map(l -> new JackyunSupplierProjection.Line(l.lineId(),l.erpInstance(),l.erpSkuId(),l.boxes(),l.unitFen(),l.lineFen(),l.skuId())).toList(),totalFen);
                if (nativeFacts.saleId()!=null) { sale=new SupplierPort.Sale(no,nativeFacts.saleId(),nativeFacts.saleState(),null,null,null,null,List.of()); source="READ"; }
            } catch (java.io.IOException ignored) { }
        } else if (!supplier.isNative()) {
            try { sale=supplier.read(no);source=sale==null?"NOT_FOUND":"READ"; } catch(RuntimeException ignored) { }
        }
        String fault=merchantFault();boolean paymentKnown=!"PAYMENT_READ_UNAVAILABLE".equals(fault),refundKnown=paymentKnown && !"REFUND_UNAVAILABLE".equals(fault);
        OriginalPaymentFacts.Facts payment = supplier.isNative() && paymentKnown ? new OriginalPaymentFacts(db).read(no,order == null ? null : totalFen) : null;
        var trades=paymentKnown && !supplier.isNative()?db.query("SELECT state,transaction_id,amount_fen,currency,paid_at FROM cocoflash_mock_wechat_trade WHERE order_no=?",(rs,n)->new Merchant(rs.getString(1),rs.getString(2),rs.getObject(3,Long.class),rs.getString(4),rs.getObject(5)),no):List.<Merchant>of();
        Merchant merchant = trades.isEmpty() ? null : trades.get(0);
        if (payment != null && payment.trade() != null) {
            var t=payment.trade();
            merchant=new Merchant(payment.paid() ? "SUCCESS" : payment.closedUnpaid() ? "CLOSED" : payment.unpaid() ? "UNPAID" : "UNKNOWN",t.transaction(),t.amount(),t.currency(),payment.paid() ? t.paid() : null);
        }
        List<Map<String,Object>> refunds=refundKnown ? (supplier.isNative() ? payment.refunds() : db.queryForList("SELECT refund_no AS refundNo,purpose,amount_fen AS amountFen,state,completed_at AS completedAt FROM cocoflash_mock_refund WHERE order_no=? ORDER BY completed_at,refund_no",no)) : null;
        boolean refundPartial=supplier.isNative() && refundKnown && afterSales==null;
        if (supplier.isNative() && refundKnown && order!=null && afterSales!=null) {
            var combined=new ArrayList<>(refunds);
            try {
                for (var item:afterSales.list(tenant,owners.get(0),no)) {
                    var summary=OrdinaryRefundSummary.project(no,item);
                    if (summary!=null) combined.add(summary);
                    else if (item==null || !Objects.equals(no,item.get("orderNo")) || (item.get("state") instanceof String stateName && stateName.startsWith("REFUND"))) refundPartial=true;
                }
            } catch (RuntimeException unavailable) {
                // A damaged case must not hide a valid cancellation or another case.
                refundPartial=true;
                try {
                    var ids=db.query("SELECT after_sale_no FROM cocoflash_after_sale WHERE tenant_id=? AND member_id=? AND order_no=? ORDER BY created_at DESC",(rs,n)->rs.getString(1),tenant,owners.get(0),no);
                    combined=new ArrayList<>(refunds);
                    for (var id:ids) {
                        try {
                            var item=afterSales.detail(tenant,owners.get(0),id);
                            if (!Objects.equals(id,item.get("afterSaleNo"))) continue;
                            var summary=OrdinaryRefundSummary.project(no,item);
                            if (summary!=null) combined.add(summary);
                        } catch (RuntimeException invalid) { /* Keep other verified rows. */ }
                    }
                } catch (RuntimeException invalid) { /* Keep the cancellation summary. */ }
            }
            refunds=List.copyOf(combined);
        }
        String warehouseJob=null;
        if (supplier.isNative()) {
            warehouseJob=nativeFacts == null ? null : nativeFacts.warehouseJob();
        } else {
            var jobs=db.query("SELECT handoff_no FROM cocoflash_mock_handoff WHERE order_no=? AND state='ACCEPTED'",(rs,n)->rs.getString(1),no);
            warehouseJob=jobs.isEmpty()?null:jobs.get(0);
        }
        String supplierIdStatus="UNKNOWN".equals(source)?"UNKNOWN":sale==null?"NOT_FOUND":sale.supplierSaleId()==null?"UNAVAILABLE":"KNOWN";
        return new OrderView(no,state,role,totalFen,deadline,lines,sale,source,supplierIdStatus,merchant,paymentKnown && !(supplier.isNative() && payment.attempted() && payment.trade()==null)?"READ":"UNKNOWN",refunds,refundKnown?(refundPartial?"PARTIAL":"READ"):"UNKNOWN",warehouseJob,shipment,originalRead,originalReadReason,
                order == null ? orders.retailLensConsent(tenant, owners.get(0), no) : order.retailLensConsent());
    }
    private String merchantFault() {
        if(faultFile.isBlank()) return "OK";
        try{String value=Files.readString(Path.of(faultFile)).trim();return Set.of("OK","PAYMENT_READ_UNAVAILABLE","HANDOFF_UNAVAILABLE","REFUND_UNAVAILABLE","AFTER_MERCHANT_COMMIT","AFTER_RECEIPT_COMMIT").contains(value)?value:"PAYMENT_READ_UNAVAILABLE";}catch(Exception e){return "PAYMENT_READ_UNAVAILABLE";}
    }

}
