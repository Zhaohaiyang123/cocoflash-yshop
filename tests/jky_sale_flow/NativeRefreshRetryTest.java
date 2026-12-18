package co.yixiang.yshop.module.order.service.cocoflash;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class NativeRefreshRetryTest {
    static final class Manager extends AbstractPlatformTransactionManager {
        int begins,commits,rollbacks;
        protected Object doGetTransaction() { return new Object(); }
        protected void doBegin(Object transaction,TransactionDefinition definition) { begins++; }
        protected void doCommit(DefaultTransactionStatus status) { commits++; }
        protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
    }
    static CannotAcquireLockException deadlock() { return new CannotAcquireLockException("synthetic deadlock",new SQLException("deadlock","40001",1213)); }
    static void require(boolean ok,String label) { if(!ok) throw new AssertionError(label); }
    static void success() {
        var m=new Manager(); var tx=new TransactionTemplate(m); var attempts=new AtomicInteger(); var outside=new AtomicInteger();
        int value=NativeRefreshRetry.execute(tx,()->{ if(attempts.incrementAndGet()==1) throw deadlock(); return 7; });
        outside.incrementAndGet();
        require(value==7 && attempts.get()==2 && m.begins==2 && m.rollbacks==1 && m.commits==1 && outside.get()==1,"fresh rollback then one outside action");
    }
    static void failure(String kind) {
        var m=new Manager(); var tx=new TransactionTemplate(m); var attempts=new AtomicInteger();
        if("parent".equals(kind)) TransactionSynchronizationManager.setActualTransactionActive(true);
        if("interrupt".equals(kind)) Thread.currentThread().interrupt();
        try {
            NativeRefreshRetry.execute(tx,()->{ attempts.incrementAndGet(); if("nonlock".equals(kind)) throw new DataIntegrityViolationException("synthetic non-lock"); if("otherlock".equals(kind)) throw new CannotAcquireLockException("not a deadlock",new SQLException("timeout","HY000",1205)); throw deadlock(); });
            throw new AssertionError("failure swallowed: "+kind);
        } catch (CannotAcquireLockException | DataIntegrityViolationException expected) {
            int wanted="exhausted".equals(kind)?3:1;
            require(attempts.get()==wanted && m.rollbacks==wanted && m.commits==0,"wrong retry or rollback: "+kind);
            if("interrupt".equals(kind)) require(Thread.currentThread().isInterrupted(),"interrupt lost");
        } finally { if("parent".equals(kind)) TransactionSynchronizationManager.setActualTransactionActive(false); if("interrupt".equals(kind)) Thread.interrupted(); }
    }
    public static void main(String[] args) {
        success(); for(String kind:new String[]{"parent","interrupt","nonlock","otherlock","exhausted"}) failure(kind);
        System.out.println("RAW local retry: 1 recovered deadlock; 5 refusal controls; all attempts rolled back before retry");
    }
}
