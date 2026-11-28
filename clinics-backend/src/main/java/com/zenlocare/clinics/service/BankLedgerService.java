package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.BankAccount;
import com.zenlocare.clinics.entity.BankTransaction;
import com.zenlocare.clinics.entity.Invoice;
import com.zenlocare.clinics.exception.BadRequestException;
import com.zenlocare.clinics.repository.BankAccountRepository;
import com.zenlocare.clinics.repository.BankTransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Every write HMS makes to the Finance ledger ({@code bank_transactions}) goes through here.
 *
 * <p>Two rules hold on every path. The bank account must be one of the hospital the document (invoice or
 * advance) belongs to: the id comes from the request body, and without the check a user of one hospital
 * could post into another hospital's ledger. And an account that cannot be used refuses the operation —
 * it never skips the entry, which would leave a payment that looks banked with nothing in the ledger.
 *
 * <p>The entry's GSTIN is assigned by the database from the document it points at
 * ({@code related_entity_type} + {@code related_entity_id}); nothing here sets it.
 *
 * <p>Money recorded without an account (cash at the counter, a cash refund, an account left blank) is not
 * skipped: it is queued in the same transaction and posted to the Finance account that takes that GSTIN's
 * money ({@link com.zenlocare.clinics.outbox.LedgerPostingOutbox}). Every rupee on an invoice or advance
 * reaches the books.
 */
@Transactional(readOnly = true)
@Service
@RequiredArgsConstructor
public class BankLedgerService {

    static final String INVOICE = "INVOICE";
    static final String PATIENT_ADVANCE = "PATIENT_ADVANCE";

    private final BankAccountRepository bankAccountRepository;
    private final BankTransactionRepository bankTransactionRepository;
    private final com.zenlocare.clinics.outbox.LedgerPostingOutbox ledgerPostingOutbox;

    /**
     * The account, when it is one of {@code hospitalId}'s. An unknown account and another hospital's
     * account are refused alike, so ids cannot be probed across hospitals. Callers that catch ledger
     * failures (the counter payment path) call this first, before anything is written.
     */
    public BankAccount requireAccount(UUID bankAccountId, UUID hospitalId) {
        BankAccount account = bankAccountId == null ? null : bankAccountRepository.findById(bankAccountId).orElse(null);
        if (account == null || hospitalId == null || !hospitalId.equals(account.getHospitalId())) {
            throw new BadRequestException("Bank account not found for this hospital");
        }
        return account;
    }

    /**
     * Money received on an invoice. Joins the caller's transaction (REQUIRED) so the payment row, the
     * invoice status and this ledger entry commit or roll back together: money never lands in one place
     * without the other. There is no isolated (REQUIRES_NEW) variant any more, and no caller may catch
     * and log a failure here.
     */
    @Transactional
    public void creditPaymentRequired(UUID bankAccountId, Invoice invoice, BigDecimal amount, String description,
                                      String paymentMode) {
        writeInvoiceRow("CREDIT", bankAccountId, invoice, amount, description, paymentMode);
    }

    /** Money paid back on an invoice (a refund); joins the caller's transaction. */
    @Transactional
    public void debitPayment(UUID bankAccountId, Invoice invoice, BigDecimal amount, String description,
                             String paymentMode) {
        writeInvoiceRow("DEBIT", bankAccountId, invoice, amount, description, paymentMode);
    }

    /**
     * A patient advance received into a bank account; joins the caller's transaction. The entry points
     * at the advance and carries its receipt number, so Finance can trace it and the database can give
     * it the hospital-services GSTIN.
     */
    @Transactional
    public void creditAdvance(UUID bankAccountId, UUID hospitalId, UUID advanceId, String receiptNumber,
                              BigDecimal amount, String paymentMode) {
        if (bankAccountId == null) {
            ledgerPostingOutbox.enqueue(new com.zenlocare.clinics.outbox.LedgerPostingOutbox.Movement(
                    hospitalId, PATIENT_ADVANCE, advanceId, receiptNumber, "CREDIT", amount,
                    "Advance — " + receiptNumber, paymentMode, LocalDateTime.now()));
            return;
        }
        requireAccount(bankAccountId, hospitalId);
        bankTransactionRepository.save(BankTransaction.builder()
                .hospitalId(hospitalId)
                .bankAccountId(bankAccountId)
                .amount(amount)
                .type("CREDIT")
                .description("Advance — " + receiptNumber)
                .referenceNo(receiptNumber)
                .relatedEntityId(advanceId)
                .relatedEntityType(PATIENT_ADVANCE)
                .transactionDate(LocalDateTime.now())
                .build());
    }

    /** Shared invoice row write; runs in whichever transaction the public entry point opened. */
    private void writeInvoiceRow(String type, UUID bankAccountId, Invoice invoice, BigDecimal amount,
                                 String description, String paymentMode) {
        UUID hospitalId = hospitalIdOf(invoice);
        if (bankAccountId == null) {
            ledgerPostingOutbox.enqueue(new com.zenlocare.clinics.outbox.LedgerPostingOutbox.Movement(
                    hospitalId, INVOICE, invoice.getId(), invoice.getInvoiceNumber(), type, amount, description,
                    paymentMode, LocalDateTime.now()));
            return;
        }
        requireAccount(bankAccountId, hospitalId);
        bankTransactionRepository.save(BankTransaction.builder()
                .hospitalId(hospitalId)
                .bankAccountId(bankAccountId)
                .amount(amount)
                .type(type)
                .description(description)
                .referenceNo(invoice.getInvoiceNumber())
                .relatedEntityId(invoice.getId())
                .relatedEntityType(INVOICE)
                .transactionDate(LocalDateTime.now())
                .build());
    }

    /** The hospital an invoice belongs to; null when it has none (which no account can match). */
    public static UUID hospitalIdOf(Invoice invoice) {
        return invoice.getHospital() != null ? invoice.getHospital().getId() : null;
    }
}
