package co.yixiang.yshop.module.order.service.cocoflash;

import java.io.IOException;
import java.lang.reflect.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline controls for the exact error boundary; HTTP authority is checked separately. */
public class ConflictFallbackTest {
    interface Action { ShipmentReadback.Result get() throws IOException; }
    static Object read(Class<?> type,Action action) {
        return Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)->action.get());
    }
    static ShipmentReadback.Result run(Action latest,Action cached) throws Throwable {
        Class<?> type=Class.forName(NativeShipmentBridge.class.getName()+"$Read");
        Method method=NativeShipmentBridge.class.getDeclaredMethod("refresh",type,type);
        method.setAccessible(true);
        try { return (ShipmentReadback.Result)method.invoke(null,read(type,latest),read(type,cached)); }
        catch(InvocationTargetException e) { throw e.getCause(); }
    }
    static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Throwable {
        var old=new ShipmentReadback.Result("123","SHIPPED",3,3,0,List.of(),"物流资料不一致");
        var fresh=new ShipmentReadback.Result("123","SHIPPED",3,3,0,List.of(),null);
        var calls=new AtomicInteger();
        check(run(()->fresh,()->{calls.incrementAndGet();return old;})==fresh && calls.get()==0,"success must not use cache");
        var retained=run(()->{throw new IOException("TRACKING_CONFLICT");},()->{calls.incrementAndGet();return old;});
        check(retained.orderNo().equals(old.orderNo()) && retained.packages().equals(old.packages()) && retained.incompleteReason().contains("冲突") && retained.incompleteReason().contains(old.incompleteReason()) && calls.get()==1,"exact collision uses current cached original and labels conflict");
        for(String error:List.of("LEDGER_WMS_WITNESS_MISSING","SHIPMENT_ORIGINAL_MISSING","TRACKING_CONFLICT_EXTRA")) {
            try { run(()->{throw new IOException(error);},()->{calls.incrementAndGet();return old;}); throw new AssertionError("unexpected fallback "+error); }
            catch(IOException expected) { check(error.equals(expected.getMessage()) && calls.get()==1,"noncollision propagates"); }
        }
        try { run(()->{throw new IOException("TRACKING_CONFLICT");},()->{throw new IOException("LEDGER_WMS_WITNESS_MISSING");}); throw new AssertionError("cache authority failure hidden"); }
        catch(IOException expected) { check("LEDGER_WMS_WITNESS_MISSING".equals(expected.getMessage()),"cached authority failure propagates"); }
        System.out.println("6/6 collision fallback boundary controls passed");
    }
}
