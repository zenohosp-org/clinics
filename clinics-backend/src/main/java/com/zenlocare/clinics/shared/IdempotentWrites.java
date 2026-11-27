package com.zenlocare.clinics.shared;

import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Idempotent money/stock writes, the ZenoHosp way: the client sends one {@code Idempotency-Key} per attempt
 * (kept in the browser until the request succeeds), the backend stores it ON the business row
 * ({@code client_request_id}) under a unique index, and a replay returns the row that won.
 *
 * <p>Why on the row and not in a side table: the business insert and the dedupe are then ONE atomic
 * statement. There is no "key reserved but write crashed" state to clean up, and two concurrent replays
 * cannot both succeed — the unique index decides.
 *
 * <p>Usage, from a layer that is NOT inside the business transaction (controller or a non-@Transactional
 * facade), so that the failed attempt has already rolled back when the fallback runs:
 * <pre>
 *   return IdempotentWrites.create(
 *           () -> paymentRepository.findByHospitalIdAndClientRequestId(hospitalId, key),
 *           () -> invoiceService.collectPayment(hospitalId, invoiceId, request, key));
 * </pre>
 *
 * <p>ONE implementation for every ZenoHosp backend (canonical copy: ~/.zenohosp/shared/idempotency/).
 */
public final class IdempotentWrites {

    /** Keys are opaque client tokens: UUIDs or similar, 16–128 safe characters. */
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_.:-]{16,128}");

    private IdempotentWrites() {
    }

    /** Validates a client key; throws {@link IllegalArgumentException} (→ 400) when missing or malformed. */
    public static String requireKey(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException(
                    "Idempotency-Key header is required: 16–128 letters, digits, '-', '_', '.', ':'");
        }
        return key;
    }

    /**
     * Returns the existing row for this key if the attempt already succeeded; otherwise runs {@code write}.
     * If {@code write} loses a race on the unique index, re-reads and returns the winner.
     */
    public static <T> T create(Supplier<Optional<T>> findExisting, Supplier<T> write) {
        Optional<T> existing = findExisting.get();
        if (existing.isPresent()) {
            return existing.get();
        }
        try {
            return write.get();
        } catch (DataIntegrityViolationException conflict) {
            return findExisting.get().orElseThrow(() -> conflict);
        }
    }
}
