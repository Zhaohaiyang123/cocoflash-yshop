package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.framework.quartz.core.handler.JobHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Optional bounded read-only refresh of due local originals. */
@Component
@ConditionalOnBean(NativeShipmentBridge.class)
public class NativeShipmentJob implements JobHandler {
    private final NativeShipmentBridge bridge;
    private final boolean enabled;
    private final int limit;
    public NativeShipmentJob(NativeShipmentBridge bridge,@Value("${cocoflash.shipment.worker.enabled:false}") boolean enabled,@Value("${cocoflash.shipment.worker.limit:10}") int limit) {
        if(limit<1 || limit>50) throw new IllegalArgumentException("shipment worker limit");
        this.bridge=bridge; this.enabled=enabled; this.limit=limit;
    }
    @Scheduled(initialDelayString="${cocoflash.shipment.worker.initial-delay-ms:60000}",fixedDelayString="${cocoflash.shipment.worker.interval-ms:300000}")
    public void timer() { if(enabled) execute(""); }
    @Override public String execute(String ignored) { return enabled ? "物流补查 " + bridge.refreshDue(limit) + " 笔" : "物流补查未启用"; }
}
