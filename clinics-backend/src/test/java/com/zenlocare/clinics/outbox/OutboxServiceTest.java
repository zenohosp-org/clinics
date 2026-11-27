package com.zenlocare.clinics.outbox;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxServiceTest {

    @Test
    void backoffDoublesFromThirtySecondsAndCapsAtAnHour() {
        assertThat(OutboxService.retryDelaySeconds(1)).isEqualTo(30);
        assertThat(OutboxService.retryDelaySeconds(2)).isEqualTo(60);
        assertThat(OutboxService.retryDelaySeconds(3)).isEqualTo(120);
        assertThat(OutboxService.retryDelaySeconds(7)).isEqualTo(1920);
        assertThat(OutboxService.retryDelaySeconds(8)).isEqualTo(3600);
        assertThat(OutboxService.retryDelaySeconds(50)).isEqualTo(3600);
    }

    @Test
    void enqueueOnlyEverJoinsTheBusinessTransaction() throws Exception {
        Transactional tx = OutboxService.class.getMethod("enqueue", java.util.UUID.class, String.class, java.util.UUID.class,
                String.class, String.class, java.util.function.Consumer.class).getAnnotation(Transactional.class);
        assertThat(tx.propagation()).isEqualTo(Propagation.MANDATORY);
    }
}
