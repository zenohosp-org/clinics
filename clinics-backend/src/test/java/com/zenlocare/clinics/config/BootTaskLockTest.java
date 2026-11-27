package com.zenlocare.clinics.config;

import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.support.LockException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Boot seeders run on one instance at a time; the others skip. */
class BootTaskLockTest {

    @Test
    void runsAndReleasesWhenTheLockIsFree() {
        LockProvider provider = mock(LockProvider.class);
        SimpleLock lock = mock(SimpleLock.class);
        when(provider.lock(any())).thenReturn(Optional.of(lock));
        AtomicInteger runs = new AtomicInteger();

        assertTrue(SchedulerLockConfig.runBootTask(new DefaultLockingTaskExecutor(provider), "hms.boot.x", runs::incrementAndGet));

        assertEquals(1, runs.get());
        verify(lock).unlock();
        ArgumentCaptor<LockConfiguration> cfg = ArgumentCaptor.forClass(LockConfiguration.class);
        verify(provider).lock(cfg.capture());
        assertEquals("hms.boot.x", cfg.getValue().getName());
        assertEquals(Duration.ZERO, cfg.getValue().getLockAtLeastFor());
        assertEquals(SchedulerLockConfig.BOOT_LOCK_AT_MOST_FOR, cfg.getValue().getLockAtMostFor());
    }

    @Test
    void skipsWhenAnotherInstanceHoldsTheLock() {
        LockProvider provider = mock(LockProvider.class);
        when(provider.lock(any())).thenReturn(Optional.empty());
        AtomicInteger runs = new AtomicInteger();

        assertFalse(SchedulerLockConfig.runBootTask(new DefaultLockingTaskExecutor(provider), "hms.boot.x", runs::incrementAndGet));
        assertEquals(0, runs.get());
    }

    @Test
    void skipsWithoutFailingBootWhenTheLockCannotBeTaken() {
        LockProvider provider = mock(LockProvider.class);
        when(provider.lock(any())).thenThrow(new LockException("relation \"shedlock\" does not exist"));
        AtomicInteger runs = new AtomicInteger();

        assertFalse(SchedulerLockConfig.runBootTask(new DefaultLockingTaskExecutor(provider), "hms.boot.x", runs::incrementAndGet));
        assertEquals(0, runs.get());
    }
}
