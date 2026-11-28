package com.zenlocare.clinics.outbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Outbox for writes to another app that must happen only after a business transaction commits
 * (Design O). {@link #enqueue} writes the row in the CALLER'S transaction, so the business row and the
 * intent to call the peer commit or roll back together; nothing calls another service while a database
 * transaction is open.
 *
 * <p>Delivery: right after commit, the same thread tries once ({@link #deliverNow}); the ShedLock'ed
 * {@link OutboxJob} retries anything still PENDING with backoff ({@link #retryDelaySeconds}) and parks a
 * row as FAILED after {@value #MAX_ATTEMPTS} attempts, where {@code GET /api/outbox/stuck} lists it.
 * Every attempt sends the row's deterministic idempotency key, so a retry after a timeout never
 * double-posts. A row is claimed with {@code FOR UPDATE SKIP LOCKED}, so the after-commit attempt and
 * the job can never deliver the same row twice. All timestamps are database time.
 *
 * <p>Plain JDBC (no entity): the table is Flyway's (V15) and the time arithmetic belongs to the database.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxService {

    public static final int MAX_ATTEMPTS = 8;

    private final JdbcTemplate jdbc;
    /** Lazy: dispatchers call back into this service (enqueue), so eager injection would be a cycle. */
    private final org.springframework.beans.factory.ObjectProvider<OutboxDispatcher> dispatchers;

    /** One row = one call to make. {@code kind} picks the {@link OutboxDispatcher}. */
    public record OutboxRow(UUID id, UUID hospitalId, String kind, UUID aggregateId, String idempotencyKey,
                            String payload, int attempts) {}

    /**
     * Writes the row in the current transaction and schedules one delivery attempt for right after that
     * transaction commits (in this thread, so the caller's credentials are still at hand). Must be called
     * inside a transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(UUID hospitalId, String kind, UUID aggregateId, String idempotencyKey, String payload,
                        java.util.function.Consumer<UUID> afterCommit) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO hms_outbox (id, hospital_id, kind, aggregate_id, idempotency_key, payload) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                id, hospitalId, kind, aggregateId, idempotencyKey, payload);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    afterCommit.accept(id);
                } catch (RuntimeException e) {
                    // The row is committed; the job retries it. The business response already succeeded.
                    log.warn("Outbox {} {}: first delivery attempt failed, job will retry: {}", kind, id, e.getMessage());
                }
            }
        });
        return id;
    }

    /**
     * Delivers one row now if it is still PENDING; otherwise does nothing. Called from {@code afterCommit}, when the
     * business transaction is already committed: a REQUIRED transaction here would join that finished transaction
     * and nothing it writes (the delivery, the SENT status) would ever commit. Hence a new transaction of its own.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deliverNow(UUID id, String bearerToken) {
        List<OutboxRow> rows = jdbc.query("SELECT id, hospital_id, kind, aggregate_id, idempotency_key, payload, attempts "
                        + "FROM hms_outbox WHERE id = ? AND status = 'PENDING' FOR UPDATE SKIP LOCKED",
                this::map, id);
        rows.forEach(row -> deliver(row, bearerToken));
    }

    /** Delivers every PENDING row that is due, oldest first; one short transaction per batch. */
    @Transactional
    public int deliverDue(int limit) {
        List<OutboxRow> rows = jdbc.query("SELECT id, hospital_id, kind, aggregate_id, idempotency_key, payload, attempts "
                        + "FROM hms_outbox WHERE status = 'PENDING' AND next_attempt_at <= now() "
                        + "ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED",
                this::map, limit);
        rows.forEach(row -> deliver(row, null));
        return rows.size();
    }

    /** Rows no retry will touch again, or still pending after several attempts — the reconciliation view. */
    public List<Map<String, Object>> stuck(UUID hospitalId) {
        return jdbc.queryForList("SELECT id, kind, aggregate_id, idempotency_key, status, attempts, last_error, "
                        + "created_at, next_attempt_at, sent_at FROM hms_outbox "
                        + "WHERE hospital_id = ? AND (status = 'FAILED' OR (status = 'PENDING' AND attempts >= 3)) "
                        + "ORDER BY created_at", hospitalId);
    }

    /** Puts a FAILED row back in the queue for an immediate retry. */
    @Transactional
    public int retry(UUID hospitalId, UUID id) {
        return jdbc.update("UPDATE hms_outbox SET status = 'PENDING', attempts = 0, next_attempt_at = now(), "
                + "last_error = NULL WHERE id = ? AND hospital_id = ? AND status = 'FAILED'", id, hospitalId);
    }

    private void deliver(OutboxRow row, String bearerToken) {
        OutboxDispatcher dispatcher = dispatchers.orderedStream().filter(d -> d.kind().equals(row.kind())).findFirst()
                .orElse(null);
        if (dispatcher == null) {
            fail(row, "no dispatcher for kind " + row.kind(), true);
            return;
        }
        try {
            dispatcher.deliver(row, bearerToken);
            jdbc.update("UPDATE hms_outbox SET status = 'SENT', attempts = attempts + 1, sent_at = now(), "
                    + "last_error = NULL WHERE id = ?", row.id());
        } catch (RuntimeException e) {
            // The peer unreachable or briefly refusing, or the hospital's setup not finished, never parks a row:
            // it goes through on its own once the cause passes (DeliveryFailures). Only a refusal is parked.
            boolean last = !DeliveryFailures.retryForever(e) && row.attempts() + 1 >= MAX_ATTEMPTS;
            fail(row, e.getMessage(), last);
            log.warn("Outbox {} {} attempt {} failed{}: {}", row.kind(), row.id(), row.attempts() + 1,
                    last ? " (parked as FAILED)" : "", e.getMessage());
        }
    }

    private void fail(OutboxRow row, String error, boolean park) {
        String err = error == null ? "" : error.length() > 2000 ? error.substring(0, 2000) : error;
        if (park) {
            jdbc.update("UPDATE hms_outbox SET status = 'FAILED', attempts = attempts + 1, last_error = ? WHERE id = ?",
                    err, row.id());
        } else {
            jdbc.update("UPDATE hms_outbox SET attempts = attempts + 1, last_error = ?, "
                            + "next_attempt_at = now() + make_interval(secs => ?) WHERE id = ?",
                    err, (double) retryDelaySeconds(row.attempts() + 1), row.id());
        }
    }

    /** Exponential backoff: 30 s, 60 s, 2 min, 4 min … capped at one hour. */
    static long retryDelaySeconds(int attemptsSoFar) {
        long seconds = 30L << Math.max(0, Math.min(attemptsSoFar - 1, 7));
        return Math.min(seconds, 3600L);
    }

    private OutboxRow map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new OutboxRow(rs.getObject("id", UUID.class), rs.getObject("hospital_id", UUID.class),
                rs.getString("kind"), rs.getObject("aggregate_id", UUID.class), rs.getString("idempotency_key"),
                rs.getString("payload"), rs.getInt("attempts"));
    }
}
