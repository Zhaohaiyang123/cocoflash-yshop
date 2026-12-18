package co.yixiang.yshop.module.product.service.cocoflash;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.util.Map;

@Service
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class CatalogSyncService {
    private final CatalogSource source;
    private final CatalogSyncStore store;
    public CatalogSyncService(CatalogSource source, CatalogSyncStore store) {
        this.source = source; this.store = store;
    }
    public Map<String,Object> sync(long tenant) {
        String instance = source.instance(), scope = source.scope();
        long id = retry(() -> store.start(tenant, instance, scope));
        try {
            var snapshot = CatalogSnapshotReader.read(source);
            if (!java.util.Objects.equals(instance,source.instance()) || !java.util.Objects.equals(scope,source.scope()))
                throw new IllegalArgumentException("同步范围发生变化");
            int skus = snapshot.products().stream().mapToInt(p -> p.skus().size()).sum();
            int issues = snapshot.products().stream().mapToInt(p -> p.skus().stream().mapToInt(s ->
                    s.issues().size() + (p.dimensions().stream().anyMatch(d ->
                            s.values().get(d.key()) == null || s.values().get(d.key()).isBlank()) ? 1 : 0)).sum()).sum();
            if (!retry(() -> store.apply(tenant, instance, scope, id, snapshot, issues))) {
                @SuppressWarnings("unchecked") var latest = (Map<String,Object>)store.status(tenant,instance,scope).get("lastSuccess");
                return Map.of("products",latest.get("products"),"skus",latest.get("skus"),"issues",latest.get("issues"));
            }
            return Map.of("products",snapshot.products().size(),"skus",skus,"issues",issues);
        } catch (RuntimeException e) {
            store.fail(id, e instanceof IllegalArgumentException ? e.getMessage() : "同步失败，请稍后重试",
                    e instanceof CatalogSnapshotReader.ReadFailure failure ? failure.affected() : java.util.List.of());
            throw e;
        }
    }
    public Map<String,Object> status(long tenant) { return store.status(tenant,source.instance(),source.scope()); }

    private static <T> T retry(java.util.function.Supplier<T> action) {
        for (int attempt=0; ; attempt++) {
            try { return action.get(); }
            catch (RuntimeException error) {
                if (attempt >= 7 || !lockConflict(error)) throw error;
                try { Thread.sleep(20L * (attempt + 1)); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("同步被中断",interrupted);
                }
            }
        }
    }

    private static boolean lockConflict(Throwable error) {
        for (Throwable cause=error; cause != null; cause=cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql && (sql.getErrorCode()==1205 || sql.getErrorCode()==1213))
                return true;
        }
        return false;
    }
}
