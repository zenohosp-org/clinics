package com.zenlocare.clinics.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** SchedulerLockConfig's advice really wraps @SchedulerLock methods, outside any @Transactional. */
class SchedulerLockWiringTest {

    static class Job {
        private final AtomicInteger runs = new AtomicInteger();

        public int runs() {
            return runs.get();
        }

        @SchedulerLock(name = "test.job", lockAtMostFor = "PT1M", lockAtLeastFor = "PT0S")
        @Transactional
        public void run() {
            runs.incrementAndGet();
        }
    }

    static final LockProvider PROVIDER = mock(LockProvider.class);
    static final PlatformTransactionManager TX = mock(PlatformTransactionManager.class);

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    static class TestBeans {
        @Bean DataSource dataSource() { return mock(DataSource.class); }
        @Bean PlatformTransactionManager transactionManager() { return TX; }
        @Bean Job job() { return new Job(); }
    }

    private static AnnotationConfigApplicationContext context() {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.register(SchedulerLockConfig.class, TestBeans.class);
        // Replace the JDBC provider with the mock (plain contexts allow overriding).
        ctx.registerBean("lockProvider", LockProvider.class, () -> PROVIDER);
        ctx.refresh();
        return ctx;
    }

    @Test
    void lockIsTakenBeforeTheTransactionAndHeldLockSkipsTheJob() {
        reset(PROVIDER, TX);
        SimpleLock lock = mock(SimpleLock.class);
        when(PROVIDER.lock(any())).thenReturn(Optional.of(lock), Optional.empty());
        when(TX.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        try (AnnotationConfigApplicationContext ctx = context()) {
            Job job = ctx.getBean(Job.class);

            job.run();
            assertEquals(1, job.runs());
            InOrder order = inOrder(PROVIDER, TX, lock);
            order.verify(PROVIDER).lock(any());
            order.verify(TX).getTransaction(any());
            order.verify(TX).commit(any());
            order.verify(lock).unlock();

            job.run();   // another instance holds it now
            assertEquals(1, job.runs());
        }
    }
}
