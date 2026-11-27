package com.zenlocare.clinics.outbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Retries PENDING outbox rows that are due. One instance at a time across HMS and Clinics (same lock name). */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxJob {

    private final OutboxService outbox;

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    @SchedulerLock(name = "hms.outbox", lockAtMostFor = "PT5M", lockAtLeastFor = "PT20S")
    public void deliverDue() {
        int delivered;
        do {
            delivered = outbox.deliverDue(50);
            if (delivered > 0) log.info("Outbox: processed {} row(s)", delivered);
        } while (delivered == 50);
    }
}
