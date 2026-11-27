package com.zenlocare.clinics.service;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

/** Money never moves in its own REQUIRES_NEW transaction: a ledger write commits with the payment or not at all. */
class NoIsolatedMoneyTransactionsTest {

    @Test
    void noMoneyServiceDeclaresRequiresNew() {
        for (Class<?> type : new Class<?>[] {BankLedgerService.class, InvoiceService.class, PatientAdvanceService.class,
                AdmissionService.class, AppointmentService.class, BloodBankService.class}) {
            for (Method m : type.getDeclaredMethods()) {
                Transactional tx = m.getAnnotation(Transactional.class);
                if (tx != null) {
                    assertThat(tx.propagation()).as(type.getSimpleName() + "." + m.getName())
                            .isNotEqualTo(Propagation.REQUIRES_NEW);
                }
            }
        }
    }

    @Test
    void theIsolatedLedgerCreditIsGone() {
        assertThat(java.util.Arrays.stream(BankLedgerService.class.getMethods()).map(Method::getName))
                .doesNotContain("creditPayment").contains("creditPaymentRequired");
    }
}
