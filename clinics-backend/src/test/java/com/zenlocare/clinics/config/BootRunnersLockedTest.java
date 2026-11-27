package com.zenlocare.clinics.config;

import com.zenlocare.clinics.repository.VaccineRepository;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

/** Clinics' boot-time writers to shared tables run under a ShedLock lock, one instance at a time. */
class BootRunnersLockedTest {

    private static LockProvider held() {
        LockProvider provider = mock(LockProvider.class);
        when(provider.lock(any())).thenReturn(Optional.empty());
        return provider;
    }

    @Test
    void roomTypeDedupeSharesHmsLockNameAndSkipsWhenHeld() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LockProvider provider = held();

        new RoomTypeConfigDedupeRunner(jdbc, new DefaultLockingTaskExecutor(provider)).run();

        assertEquals("hms.boot.room-type-config-dedupe", RoomTypeConfigDedupeRunner.LOCK_NAME);
        verify(provider).lock(argThat(c -> c.getName().equals(RoomTypeConfigDedupeRunner.LOCK_NAME)));
        verifyNoInteractions(jdbc);
    }

    @Test
    void vaccineSeedSkipsWhenHeld() {
        VaccineRepository vaccines = mock(VaccineRepository.class);
        LockProvider provider = held();

        new VaccineCatalogSeeder(vaccines, new DefaultLockingTaskExecutor(provider)).run();

        verify(provider).lock(argThat(c -> c.getName().equals("clinics.boot.vaccine-catalog")));
        verifyNoInteractions(vaccines);
    }

    @Test
    void vaccineSeedRunsUnderTheLockWhenFree() {
        VaccineRepository vaccines = mock(VaccineRepository.class);
        when(vaccines.count()).thenReturn(5L);
        LockProvider provider = mock(LockProvider.class);
        SimpleLock lock = mock(SimpleLock.class);
        when(provider.lock(any())).thenReturn(Optional.of(lock));

        new VaccineCatalogSeeder(vaccines, new DefaultLockingTaskExecutor(provider)).run();

        verify(vaccines).count();
        verify(vaccines, never()).saveAll(any());
        verify(lock).unlock();
    }
}
