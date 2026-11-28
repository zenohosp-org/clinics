package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.*;
import com.zenlocare.clinics.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Patient advances (money received before the bill). Every write here JOINS the caller's transaction:
 * an advance, its receipt number and its ledger entry are one commit, and a bill that settles against
 * advances marks them applied in the bill's own transaction — nothing runs in REQUIRES_NEW, nothing is
 * caught and logged.
 */
@Transactional(readOnly = true)
@Service
@RequiredArgsConstructor
public class PatientAdvanceService {

    private final PatientAdvanceRepository patientAdvanceRepository;
    private final PatientRepository patientRepository;
    private final HospitalRepository hospitalRepository;
    private final AdmissionRepository admissionRepository;
    private final BankLedgerService bankLedgerService;
    private final HmsNumbers numbers;

    // Called from PatientService when patient is registered and advance is collected
    @Transactional
    public PatientAdvance createRegistrationAdvance(Integer patientId, UUID hospitalId,
                                                     BigDecimal amount, String paymentMethod, String notes) {
        Patient patient = patientRepository.findById(patientId)
                .orElseThrow(() -> new RuntimeException("Patient not found"));
        Hospital hospital = hospitalRepository.findById(hospitalId)
                .orElseThrow(() -> new RuntimeException("Hospital not found"));

        PatientAdvance advance = PatientAdvance.builder()
                .hospital(hospital)
                .patient(patient)
                .amount(amount)
                .paymentMethod(paymentMethod)
                .source(PatientAdvanceSource.REGISTRATION)
                .notes(notes)
                .receiptNumber(numbers.receiptNumber(hospital))
                .build();
        PatientAdvance saved = patientAdvanceRepository.save(advance);
        // Money taken at registration reaches the books too (it did not): no account is named at the desk, so
        // it is queued for the default account of the hospital-services GSTIN.
        bankLedgerService.creditAdvance(null, hospitalId, saved.getId(), saved.getReceiptNumber(), amount, paymentMethod);
        return saved;
    }

    /**
     * An admission advance collected at the desk. {@code clientRequestId} is the client's Idempotency-Key:
     * stored on the row under a unique index, so a retried request returns this advance (via
     * IdempotentWrites in the controller) instead of collecting twice.
     */
    @Transactional
    public PatientAdvance createAdmissionAdvance(UUID admissionId, BigDecimal amount,
                                                  String paymentMethod, UUID bankAccountId,
                                                  String notes, String collectedBy, String clientRequestId) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new com.zenlocare.clinics.exception.BadRequestException("Advance amount must be positive");
        }
        Admission admission = admissionRepository.findById(admissionId)
                .orElseThrow(() -> new RuntimeException("Admission not found"));
        if (admission.getStatus() != AdmissionStatus.ADMITTED) {
            throw new com.zenlocare.clinics.exception.ConflictException(
                    "Advances can only be collected on an active admission");
        }
        Patient patient = admission.getPatient();
        UUID hospitalId = admission.getHospital().getId();
        // Before the advance is saved: it must not name an account that is unknown or another hospital's.
        if (bankAccountId != null) {
            bankLedgerService.requireAccount(bankAccountId, hospitalId);
        }

        String receiptNumber = numbers.receiptNumber(admission.getHospital());
        PatientAdvance advance = PatientAdvance.builder()
                .hospital(admission.getHospital())
                .patient(patient)
                .admission(admission)
                .amount(amount)
                .paymentMethod(paymentMethod)
                .bankAccountId(bankAccountId)
                .source(PatientAdvanceSource.ADMISSION)
                .notes(notes)
                .receiptNumber(receiptNumber)
                .collectedBy(collectedBy)
                .clientRequestId(clientRequestId)
                .build();
        PatientAdvance saved = patientAdvanceRepository.save(advance);

        // Same transaction as the advance: a ledger failure refuses the receipt instead of leaving an
        // advance that looks banked with no entry behind it. No account named: queued for the default account.
        bankLedgerService.creditAdvance(bankAccountId, hospitalId, saved.getId(), receiptNumber, amount, paymentMethod);
        return saved;
    }

    /**
     * Links the patient's floating registration advances to a new admission. Joins the admission's
     * transaction: it must see the uncommitted admission (a REQUIRES_NEW transaction could not, so
     * registration advances never reached IPD bills), and if linking fails the admission fails with it.
     */
    @Transactional
    public void linkRegistrationAdvancesToAdmission(Integer patientId, UUID admissionId) {
        Admission admission = admissionRepository.findById(admissionId)
                .orElseThrow(() -> new RuntimeException("Admission not found"));
        List<PatientAdvance> floating = patientAdvanceRepository
                .findByPatient_IdAndAdmission_IdIsNullAndAppliedFalse(patientId);
        floating.forEach(a -> {
            a.setAdmission(admission);
            patientAdvanceRepository.save(a);
        });
    }

    public List<PatientAdvance> listByAdmission(UUID admissionId) {
        return patientAdvanceRepository.findByAdmission_Id(admissionId);
    }

    public List<PatientAdvance> listByPatient(Integer patientId) {
        return patientAdvanceRepository.findByPatient_Id(patientId);
    }

    public BigDecimal totalByAdmission(UUID admissionId) {
        return patientAdvanceRepository.findByAdmission_Id(admissionId).stream()
                .map(a -> a.getAmount() != null ? a.getAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Marks the admission's advances as applied to a settled invoice, oldest first, up to
     * {@code appliedTotal}. Joins the invoice's transaction and row-locks the advances in a fixed order
     * (FOR UPDATE), so two bills settling at once take turns and a failure rolls the settlement back.
     *
     * <p>Bookkeeping: {@code available = amount − appliedAmount}; an advance already booked against THIS
     * invoice is skipped (a retry is a no-op); {@code applied} becomes true only when fully consumed.
     * Refuses when the invoice's advance exceeds what the admission's advances still hold.
     */
    @Transactional
    public void markAdvancesApplied(UUID admissionId, UUID invoiceId, BigDecimal appliedTotal) {
        if (appliedTotal == null || appliedTotal.compareTo(BigDecimal.ZERO) <= 0) return;

        List<PatientAdvance> advances = patientAdvanceRepository.findUnappliedForUpdate(admissionId);
        BigDecimal remaining = appliedTotal;

        for (PatientAdvance adv : advances) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) break;
            if (invoiceId.equals(adv.getAppliedInvoiceId())) continue;

            BigDecimal advAmount     = adv.getAmount()        != null ? adv.getAmount()        : BigDecimal.ZERO;
            BigDecimal alreadyUsed   = adv.getAppliedAmount() != null ? adv.getAppliedAmount() : BigDecimal.ZERO;
            BigDecimal available     = advAmount.subtract(alreadyUsed);
            if (available.compareTo(BigDecimal.ZERO) <= 0) continue;

            BigDecimal use = remaining.min(available);
            adv.setAppliedAmount(alreadyUsed.add(use));
            adv.setAppliedInvoiceId(invoiceId);
            adv.setApplied(adv.getAppliedAmount().compareTo(advAmount) >= 0);
            patientAdvanceRepository.save(adv);
            remaining = remaining.subtract(use);
        }
        // A re-save of a bill whose advances are already fully applied finds nothing left — that is fine.
        boolean bookedBefore = remaining.compareTo(BigDecimal.ZERO) > 0
                && patientAdvanceRepository.findByAdmission_Id(admissionId).stream()
                        .anyMatch(a -> invoiceId.equals(a.getAppliedInvoiceId()));
        if (remaining.compareTo(BigDecimal.ZERO) > 0 && !bookedBefore) {
            throw new com.zenlocare.clinics.exception.ConflictException(
                    "The bill applies ₹" + appliedTotal + " of advances but the admission's advances have only ₹"
                            + appliedTotal.subtract(remaining) + " left to apply. Reload the bill and try again.");
        }
    }

    public PatientAdvanceDTO toDTO(PatientAdvance a) {
        return PatientAdvanceDTO.builder()
                .id(a.getId().toString())
                .amount(a.getAmount())
                .paymentMethod(a.getPaymentMethod())
                .source(a.getSource().name())
                .receiptNumber(a.getReceiptNumber())
                .notes(a.getNotes())
                .applied(a.getApplied())
                .appliedAmount(a.getAppliedAmount())
                .collectedBy(a.getCollectedBy())
                .createdAt(a.getCreatedAt())
                .build();
    }

    // DTO returned by API
    @lombok.Data
    @lombok.Builder
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class PatientAdvanceDTO {
        private String id;
        private java.math.BigDecimal amount;
        private String paymentMethod;
        private String source;
        private String receiptNumber;
        private String notes;
        private Boolean applied;
        private java.math.BigDecimal appliedAmount;
        private String collectedBy;
        private java.time.LocalDateTime createdAt;
    }
}
