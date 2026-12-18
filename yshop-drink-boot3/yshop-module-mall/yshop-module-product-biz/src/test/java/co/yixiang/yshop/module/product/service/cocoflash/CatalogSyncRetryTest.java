package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.mock.env.MockEnvironment;
import java.sql.SQLException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CatalogSyncRetryTest {
    @Test void retriesRolledBackMysqlDeadlockAndReturnsCompleteResult() {
        var store=mock(CatalogSyncStore.class);
        var source=new LocalCatalogSource("synthetic","",new MockEnvironment());
        when(store.start(1,"local-synthetic","local-all"))
                .thenThrow(new CannotAcquireLockException("deadlock",new SQLException("rollback","40001",1213)))
                .thenReturn(1L);
        when(store.apply(eq(1L),eq("local-synthetic"),eq("local-all"),eq(1L),any(),anyInt())).thenReturn(true);
        assertEquals(6,new CatalogSyncService(source,store).sync(1).get("products"));
        verify(store,times(2)).start(1,"local-synthetic","local-all");
        verify(store,times(1)).apply(eq(1L),eq("local-synthetic"),eq("local-all"),eq(1L),any(),anyInt());
    }
    @Test void invalidScopeIsNotRetried() {
        var store=mock(CatalogSyncStore.class);
        var source=new LocalCatalogSource("synthetic","",new MockEnvironment());
        when(store.start(1,"local-synthetic","local-all")).thenThrow(new IllegalArgumentException("范围冲突"));
        assertThrows(IllegalArgumentException.class,() -> new CatalogSyncService(source,store).sync(1));
        verify(store,times(1)).start(1,"local-synthetic","local-all");
        verifyNoMoreInteractions(store);
    }
}
