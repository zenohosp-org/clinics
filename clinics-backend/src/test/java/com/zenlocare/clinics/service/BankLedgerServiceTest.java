package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.BankAccount;
import com.zenlocare.clinics.entity.BankTransaction;
import com.zenlocare.clinics.entity.Hospital;
import com.zenlocare.clinics.entity.Invoice;
import com.zenlocare.clinics.exception.BadRequestException;
import com.zenlocare.clinics.repository.BankAccountRepository;
import com.zenlocare.clinics.repository.BankTransactionRepository;
import jakarta.persistence.Column;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BankLedgerServiceTest {

    @Mock BankAccountRepository bankAccountRepository;
    @Mock BankTransactionRepository bankTransactionRepository;
    @InjectMocks BankLedgerService ledger;

    private final Hospital hospital = Hospital.builder().id(UUID.randomUUID()).build();
    private final Hospital otherHospital = Hospital.builder().id(UUID.randomUUID()).build();
    private final Invoice invoice = Invoice.builder().id(UUID.randomUUID()).invoiceNumber("INV-1")
            .hospital(hospital).build();

    private UUID account(Hospital owner) {
        UUID id = UUID.randomUUID();
        when(bankAccountRepository.findById(id)).thenReturn(Optional.of(
                BankAccount.builder().id(id).hospitalId(owner.getId()).build()));
        return id;
    }

    private BankTransaction written() {
        ArgumentCaptor<BankTransaction> row = ArgumentCaptor.forClass(BankTransaction.class);
        verify(bankTransactionRepository).save(row.capture());
        return row.getValue();
    }

    @Test
    void aPaymentIsCreditedAgainstTheInvoiceInItsOwnHospital() {
        UUID accountId = account(hospital);

        ledger.creditPaymentRequired(accountId, invoice, new BigDecimal("750.00"), "Payment — INV-1");

        BankTransaction row = written();
        assertEquals("CREDIT", row.getType());
        assertEquals(hospital.getId(), row.getHospitalId());
        assertEquals(accountId, row.getBankAccountId());
        assertEquals(new BigDecimal("750.00"), row.getAmount());
        assertEquals("INVOICE", row.getRelatedEntityType());
        assertEquals(invoice.getId(), row.getRelatedEntityId());
        assertEquals("INV-1", row.getReferenceNo());
        assertEquals("Payment — INV-1", row.getDescription());
    }

    @Test
    void aRefundIsDebitedAgainstTheInvoice() {
        UUID accountId = account(hospital);

        ledger.debitPayment(accountId, invoice, new BigDecimal("120.00"), "Refund — INV-1");

        BankTransaction row = written();
        assertEquals("DEBIT", row.getType());
        assertEquals("INVOICE", row.getRelatedEntityType());
        assertEquals(invoice.getId(), row.getRelatedEntityId());
        assertEquals(hospital.getId(), row.getHospitalId());
    }

    @Test
    void anotherHospitalsAccountIsRefusedOnEveryWrite() {
        UUID foreign = account(otherHospital);
        BigDecimal amount = new BigDecimal("100.00");

        assertThrows(BadRequestException.class, () -> ledger.creditPaymentRequired(foreign, invoice, amount, "x"));
        assertThrows(BadRequestException.class, () -> ledger.debitPayment(foreign, invoice, amount, "x"));
        assertThrows(BadRequestException.class,
                () -> ledger.creditAdvance(foreign, hospital.getId(), UUID.randomUUID(), "ADV-1", amount));
        assertThrows(BadRequestException.class, () -> ledger.requireAccount(foreign, hospital.getId()));
        verify(bankTransactionRepository, never()).save(any());
    }

    @Test
    void anUnknownAccountFailsInsteadOfSkippingTheEntry() {
        UUID unknown = UUID.randomUUID();
        when(bankAccountRepository.findById(unknown)).thenReturn(Optional.empty());

        BadRequestException e = assertThrows(BadRequestException.class,
                () -> ledger.creditPaymentRequired(unknown, invoice, BigDecimal.TEN, "x"));
        assertEquals("Bank account not found for this hospital", e.getMessage());
        assertThrows(BadRequestException.class,
                () -> ledger.creditAdvance(unknown, hospital.getId(), UUID.randomUUID(), "ADV-1", BigDecimal.TEN));
        verify(bankTransactionRepository, never()).save(any());
    }

    @Test
    void anInvoiceWithNoHospitalMatchesNoAccount() {
        UUID accountId = account(hospital);
        Invoice orphan = Invoice.builder().id(UUID.randomUUID()).invoiceNumber("INV-2").build();

        assertThrows(BadRequestException.class,
                () -> ledger.creditPaymentRequired(accountId, orphan, BigDecimal.TEN, "x"));
        verify(bankTransactionRepository, never()).save(any());
    }

    @Test
    void anAdvanceIsWrittenAsAPatientAdvanceWithItsIdAndReceiptNumber() {
        UUID accountId = account(hospital);
        UUID advanceId = UUID.randomUUID();

        ledger.creditAdvance(accountId, hospital.getId(), advanceId, "1001-ADV-42-001", new BigDecimal("5000.00"));

        BankTransaction row = written();
        assertEquals("CREDIT", row.getType());
        assertEquals("PATIENT_ADVANCE", row.getRelatedEntityType());
        assertEquals(advanceId, row.getRelatedEntityId());
        assertEquals("1001-ADV-42-001", row.getReferenceNo());
        assertEquals("Advance — 1001-ADV-42-001", row.getDescription());
        assertEquals(hospital.getId(), row.getHospitalId());
        assertEquals(new BigDecimal("5000.00"), row.getAmount());
    }

    /** The database assigns bank_transactions.gstin; HMS may map it read-only at most. */
    @Test
    void theLedgerEntityNeverWritesTheGstinColumn() {
        for (Field field : BankTransaction.class.getDeclaredFields()) {
            Column column = field.getAnnotation(Column.class);
            String name = column != null && !column.name().isEmpty() ? column.name() : field.getName();
            if (name.equalsIgnoreCase("gstin")) {
                assertNotNull(column, "gstin must be mapped read-only");
                assertFalse(column.insertable(), "gstin must not be inserted by HMS");
                assertFalse(column.updatable(), "gstin must not be updated by HMS");
            }
        }
    }
}
