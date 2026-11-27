package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.*;
import com.zenlocare.clinics.exception.ConflictException;
import com.zenlocare.clinics.repository.AdmissionRepository;
import com.zenlocare.clinics.repository.PatientAdvanceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PatientAdvanceServiceSettlementTest {

    @Mock PatientAdvanceRepository repo;
    @Mock AdmissionRepository admissionRepository;
    @Mock BankLedgerService bankLedgerService;
    @Mock HmsNumbers numbers;
    @InjectMocks PatientAdvanceService service;

    private final UUID admissionId = UUID.randomUUID();
    private final UUID invoiceId = UUID.randomUUID();

    private PatientAdvance advance(String amount, String applied) {
        return PatientAdvance.builder().id(UUID.randomUUID()).amount(new BigDecimal(amount))
                .appliedAmount(new BigDecimal(applied)).applied(false).build();
    }

    @Test
    void advancesAreLockedAndConsumedOldestFirst() {
        PatientAdvance a = advance("3000.00", "0"), b = advance("5000.00", "1000.00");
        when(repo.findUnappliedForUpdate(admissionId)).thenReturn(List.of(a, b));

        service.markAdvancesApplied(admissionId, invoiceId, new BigDecimal("5000.00"));

        assertTrue(a.getApplied());
        assertEquals(new BigDecimal("3000.00"), a.getAppliedAmount());
        assertFalse(b.getApplied());
        assertEquals(new BigDecimal("3000.00"), b.getAppliedAmount());
        assertEquals(invoiceId, b.getAppliedInvoiceId());
        verify(repo, never()).findByAdmission_IdAndAppliedFalse(any());
    }

    @Test
    void aRetryForTheSameInvoiceIsANoOp() {
        PatientAdvance a = advance("3000.00", "1000.00");
        a.setAppliedInvoiceId(invoiceId);
        when(repo.findUnappliedForUpdate(admissionId)).thenReturn(List.of(a));
        when(repo.findByAdmission_Id(admissionId)).thenReturn(List.of(a));

        service.markAdvancesApplied(admissionId, invoiceId, new BigDecimal("1000.00"));

        verify(repo, never()).save(any());
    }

    @Test
    void aBillClaimingMoreAdvanceThanTheAdmissionHoldsIsRefused() {
        when(repo.findUnappliedForUpdate(admissionId)).thenReturn(List.of(advance("1000.00", "0")));
        when(repo.findByAdmission_Id(admissionId)).thenReturn(List.of());

        ConflictException e = assertThrows(ConflictException.class,
                () -> service.markAdvancesApplied(admissionId, invoiceId, new BigDecimal("1500.00")));
        assertTrue(e.getMessage().contains("₹1000.00 left"), e.getMessage());
    }

    @Test
    void reSavingABillWhoseAdvancesAreFullyAppliedIsFine() {
        PatientAdvance done = advance("1000.00", "1000.00");
        done.setApplied(true);
        done.setAppliedInvoiceId(invoiceId);
        when(repo.findUnappliedForUpdate(admissionId)).thenReturn(List.of());
        when(repo.findByAdmission_Id(admissionId)).thenReturn(List.of(done));

        assertDoesNotThrow(() -> service.markAdvancesApplied(admissionId, invoiceId, new BigDecimal("1000.00")));
    }

    @Test
    void linkingSeesTheUncommittedAdmissionBecauseItJoinsTheTransaction() throws Exception {
        Admission admission = Admission.builder().id(admissionId).build();
        when(admissionRepository.findById(admissionId)).thenReturn(Optional.of(admission));
        PatientAdvance floating = advance("500.00", "0");
        when(repo.findByPatient_IdAndAdmission_IdIsNullAndAppliedFalse(7)).thenReturn(List.of(floating));

        service.linkRegistrationAdvancesToAdmission(7, admissionId);

        assertSame(admission, floating.getAdmission());
        for (String method : new String[] {"linkRegistrationAdvancesToAdmission", "markAdvancesApplied", "createAdmissionAdvance"}) {
            Transactional tx = java.util.Arrays.stream(PatientAdvanceService.class.getMethods())
                    .filter(m -> m.getName().equals(method)).findFirst().orElseThrow().getAnnotation(Transactional.class);
            assertNotNull(tx, method);
            assertEquals(Propagation.REQUIRED, tx.propagation(), method + " must join the caller's transaction");
        }
    }

    @Test
    void anAdvanceOnADischargedAdmissionIsRefused() {
        Admission discharged = Admission.builder().id(admissionId).status(AdmissionStatus.DISCHARGED)
                .hospital(Hospital.builder().id(UUID.randomUUID()).build()).build();
        when(admissionRepository.findById(admissionId)).thenReturn(Optional.of(discharged));

        assertThrows(ConflictException.class, () -> service.createAdmissionAdvance(admissionId,
                new BigDecimal("100.00"), "Cash", null, null, "Desk", "key-0123456789abcdef"));
        assertThrows(com.zenlocare.clinics.exception.BadRequestException.class, () -> service.createAdmissionAdvance(
                admissionId, BigDecimal.ZERO, "Cash", null, null, "Desk", "key-0123456789abcdef"));
        verify(repo, never()).save(any());
    }
}
