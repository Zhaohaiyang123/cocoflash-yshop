package co.yixiang.yshop.module.order.controller.admin.cocoflash;
import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.ShipmentReadback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;
@RestController
@RequestMapping("/order/cocoflash")
@Profile("cocoflash-order-mock")
@ConditionalOnProperty(name={"cocoflash.order.mock.enabled","cocoflash.catalog.enabled"},havingValue="true")
public class ShipmentAdminController {
    private final ShipmentReadback shipments;
    private final long tenant;
    private co.yixiang.yshop.module.order.service.cocoflash.NativeShipmentBridge nativeShipments;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setNativeShipments(co.yixiang.yshop.module.order.service.cocoflash.NativeShipmentBridge bridge) { this.nativeShipments=bridge; }
    private final org.springframework.jdbc.core.JdbcTemplate db;
    public ShipmentAdminController(ShipmentReadback shipments, org.springframework.jdbc.core.JdbcTemplate db, @Value("${cocoflash.catalog.tenant-id}") long tenant) { this.shipments=shipments; this.db=db; this.tenant=tenant; }
    public record Trace(String orderNo, String lot, java.util.List<ShipmentReadback.Parcel> packages, String incompleteReason) {}
    @GetMapping("/shipment/trace") @PreAuthorize("@ss.hasPermission('order:store-order:query')")
    public CommonResult<?> trace(@RequestParam(required=false) String orderNo, @RequestParam String lot,
                                  @RequestParam(required=false) String cursor, @RequestParam(defaultValue="20") int pageSize) {
        if (lot == null || lot.isBlank() || lot.length()>128) return CommonResult.error(400,"批号不正确");
        checkStaff();
        if (orderNo==null || orderNo.isBlank()) {
            try { return success(nativeShipments==null ? shipments.trace(tenant,lot,cursor,pageSize) : nativeShipments.trace(tenant,lot,cursor,pageSize)); }
            catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
        }
        CommonResult<ShipmentReadback.Result> result;
        try { result=success(nativeShipments==null ? shipments.staff(tenant,orderNo) : nativeShipments.staffCached(tenant,orderNo)); }
        catch(IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
        if (result.getCode()!=0) return CommonResult.error(result.getCode(),result.getMsg());
        var view=result.getData();
        var matched=view.packages().stream().map(p->new ShipmentReadback.Parcel(p.parcelId(),p.carrier(),p.trackingNo(),p.dispatchedAt(),p.pickedUpAt(),p.signedAt(),p.lines().stream().filter(l->lot.equals(l.lot())).toList())).filter(p->!p.lines().isEmpty()).toList();
        return success(new Trace(orderNo,lot,matched,view.incompleteReason()));
    }
    @GetMapping("/shipment") @PreAuthorize("@ss.hasPermission('order:store-order:query')")
    public CommonResult<ShipmentReadback.Result> shipment(@RequestParam String orderNo) {
        checkStaff();
        try { return success(nativeShipments==null ? shipments.staff(tenant,orderNo) : nativeShipments.staffRefresh(tenant,orderNo)); }
        catch (IllegalArgumentException e) { return CommonResult.error(400,e.getMessage()); }
    }
    private void checkStaff() {
        var user=SecurityFrameworkUtils.getLoginUser();
        var request=co.yixiang.yshop.framework.web.core.util.WebFrameworkUtils.getRequest();
        String requestedTenant=request==null?null:request.getHeader("tenant-id");
        if (requestedTenant!=null && !requestedTenant.equals(Long.toString(tenant))) throw new AccessDeniedException("员工身份不可用");
        if (user==null || user.getId()==null || !UserTypeEnum.ADMIN.getValue().equals(user.getUserType()) || (user.getTenantId()!=null && user.getTenantId()!=tenant)) throw new AccessDeniedException("员工身份不可用");
        Integer count=db.queryForObject("SELECT COUNT(*) FROM system_users WHERE id=? AND tenant_id=? AND status=0 AND deleted=0",Integer.class,user.getId(),tenant);
        if (!Integer.valueOf(1).equals(count)) throw new AccessDeniedException("员工身份不可用");
    }
}
