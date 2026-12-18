import co.yixiang.yshop.module.order.service.cocoflash.JackyunSupplierProjection;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunOrderLedger.Snapshot;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient.Result;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient.State;

public class ProjectionCheck {
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static Snapshot snapshot(String phase, State state, String id, String job) {
        return new Snapshot(null,null,new Result(state,"N1",id,""),phase,"N1","I1",null,job);
    }
    public static void main(String[] args) {
        var good=JackyunSupplierProjection.project(snapshot("WAREHOUSE_CONFIRMED",State.WAREHOUSE_CONFIRMED,"I1","W1"));
        check("W1".equals(good.warehouseJob()) && "N1".equals(good.saleId()),"confirmed job and sale");
        check(JackyunSupplierProjection.project(snapshot("SUBMITTED",State.WAREHOUSE_CONFIRMED,"I1","W1")).warehouseJob()==null,"conflicting phase must not show handoff");
        check(JackyunSupplierProjection.project(snapshot("WAREHOUSE_CONFIRMED",State.WAREHOUSE_CONFIRMED,"I2","W1")).saleId()==null,"conflicting identity must remain unknown");
        check(JackyunSupplierProjection.project(snapshot("WAREHOUSE_CONFIRMED",State.WAREHOUSE_CONFIRMED,"I1",null)).warehouseJob()==null,"missing job must remain unknown");
        check("RELEASED".equals(JackyunSupplierProjection.project(snapshot("RELEASED",State.RELEASED,"I1",null)).releaseState()),"release evidence");
        check(JackyunSupplierProjection.project(snapshot("RECONCILE",State.RELEASED,"I1",null)).releaseState()==null,"conflicting release phase");
    }
}
