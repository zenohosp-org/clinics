package com.zenlocare.clinics.shared;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The suite-wide shared pieces are byte-identical in every backend apart from the package line
 * (canonical copies in ~/.zenohosp/shared/); a copy that drifts must be changed everywhere, on purpose.
 */
class SharedCopiesTest {

    private static final String DOCUMENT_NUMBERS_SHA256 = "18651f889ae0583b30d6891a8a8e47bec68a37d8d7311cca754b4854e9cdf9e7";
    private static final String IDEMPOTENT_WRITES_SHA256 = "9d582b45ea5953e1a92ec8c2597e3e4c9d81b3452845a51e762631cfe9513854";

    private static String shaWithoutPackageLine(Class<?> type) throws Exception {
        Path source = Path.of("src/main/java", type.getPackageName().replace('.', '/'), type.getSimpleName() + ".java");
        String body = Files.readAllLines(source, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("package "))
                .collect(Collectors.joining("\n"));
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void documentNumbersMatchesTheCanonicalCopy() throws Exception {
        assertThat(shaWithoutPackageLine(DocumentNumbers.class))
                .as("DocumentNumbers differs from ~/.zenohosp/shared/document-numbers/ — change every app together")
                .isEqualTo(DOCUMENT_NUMBERS_SHA256);
    }

    @Test
    void idempotentWritesMatchesTheCanonicalCopy() throws Exception {
        assertThat(shaWithoutPackageLine(IdempotentWrites.class))
                .as("IdempotentWrites differs from ~/.zenohosp/shared/idempotency/ — change every app together")
                .isEqualTo(IDEMPOTENT_WRITES_SHA256);
    }

    // ── DocumentNumbers ──────────────────────────────────────────────────────

    @Test
    void nextDrawsOneAtomicUpsertAndJoinsTheCallersTransaction() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        UUID hospital = UUID.randomUUID();
        when(jdbc.queryForObject(any(String.class), eq(Long.class), eq(hospital), eq("hms.receipt"), eq("2026-27")))
                .thenReturn(42L);

        long n = new DocumentNumbers(jdbc, tm).next(hospital, "hms.receipt", "2026-27");

        assertThat(n).isEqualTo(42L);
        verify(jdbc).queryForObject(org.mockito.ArgumentMatchers.contains("ON CONFLICT (hospital_id, doc_type, period)"),
                eq(Long.class), eq(hospital), eq("hms.receipt"), eq("2026-27"));
        org.mockito.Mockito.verifyNoInteractions(tm);
    }

    @Test
    void nextWithGapsDrawsInItsOwnTransaction() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        UUID hospital = UUID.randomUUID();
        when(jdbc.queryForObject(any(String.class), eq(Long.class), eq(hospital), eq("hms.token"), eq("2026-11-27")))
                .thenReturn(7L);

        long n = new DocumentNumbers(jdbc, tm).nextWithGaps(hospital, "hms.token", "2026-11-27");

        assertThat(n).isEqualTo(7L);
        org.mockito.ArgumentCaptor<TransactionDefinition> def = org.mockito.ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(tm).getTransaction(def.capture());
        assertThat(def.getValue().getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        verify(tm).commit(any());
    }

    @Test
    void blankPeriodIsTheNoPeriodMarkerAndBadInputsAreRefused() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DocumentNumbers numbers = new DocumentNumbers(jdbc, mock(PlatformTransactionManager.class));
        UUID hospital = UUID.randomUUID();
        when(jdbc.queryForObject(any(String.class), eq(Long.class), eq(hospital), eq("hms.donor"), eq("-"))).thenReturn(1L);

        assertThat(numbers.next(hospital, "hms.donor", null)).isEqualTo(1L);
        assertThat(numbers.next(hospital, "hms.donor", "  ")).isEqualTo(1L);
        assertThatThrownBy(() -> numbers.next(hospital, "", "-")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> numbers.next(hospital, "x".repeat(33), "-")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> numbers.next(hospital, "hms.x", "p".repeat(17))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> numbers.next(null, "hms.x", "-")).isInstanceOf(NullPointerException.class);
    }

    @Test
    void formatsAndPeriods() {
        assertThat(DocumentNumbers.format("INV", "2026-27", 7, 5)).isEqualTo("INV-2026-27-00007");
        assertThat(DocumentNumbers.format("DON", null, 42, 4)).isEqualTo("DON-0042");
        assertThat(DocumentNumbers.format("DON", "-", 42, 4)).isEqualTo("DON-0042");
        assertThat(DocumentNumbers.financialYear()).matches("\\d{4}-\\d{2}");
        assertThat(DocumentNumbers.yearly()).matches("\\d{4}");
        assertThat(DocumentNumbers.daily()).matches("\\d{4}-\\d{2}-\\d{2}");
    }

    // ── IdempotentWrites ─────────────────────────────────────────────────────

    @Test
    void requireKeyAcceptsOpaqueClientKeysAndRefusesTheRest() {
        assertThat(IdempotentWrites.requireKey("11111111-2222-4333-8444-555555555555")).isNotNull();
        assertThat(IdempotentWrites.requireKey("hms-claim-settlement:1b6e")).isNotNull();
        for (String bad : new String[] {null, "", "short", "has space 0123456789", "x".repeat(129), "bad/char-0123456789"}) {
            assertThatThrownBy(() -> IdempotentWrites.requireKey(bad)).as(String.valueOf(bad))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void createReturnsTheExistingRowWithoutWriting() {
        AtomicInteger writes = new AtomicInteger();
        String result = IdempotentWrites.create(() -> Optional.of("first"), () -> { writes.incrementAndGet(); return "second"; });
        assertThat(result).isEqualTo("first");
        assertThat(writes).hasValue(0);
    }

    @Test
    void createWritesWhenNothingExistsAndReReadsAfterLosingTheUniqueRace() {
        assertThat(IdempotentWrites.create(Optional::empty, () -> "written")).isEqualTo("written");

        AtomicInteger reads = new AtomicInteger();
        String winner = IdempotentWrites.create(
                () -> reads.incrementAndGet() == 1 ? Optional.empty() : Optional.of("winner"),
                () -> { throw new DataIntegrityViolationException("duplicate key"); });
        assertThat(winner).isEqualTo("winner");

        DataIntegrityViolationException conflict = new DataIntegrityViolationException("some other constraint");
        assertThatThrownBy(() -> IdempotentWrites.create(Optional::empty, () -> { throw conflict; })).isSameAs(conflict);
    }
}
