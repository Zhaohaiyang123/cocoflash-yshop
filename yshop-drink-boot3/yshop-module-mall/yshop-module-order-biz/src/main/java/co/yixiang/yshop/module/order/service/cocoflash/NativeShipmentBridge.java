package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.framework.common.enums.UserTypeEnum;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.sql.DataSource;
import java.io.IOException;
import java.time.*;
import java.util.*;

@Service
@Profile("jackyun-test-store & cocoflash-order-mock & cocoflash-jackyun-test")
@ConditionalOnExpression("'${cocoflash.catalog.enabled:false}' == 'true' && '${cocoflash.catalog.source:}' == 'jackyun-test-store' && '${cocoflash.order.mock.enabled:false}' == 'true' && '${cocoflash.order.jackyun-test.enabled:false}' == 'true' && '${cocoflash.order.jackyun-test.isolation-marker:}' == 'CF-ISOLATED-0002' && '${cocoflash.jackyun.writes-enabled:false}' == 'true' && '${cocoflash.shipment.native.enabled:false}' == 'true'")
public class NativeShipmentBridge {
    private final JackyunShipmentFeed feed;
    private final JdbcTemplate db;
    private final long tenant;
    public NativeShipmentBridge(DataSource source, JdbcTemplate db, ObjectMapper json, JackyunTradeService.Transport transport, @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.db=db; this.tenant=tenant;
        Clock clock=Clock.system(ZoneId.of("Asia/Shanghai"));
        var authority=new ShipmentAuthority(json,clock);
        JackyunTradeService.Transport safe=new JackyunTradeService.Transport() {
            public JsonNode call(String method,ObjectNode body) throws IOException {
                if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IOException("TRANSACTION_ACTIVE");
                if(!Set.of("oms.trade.package.querylist","wms.order.query-info","wms.order.packlist").contains(method)) throw new IOException("READ_REJECTED");
                JsonNode response=transport.call(method,body);
                co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunGateway.validateReadStatus(response);
                return response;
            }
            public JsonNode authorizedCall(String method,ObjectNode body,String original,String trade) throws IOException { throw new IOException("READ_ONLY"); }
        };
        this.feed=new JackyunShipmentFeed(source,safe,authority::matches,this::staffAllowed,clock);
    }
    private boolean staffAllowed(long t,long actor) {
        var user=SecurityFrameworkUtils.getLoginUser();
        var request=co.yixiang.yshop.framework.web.core.util.WebFrameworkUtils.getRequest();
        String requested=request==null?null:request.getHeader("tenant-id");
        if(t!=tenant || requested!=null && !requested.equals(Long.toString(tenant)) || user==null || user.getId()==null || user.getId()!=actor || !UserTypeEnum.ADMIN.getValue().equals(user.getUserType()) || user.getTenantId()!=null && user.getTenantId().longValue()!=tenant) return false;
        Integer n=db.queryForObject("SELECT COUNT(*) FROM system_users WHERE id=? AND tenant_id=? AND status=0 AND deleted=0",Integer.class,actor,tenant);
        return Integer.valueOf(1).equals(n);
    }
    private long staff() { var user=SecurityFrameworkUtils.getLoginUser(); if(user==null || user.getId()==null || !staffAllowed(tenant,user.getId())) throw new AccessDeniedException("员工身份不可用"); return user.getId(); }
    private static void outside() { if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("物流暂不可查，请稍后重试"); }
    private interface Read<T> { T run() throws IOException; }
    private static <T> T read(Read<T> call) { try { return call.run(); } catch(IOException | IllegalArgumentException e) { throw new IllegalArgumentException("物流资料待核实，请稍后重试"); } }
    private static ShipmentReadback.Result refresh(Read<ShipmentReadback.Result> latest,Read<ShipmentReadback.Result> cached) throws IOException {
        try { return latest.run(); }
        catch(IOException failure) {
            if(!"TRACKING_CONFLICT".equals(failure.getMessage())) throw failure;
            // The book retained only this original's earlier proof. Resolve it again under the full authority gate.
            var view=cached.run();
            String reason="本次运单资料有冲突，待核实";
            if(view.incompleteReason()!=null && !view.incompleteReason().isBlank()) reason += "；"+view.incompleteReason();
            return new ShipmentReadback.Result(view.orderNo(),view.state(),view.orderedBoxes(),view.shippedBoxes(),view.outstandingBoxes(),view.packages(),reason);
        }
    }
    public ShipmentReadback.Result member(long tenant,long member,String no) { outside(); if(tenant!=this.tenant) throw new AccessDeniedException("会员身份不可用"); return read(()->refresh(()->feed.refreshMember(tenant,member,no),()->feed.cachedMember(tenant,member,no))); }
    Optional<ShipmentReadback.Result> memberCached(long tenant,long member,String no) {
        if(tenant!=this.tenant) throw new AccessDeniedException("会员身份不可用");
        return db.execute((ConnectionCallback<Optional<ShipmentReadback.Result>>) connection -> {
            try { return Optional.of(feed.cachedMember(connection,tenant,member,no)); }
            catch(IOException unavailable) { return Optional.empty(); }
        });
    }
    public ShipmentReadback.Result staffCached(long tenant,String no) { long actor=staff(); return read(()->feed.cachedStaff(tenant,actor,no)); }
    public ShipmentReadback.Result staffRefresh(long tenant,String no) { outside(); long actor=staff(); return read(()->refresh(()->feed.refreshStaff(tenant,actor,no),()->feed.cachedStaff(tenant,actor,no))); }
    public Optional<ShipmentReadback.Result> tracking(long tenant,String value) { long actor=staff(); return read(()->feed.staffTracking(tenant,actor,value)); }
    public int refreshDue(int limit) {
        outside();
        int completed=0;
        for(String no:read(()->feed.due(tenant,limit))) {
            var owners=db.query("SELECT member_id FROM cocoflash_purchase_order WHERE tenant_id=? AND order_no=?",(r,n)->r.getLong(1),tenant,no);
            if(owners.size()!=1) continue;
            try { feed.refreshMember(tenant,owners.get(0),no); completed++; } catch(IOException | IllegalArgumentException ignored) { }
        }
        return completed;
    }
    public ShipmentReadback.TracePage trace(long tenant,String lot,String cursor,int limit) { long actor=staff(); return read(()->feed.staffTrace(tenant,actor,lot,cursor,limit)); }
}
