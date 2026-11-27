package com.zenlocare.clinics.config;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every @Scheduled method must carry @SchedulerLock, or it runs once per instance. The lock names are shared
 * with HMS (which runs the same jobs over the same tables) and must stay identical there.
 */
class ScheduledJobsLockedTest {

    private static final String BASE_PACKAGE = "com.zenlocare.clinics";

    private static List<Method> scheduledMethods() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((reader, factory) -> true);
        List<Method> found = new ArrayList<>();
        for (var bean : scanner.findCandidateComponents(BASE_PACKAGE)) {
            Class<?> type = Class.forName(bean.getBeanClassName(), false, ScheduledJobsLockedTest.class.getClassLoader());
            for (Method m : type.getDeclaredMethods()) {
                if (m.isAnnotationPresent(Scheduled.class)) found.add(m);
            }
        }
        return found;
    }

    @Test
    void everyScheduledMethodIsLocked() throws Exception {
        List<Method> methods = scheduledMethods();
        assertFalse(methods.isEmpty(), "scan found no @Scheduled methods");
        for (Method m : methods) {
            SchedulerLock lock = m.getAnnotation(SchedulerLock.class);
            assertNotNull(lock, m.getDeclaringClass().getSimpleName() + "." + m.getName() + " has no @SchedulerLock");
            assertFalse(lock.name().isBlank());
            Duration most = Duration.parse(lock.lockAtMostFor());
            Duration least = Duration.parse(lock.lockAtLeastFor());
            assertTrue(least.compareTo(most) <= 0, lock.name() + ": lockAtLeastFor > lockAtMostFor");
        }
    }

    @Test
    void lockNamesAreUniqueAndMatchClinics() throws Exception {
        Map<String, String> names = new TreeMap<>();
        Set<String> seen = new HashSet<>();
        for (Method m : scheduledMethods()) {
            String name = m.getAnnotation(SchedulerLock.class).name();
            assertTrue(seen.add(name), "duplicate lock name " + name);
            names.put(name, m.getDeclaringClass().getSimpleName());
        }
        // Same names in HMS-backend: each job runs once across both apps and all instances.
        assertEquals(Set.of("hms.invoice-sync", "hms.token-reset", "hms.prescription-expiry", "hms.claim-aging", "hms.outbox"),
                names.keySet());
    }
}
