package com.zenlocare.clinics.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zenlocare.clinics.entity.BankTransaction;
import com.zenlocare.clinics.repository.BankTransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Money HMS took or paid back without naming a Finance account (cash at the counter, a cash refund, an account
 * left blank) still reaches the books: the movement is queued in the business transaction and posted here to
 * the Finance account that takes that money — the default account of the document's GSTIN, else one shared by
 * all GSTINs ({@code finance_default_account}, Finance V18; the GSTIN comes from {@code finance_ledger_gstin},
 * the same function the ledger's GSTIN trigger uses). Before this, such money was recorded on the invoice and
 * nowhere in Finance.
 *
 * <p>When no account qualifies the delivery fails with the reason and the outbox retries with backoff; it goes
 * through by itself once the hospital marks a default account. Delivery is a local insert in the same
 * transaction that marks the outbox row SENT, so a movement is posted exactly once. A movement dated inside a
 * period closed meanwhile is booked on the first open day: the closed books are never changed.
 */
@Component
@RequiredArgsConstructor
public class LedgerPostingOutbox implements OutboxDispatcher {

    public static final String KIND = "finance.ledger-posting";

    private final OutboxService outbox;
    private final JdbcTemplate jdbc;
    private final BankTransactionRepository bankTransactionRepository;
    private final ObjectMapper objectMapper;

    /** One money movement waiting for its account. type is CREDIT (money in) or DEBIT (money out). */
    public record Movement(UUID hospitalId, String relatedEntityType, UUID relatedEntityId, String referenceNo,
                           String type, BigDecimal amount, String description, String paymentMode,
                           LocalDateTime transactionDate) {}

    @Override
    public String kind() {
        return KIND;
    }

    /** Called inside the business transaction: the movement commits, or rolls back, with the payment. */
    public void enqueue(Movement movement) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(movement);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise ledger movement", e);
        }
        outbox.enqueue(movement.hospitalId(), KIND, movement.relatedEntityId(), "hms-ledger:" + UUID.randomUUID(),
                payload, rowId -> outbox.deliverNow(rowId, null));
    }

    @Override
    public void deliver(OutboxService.OutboxRow row, String bearerToken) {
        Movement m;
        try {
            m = objectMapper.readValue(row.payload(), Movement.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Unreadable ledger movement " + row.id(), e);
        }
        UUID account = jdbc.queryForObject(
                "SELECT finance_default_account(?, finance_ledger_gstin(?, ?, ?, NULL, ?), ?)", UUID.class,
                m.hospitalId(), m.hospitalId(), m.relatedEntityType(), m.relatedEntityId(),
                m.transactionDate().toLocalDate(), m.paymentMode());
        if (account == null) {
            throw new DeliveryFailures.AwaitingSetup("No default account in Finance can take this money (" + m.referenceNo()
                    + "). Mark one of that GSTIN's accounts, or an account shared by all GSTINs, as default under "
                    + "Finance > Bank Accounts; the posting will then go through on its own.");
        }
        bankTransactionRepository.save(BankTransaction.builder()
                .hospitalId(m.hospitalId())
                .bankAccountId(account)
                .amount(m.amount())
                .type(m.type())
                .description(m.description())
                .referenceNo(m.referenceNo())
                .relatedEntityId(m.relatedEntityId())
                .relatedEntityType(m.relatedEntityType())
                .transactionDate(openDate(m.hospitalId(), m.transactionDate()))
                .build());
    }

    /** The movement's own time, unless the books are now closed through it: then the first open day. */
    LocalDateTime openDate(UUID hospitalId, LocalDateTime when) {
        List<LocalDate> locked = jdbc.query("SELECT locked_through FROM period_lock_state WHERE hospital_id = ?",
                (rs, i) -> rs.getObject(1, LocalDate.class), hospitalId);
        LocalDate through = locked.isEmpty() ? null : locked.get(0);
        // A lock only ever covers past days, so the first open day is today at the latest: book it now.
        return through != null && !when.toLocalDate().isAfter(through) ? LocalDateTime.now() : when;
    }
}
