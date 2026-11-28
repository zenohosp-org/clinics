package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.Admission;
import com.zenlocare.clinics.entity.Hospital;
import com.zenlocare.clinics.entity.Patient;
import com.zenlocare.clinics.entity.PatientAdvance;
import com.zenlocare.clinics.exception.BadRequestException;
import com.zenlocare.clinics.repository.AdmissionRepository;
import com.zenlocare.clinics.repository.PatientAdvanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PatientAdvanceServiceLedgerTest {

    @Mock PatientAdvanceRepository patientAdvanceRepository;
    @Mock AdmissionRepository admissionRepository;
    @Mock BankLedgerService bankLedgerService;
    @Mock HmsNumbers numbers;
    @InjectMocks PatientAdvanceService service;

    private static final String KEY = "adv-key-0123456789abcdef";

    private final Hospital hospital = Hospital.builder().id(UUID.randomUUID()).numericCode("1001").build();
    private final Patient patient = Patient.builder().id(7).hospital(hospital).uhid("1001-20260101000042").build();
    private final Admission admission = Admission.builder().id(UUID.randomUUID()).hospital(hospital)
            .patient(patient).status(com.zenlocare.clinics.entity.AdmissionStatus.ADMITTED).build();
    private final UUID advanceId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(admissionRepository.findById(admission.getId())).thenReturn(Optional.of(admission));
        lenient().when(numbers.receiptNumber(hospital)).thenReturn("1001-ADV-2026-27-00001");
        // The database gives a saved advance its id.
        lenient().when(patientAdvanceRepository.save(any(PatientAdvance.class))).thenAnswer(call -> {
            PatientAdvance advance = call.getArgument(0);
            advance.setId(advanceId);
            return advance;
        });
    }

    @Test
    void anAdvanceIntoABankAccountIsPostedWithItsIdAndReceiptNumber() {
        PatientAdvance saved = service.createAdmissionAdvance(admission.getId(), new BigDecimal("5000.00"),
                "UPI", accountId, null, "Front desk", KEY);

        assertEquals("1001-ADV-2026-27-00001", saved.getReceiptNumber(), "receipt from the hospital's counter, not count+1");
        assertEquals(KEY, saved.getClientRequestId());
        verify(bankLedgerService).requireAccount(accountId, hospital.getId());
        verify(bankLedgerService).creditAdvance(accountId, hospital.getId(), advanceId,
                "1001-ADV-2026-27-00001", new BigDecimal("5000.00"), "UPI");
    }

    @Test
    void anAccountOfAnotherHospitalRefusesTheAdvanceBeforeItIsSaved() {
        doThrow(new BadRequestException("Bank account not found for this hospital"))
                .when(bankLedgerService).requireAccount(accountId, hospital.getId());

        assertThrows(BadRequestException.class, () -> service.createAdmissionAdvance(admission.getId(),
                new BigDecimal("5000.00"), "UPI", accountId, null, "Front desk", KEY));

        verify(patientAdvanceRepository, never()).save(any());
        verify(bankLedgerService, never()).creditAdvance(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aLedgerFailureFailsTheAdvance() {
        doThrow(new IllegalStateException("ledger down")).when(bankLedgerService)
                .creditAdvance(any(), any(), any(), any(), any(), any());

        assertThrows(IllegalStateException.class, () -> service.createAdmissionAdvance(admission.getId(),
                new BigDecimal("5000.00"), "UPI", accountId, null, "Front desk", KEY));
    }

    /** A cash advance names no account and still reaches the books (it wrote nothing): queued by the ledger. */
    @Test
    void aCashAdvanceStillReachesTheLedger() {
        service.createAdmissionAdvance(admission.getId(), new BigDecimal("500.00"), "Cash", null, null, "Front desk", KEY);

        verify(patientAdvanceRepository).save(any(PatientAdvance.class));
        verify(bankLedgerService, never()).requireAccount(any(), any());
        verify(bankLedgerService).creditAdvance(null, hospital.getId(), advanceId, "1001-ADV-2026-27-00001",
                new BigDecimal("500.00"), "Cash");
    }
}
