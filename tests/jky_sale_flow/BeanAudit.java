package co.yixiang.yshop.module.order.service.cocoflash.jackyun;

import co.yixiang.yshop.module.order.service.cocoflash.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import javax.sql.DataSource;

public final class BeanAudit {
    private static final Set<String> PROFILES = Set.of("jackyun-test-store","cocoflash-order-mock","cocoflash-jackyun-test");
    private static final Map<String,Object> FLAGS = Map.of(
        "cocoflash.catalog.enabled","true",
        "cocoflash.catalog.source","jackyun-test-store",
        "cocoflash.order.mock.enabled","true",
        "cocoflash.order.jackyun-test.enabled","true",
        "cocoflash.order.jackyun-test.isolation-marker","CF-ISOLATED-0002",
        "cocoflash.jackyun.writes-enabled","true");
    static boolean check(Set<String> profiles,Map<String,Object> props,int flow,int nativeSupplier,int syntheticSupplier) throws Exception {
        try (var context=new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles(profiles.toArray(String[]::new));
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture",props));
            var db=new JackyunLedgerTest.DS();
            context.registerBean(DataSource.class,()->db);
            context.registerBean(JdbcTemplate.class,()->new JdbcTemplate(db));
            context.registerBean(ObjectMapper.class,() -> new ObjectMapper());
            context.registerBean(PurchaseOrderStore.class,()->new PurchaseOrderStore(new JdbcTemplate(db),null,new ObjectMapper(),null,new NativeReadOnlySupplier()));
            context.registerBean(JackyunTradeService.Transport.class,()->new JackyunTradeService.Transport() {
                public JsonNode call(String method,ObjectNode body) { throw new AssertionError("configuration made provider call "+method); }
                public JsonNode authorizedCall(String method,ObjectNode body,String original,String sale) { throw new AssertionError("configuration made provider write "+method); }
            });
            context.register(Class.forName("co.yixiang.yshop.module.order.service.cocoflash.JackyunOrderConfiguration"));
            context.register(NativeReadOnlySupplier.class,LocalErpSimulator.class);
            context.refresh();
            String raw=context.getBeansOfType(JackyunSaleFlow.class).size()+"/"+context.getBeansOfType(NativeReadOnlySupplier.class).size()+"/"+context.getBeansOfType(LocalErpSimulator.class).size();
            boolean ok=raw.equals(flow+"/"+nativeSupplier+"/"+syntheticSupplier);
            System.out.println((ok?"EXPECTED ":"COUNTEREXAMPLE ")+profiles+" matchFlags="+props.equals(FLAGS)+" flow/native/synthetic="+raw);
            return ok;
        }
    }
    public static void main(String[] args) throws Exception {
        int total=0, pass=0;
        total++; if(check(PROFILES,FLAGS,1,1,0)) pass++;
        for(String omitted:PROFILES) {
            var remaining=new HashSet<>(PROFILES); remaining.remove(omitted);
            total++; if(check(remaining,FLAGS,0,omitted.equals("cocoflash-jackyun-test")?1:0,0)) pass++;
        }
        for(String flag:FLAGS.keySet()) {
            var changed=new HashMap<>(FLAGS); changed.put(flag,"mismatch");
            total++; if(check(PROFILES,changed,0,Set.of("cocoflash.order.mock.enabled","cocoflash.catalog.enabled","cocoflash.catalog.source").contains(flag)?0:1,0)) pass++;
        }
        System.out.printf("TOTAL %d/%d%n",pass,total);
        if(pass!=total) System.exit(1);
    }
}
