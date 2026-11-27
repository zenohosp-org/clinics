package com.zenlocare.clinics.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

/**
 * Per-hospital document numbering backed by ONE row per (hospital, document type, period) in the shared
 * {@code document_counters} table, advanced with a single atomic statement:
 *
 * <pre>
 *   INSERT … ON CONFLICT (hospital_id, doc_type, period) DO UPDATE SET next_value = next_value + 1
 *   RETURNING next_value
 * </pre>
 *
 * Postgres row-locks the counter, so two instances can never draw the same number, and nothing is ever
 * computed from {@code count()} or {@code max()} of a business table.
 *
 * <p>Two modes:
 * <ul>
 *   <li>{@link #next} — joins the caller's transaction. The counter row stays locked until that
 *       transaction commits, so numbers are <b>gap-free</b> (a rolled-back document gives its number back)
 *       at the cost of serialising documents of that type per hospital. Use for statutory series
 *       (invoices, receipts, debit notes, payouts).</li>
 *   <li>{@link #nextWithGaps} — draws in its own short transaction and returns at once. No serialisation,
 *       but a rolled-back caller leaves a gap. Use for operational numbers (tokens, admission numbers,
 *       MRN, GRN, PO, stock-issue, batch codes).</li>
 * </ul>
 *
 * <p>Periods: {@link #yearly}/{@link #daily} (IST) or {@link #NO_PERIOD}. The caller formats the number;
 * this class only hands out the integer.
 *
 * <p>ONE implementation for every ZenoHosp backend: identical in each app apart from the package line
 * (canonical copy: ~/.zenohosp/shared/document-numbers/; the test checks the SHA-256).
 */
public final class DocumentNumbers {

    public static final String NO_PERIOD = "-";
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private static final String NEXT_SQL =
            "INSERT INTO document_counters (hospital_id, doc_type, period, next_value) VALUES (?, ?, ?, 1) "
                    + "ON CONFLICT (hospital_id, doc_type, period) "
                    + "DO UPDATE SET next_value = document_counters.next_value + 1 "
                    + "RETURNING next_value";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;

    public DocumentNumbers(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.ownTransaction = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Gap-free: joins the caller's transaction and holds the counter row until it commits. */
    public long next(UUID hospitalId, String docType, String period) {
        return draw(hospitalId, docType, period);
    }

    /** Allows gaps: draws in its own transaction so the caller's transaction never holds the counter. */
    public long nextWithGaps(UUID hospitalId, String docType, String period) {
        Long value = ownTransaction.execute(status -> draw(hospitalId, docType, period));
        return Objects.requireNonNull(value, "counter returned no value");
    }

    /** Current financial-year label in IST, e.g. "2026-27" for 2026-04-01 … 2027-03-31. */
    public static String financialYear() {
        LocalDate today = LocalDate.now(IST);
        int start = today.getMonthValue() >= 4 ? today.getYear() : today.getYear() - 1;
        return start + "-" + String.format("%02d", (start + 1) % 100);
    }

    /** Calendar year in IST, e.g. "2026". */
    public static String yearly() {
        return String.valueOf(LocalDate.now(IST).getYear());
    }

    /** Calendar day in IST, e.g. "2026-11-27". */
    public static String daily() {
        return LocalDate.now(IST).toString();
    }

    /** Zero-padded formatting helper: {@code format("INV", 2026, 7, 5)} → {@code INV-2026-00007}. */
    public static String format(String prefix, Object period, long value, int width) {
        String number = String.format("%0" + width + "d", value);
        return period == null || NO_PERIOD.equals(String.valueOf(period))
                ? prefix + "-" + number
                : prefix + "-" + period + "-" + number;
    }

    private long draw(UUID hospitalId, String docType, String period) {
        Objects.requireNonNull(hospitalId, "hospitalId");
        if (docType == null || docType.isBlank() || docType.length() > 32) {
            throw new IllegalArgumentException("docType must be 1–32 characters");
        }
        String p = period == null || period.isBlank() ? NO_PERIOD : period;
        if (p.length() > 16) {
            throw new IllegalArgumentException("period must be at most 16 characters");
        }
        Long value = jdbc.queryForObject(NEXT_SQL, Long.class, hospitalId, docType, p);
        return Objects.requireNonNull(value, "counter returned no value");
    }
}
