package co.yixiang.yshop.module.order.service.cocoflash;

import java.sql.SQLException;
import java.util.function.Supplier;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Retries only a MySQL deadlock that rolled back this local refresh transaction. */
final class NativeRefreshRetry {
    private NativeRefreshRetry() { }
    static <T> T execute(TransactionTemplate transactions, Supplier<T> local) {
        boolean parent=TransactionSynchronizationManager.isActualTransactionActive();
        for (int attempt=0;;attempt++) {
            try { return transactions.execute(status -> local.get()); }
            catch (CannotAcquireLockException failure) {
                if (parent || attempt>=2 || Thread.currentThread().isInterrupted() || !mysqlDeadlock(failure)) throw failure;
            }
        }
    }
    private static boolean mysqlDeadlock(Throwable error) {
        for (Throwable t=error;t!=null;t=t.getCause())
            if (t instanceof SQLException sql && sql.getErrorCode()==1213 && "40001".equals(sql.getSQLState())) return true;
        return false;
    }
}
