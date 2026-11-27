package com.zenlocare.clinics.exception;

import com.zenlocare.clinics.shared.IdempotentWrites;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerKeyTest {

    @Test
    void aMissingIdempotencyKeyIsA400WithTheReason() {
        IllegalArgumentException ex;
        try { IdempotentWrites.requireKey(null); throw new AssertionError(); }
        catch (IllegalArgumentException e) { ex = e; }

        ResponseEntity<?> res = new GlobalExceptionHandler().handleIllegalArgument(ex);

        assertThat(res.getStatusCode().value()).isEqualTo(400);
        assertThat(String.valueOf(res.getBody())).contains("Idempotency-Key header is required");
    }

    @Test
    void aLibraryIllegalArgumentStaysAHiddenServerError() {
        IllegalArgumentException ex = new IllegalArgumentException("some library detail");
        ex.setStackTrace(new StackTraceElement[] {new StackTraceElement("java.util.UUID", "fromString", "UUID.java", 1)});
        ResponseEntity<?> res = new GlobalExceptionHandler().handleIllegalArgument(ex);
        assertThat(res.getStatusCode().value()).isEqualTo(500);
        assertThat(String.valueOf(res.getBody())).doesNotContain("library detail");
    }
}
