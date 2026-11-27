package com.zenlocare.clinics.config;

import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.core.ClockProvider;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import net.javacrumbs.shedlock.support.LockException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Duration;

/**
 * One instance at a time for scheduled jobs and boot-time seeders, across every HMS and Clinics instance.
 *
 * <p>Lock rows live in the shared {@code shedlock} table and use the database clock, so app
 * server clocks do not matter. Clinics has no Flyway: the table is created by HMS (HMS V14), so HMS must be
 * deployed first. Lock names are suite-wide: HMS runs the same jobs over the same tables
 * under the same names, so each job runs once across both apps. Nothing here holds a session-level lock;
 * every lock operation is a short INSERT/UPDATE in its own transaction, which is safe through the
 * Supabase transaction pooler.
 *
 * <p>The locking advice runs outermost (highest precedence), so a job that is also {@code @Transactional}
 * takes the lock before its transaction opens and releases it after the commit.
 */
@Slf4j
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M", order = Ordered.HIGHEST_PRECEDENCE)
public class SchedulerLockConfig {

    /** Boot seeders: generous ceiling in case an instance dies mid-seed; released as soon as seeding ends. */
    static final Duration BOOT_LOCK_AT_MOST_FOR = Duration.ofMinutes(15);

    @Bean
    public LockProvider lockProvider(DataSource dataSource, PlatformTransactionManager transactionManager) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                // JPA transaction manager: lock statements run in their own REQUIRES_NEW transaction.
                .withTransactionManager(transactionManager)
                .usingDbTime()
                .build());
    }

    @Bean
    public LockingTaskExecutor lockingTaskExecutor(LockProvider lockProvider) {
        return new DefaultLockingTaskExecutor(lockProvider);
    }

    /** Lock for a boot-time task: held while it runs, released at once when it ends. */
    static LockConfiguration bootLock(String name) {
        return new LockConfiguration(ClockProvider.now(), name, BOOT_LOCK_AT_MOST_FOR, Duration.ZERO);
    }

    /**
     * Runs a boot-time seeder/backfill on this instance only if no other instance (of HMS or Clinics) is
     * running it right now; otherwise skips it, since the other instance is doing the same idempotent work.
     * If the lock itself cannot be taken (e.g. the {@code shedlock} table is missing), the task is skipped
     * rather than run unguarded, and boot carries on — these tasks have always been best-effort.
     *
     * @return true if the task ran here
     */
    static boolean runBootTask(LockingTaskExecutor executor, String lockName, Runnable task) {
        try {
            LockingTaskExecutor.TaskResult<Void> result = executor.executeWithLock(() -> {
                task.run();
                return null;
            }, bootLock(lockName));
            if (!result.wasExecuted()) {
                log.info("Boot task '{}' skipped: another instance is running it", lockName);
            }
            return result.wasExecuted();
        } catch (LockException e) {
            log.error("Boot task '{}' skipped: could not take its lock: {}", lockName, e.getMessage());
            return false;
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
