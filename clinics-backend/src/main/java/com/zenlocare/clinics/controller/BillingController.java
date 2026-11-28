package com.zenlocare.clinics.controller;

import com.zenlocare.clinics.dto.InvoiceDTO;
import com.zenlocare.clinics.dto.InvoiceRequest;
import com.zenlocare.clinics.dto.SmartBillingSuggestion;
import com.zenlocare.clinics.entity.Invoice;
import com.zenlocare.clinics.entity.User;
import com.zenlocare.clinics.service.InvoiceService;
import com.zenlocare.clinics.service.PatientAdvanceService;
import com.zenlocare.clinics.service.PatientAdvanceService.PatientAdvanceDTO;
import com.zenlocare.clinics.service.SmartBillingService;
import com.zenlocare.clinics.shared.IdempotentWrites;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.zenlocare.clinics.security.RecordOwnership;
import com.zenlocare.clinics.entity.Admission;
import com.zenlocare.clinics.entity.InvoiceItem;
import com.zenlocare.clinics.entity.Patient;

@Slf4j
@RestController
@RequestMapping("/api/billing")
@RequiredArgsConstructor
public class BillingController {

    private final RecordOwnership ownership;

    private final SmartBillingService smartBillingService;
    private final InvoiceService invoiceService;
    private final com.zenlocare.clinics.service.BillingUnits billingUnits;
    private final PatientAdvanceService patientAdvanceService;
    private final com.zenlocare.clinics.repository.InvoicePaymentRepository invoicePaymentRepository;
    private final com.zenlocare.clinics.repository.PatientAdvanceRepository patientAdvanceRepository;

    /** Every money write below requires the client's {@code Idempotency-Key} (400 without it). */
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    @GetMapping("/smart-suggestions")
    public ResponseEntity<SmartBillingSuggestion> getSuggestions(
            @RequestParam Integer patientId,
            @RequestParam(required = false) UUID admissionId) {
        ownership.require(Patient.class, patientId);
        ownership.require(Admission.class, admissionId);
        return ResponseEntity.ok(smartBillingService.getSuggestions(patientId, admissionId));
    }

    @GetMapping("/patient/{patientId}/invoices")
    public ResponseEntity<List<InvoiceDTO>> getPatientInvoices(@PathVariable Integer patientId) {
        ownership.require(Patient.class, patientId);
        return ResponseEntity.ok(invoiceService.getPatientInvoices(patientId));
    }

    /**
     * Idempotent by nature: a bill already PAID/SETTLED is returned as is, so the key is required only for
     * uniformity with the other money endpoints and so a retried click behaves like the first.
     */
    @PatchMapping("/invoices/{id}/pay")
    public ResponseEntity<Invoice> markAsPaid(
            @PathVariable UUID id,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody(required = false) Map<String, String> body,
            @AuthenticationPrincipal User user) {
        ownership.require(Invoice.class, id);
        IdempotentWrites.requireKey(idempotencyKey);
        UUID bankAccountId = (body != null && body.get("bankAccountId") != null)
                ? UUID.fromString(body.get("bankAccountId")) : null;
        return ResponseEntity.ok(invoiceService.markAsPaid(id, bankAccountId, user));
    }

    @GetMapping("/admissions/{admissionId}/invoice")
    public ResponseEntity<InvoiceDTO> getAdmissionInvoice(@PathVariable UUID admissionId) {
        ownership.require(Admission.class, admissionId);
        return invoiceService.getAdmissionInvoice(admissionId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.noContent().build());
    }

    /** Bills issued separately for this stay by a service line with its own GSTIN. */
    @GetMapping("/admissions/{admissionId}/separate-bills")
    public ResponseEntity<List<InvoiceDTO>> getSeparateBills(@PathVariable UUID admissionId) {
        ownership.require(Admission.class, admissionId);
        return ResponseEntity.ok(invoiceService.getSeparateBillsForAdmission(admissionId));
    }

    /** Service lines (LAB, RADIOLOGY…) that issue their own bills in the caller's hospital. */
    @GetMapping("/separate-service-lines")
    public ResponseEntity<List<String>> getSeparateServiceLines(@AuthenticationPrincipal User user) {
        if (user == null || user.getHospital() == null) return ResponseEntity.ok(List.of());
        return ResponseEntity.ok(billingUnits.separateServiceLines(user.getHospital().getId()));
    }

    @PutMapping("/invoices/{id}/finalize")
    public ResponseEntity<InvoiceDTO> finalizeIPDInvoice(
            @PathVariable UUID id, 
            @RequestBody InvoiceRequest req,
            @AuthenticationPrincipal User user) {
        ownership.require(Invoice.class, id);
        try {
            return ResponseEntity.ok(invoiceService.finalizeIPDInvoice(id, req, user));
        } catch (RuntimeException e) {
            // A GST refusal from the database carries the reason the user must see (422 via the handler).
            if (com.zenlocare.clinics.service.GstBillingGuard.gstNotConfigured(e) != null) throw e;
            // A business refusal reaches the user with its reason (the modal shows response.data.message);
            // anything else is a real failure: the global handler logs it with an error id and answers 500.
            if (com.zenlocare.clinics.exception.GlobalExceptionHandler.isUserFacing(e)) {
                log.warn("finalizeIPDInvoice refused for invoiceId={}: {}", id, e.getMessage());
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, e.getMessage());
            }
            throw e;
        }
    }

    @GetMapping("/invoices/{id}/detail")
    public ResponseEntity<InvoiceDTO> getInvoiceDetail(@PathVariable UUID id) {
        ownership.require(Invoice.class, id);
        try {
            return ResponseEntity.ok(invoiceService.getInvoiceDetail(id));
        } catch (RuntimeException e) {
            return ResponseEntity.notFound().build();
        }
    }

    /** Writes the bill's running estimate (invoices.estimated_total) only — never its total. */
    @PatchMapping("/invoices/{id}/estimate")
    public ResponseEntity<Void> updateEstimate(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        ownership.require(Invoice.class, id);
        BigDecimal estimate;
        try {
            estimate = new BigDecimal(body.getOrDefault("total", "0").toString());
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().build();
        }
        invoiceService.updateEstimatedTotal(id, estimate);
        return ResponseEntity.ok().build();
    }

    // ── Advance endpoints ──────────────────────────────────────────────────────

    @GetMapping("/admissions/{admissionId}/advances")
    public ResponseEntity<List<PatientAdvanceDTO>> getAdvancesForAdmission(@PathVariable UUID admissionId) {
        ownership.require(Admission.class, admissionId);
        return ResponseEntity.ok(
                patientAdvanceService.listByAdmission(admissionId)
                        .stream().map(patientAdvanceService::toDTO)
                        .collect(java.util.stream.Collectors.toList())
        );
    }

    @PostMapping("/admissions/{admissionId}/advances")
    public ResponseEntity<PatientAdvanceDTO> createAdmissionAdvance(
            @PathVariable UUID admissionId,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody AdvanceRequest req) {
        ownership.require(Admission.class, admissionId);
        String key = IdempotentWrites.requireKey(idempotencyKey);
        return ResponseEntity.ok(patientAdvanceService.toDTO(IdempotentWrites.create(
                () -> patientAdvanceRepository.findByAdmission_IdAndClientRequestId(admissionId, key),
                () -> patientAdvanceService.createAdmissionAdvance(
                        admissionId, req.getAmount(), req.getPaymentMethod(),
                        req.getBankAccountId(), req.getNotes(), req.getCollectedBy(), key))));
    }

    @Data
    public static class AdvanceRequest {
        private BigDecimal amount;
        private String paymentMethod;
        private UUID bankAccountId;
        private String notes;
        private String collectedBy;
    }

    @PostMapping("/invoices/{id}/payments")
    public ResponseEntity<InvoiceDTO> collectPayment(
            @PathVariable UUID id,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody PaymentRequest req,
            @AuthenticationPrincipal User user) {
        ownership.require(Invoice.class, id);
        String key = IdempotentWrites.requireKey(idempotencyKey);
        try {
            return ResponseEntity.ok(IdempotentWrites.create(
                    () -> invoicePaymentRepository.findByInvoice_IdAndClientRequestId(id, key)
                            .map(p -> invoiceService.getInvoiceDetail(id)),
                    () -> invoiceService.collectPayment(
                            id, req.getAmount(), req.getPaymentMethod(),
                            req.getBankAccountId(), req.getCollectedBy(), user, key)));
        } catch (RuntimeException e) {
            if (com.zenlocare.clinics.service.GstBillingGuard.gstNotConfigured(e) != null) throw e;
            if (e instanceof com.zenlocare.clinics.exception.ConflictException) throw e;
            if (com.zenlocare.clinics.exception.GlobalExceptionHandler.isUserFacing(e)) {
                log.warn("collectPayment refused for invoiceId={}: {}", id, e.getMessage());
            } else {
                log.error("collectPayment failed for invoiceId={}", id, e);
            }
            String message = com.zenlocare.clinics.exception.GlobalExceptionHandler.isUserFacing(e)
                    ? e.getMessage()
                    : "Could not collect the payment. Please try again.";
            return ResponseEntity.badRequest().body(InvoiceDTO.builder().notes(message).build());
        }
    }

    @Data
    public static class PaymentRequest {
        private BigDecimal amount;
        private String paymentMethod;
        private UUID bankAccountId;
        private String collectedBy;
    }

    @PostMapping("/invoices/{id}/collect")
    public ResponseEntity<InvoiceDTO> collectAndSave(
            @PathVariable UUID id,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody CollectAndSaveRequest req,
            @AuthenticationPrincipal User user) {
        ownership.require(Invoice.class, id);
        String key = IdempotentWrites.requireKey(idempotencyKey);
        try {
            return ResponseEntity.ok(IdempotentWrites.create(
                    () -> invoicePaymentRepository.findByInvoice_IdAndClientRequestId(id, key)
                            .map(p -> invoiceService.getInvoiceDetail(id)),
                    () -> invoiceService.collectAndSave(
                            id, req,
                            req.getAmount(), req.getPaymentMethod(),
                            req.getBankAccountId(), req.getCollectedBy(), user, key)));
        } catch (RuntimeException e) {
            if (com.zenlocare.clinics.service.GstBillingGuard.gstNotConfigured(e) != null) throw e;
            if (e instanceof com.zenlocare.clinics.exception.ConflictException) throw e;
            if (com.zenlocare.clinics.exception.GlobalExceptionHandler.isUserFacing(e)) {
                log.warn("collectAndSave refused for invoiceId={}: {}", id, e.getMessage());
            } else {
                log.error("collectAndSave failed for invoiceId={}", id, e);
            }
            String message = com.zenlocare.clinics.exception.GlobalExceptionHandler.isUserFacing(e)
                    ? e.getMessage()
                    : "Could not collect the payment. Please try again.";
            return ResponseEntity.badRequest().body(
                    InvoiceDTO.builder().notes(message).build());
        }
    }

    @Data
    public static class CollectAndSaveRequest extends InvoiceRequest {
        // paymentMethod and bankAccountId are inherited from InvoiceRequest
        private BigDecimal amount;
        private String collectedBy;
    }

    @PatchMapping("/invoices/{invoiceId}/items/{itemId}/waive")
    public ResponseEntity<InvoiceDTO> waiveItem(
            @PathVariable UUID invoiceId,
            @PathVariable UUID itemId,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal User user) {
        ownership.require(Invoice.class, invoiceId);
        ownership.require(InvoiceItem.class, itemId);
        BigDecimal amount = new BigDecimal(body.getOrDefault("waiverAmount", "0").toString());
        String reason = (String) body.getOrDefault("waiverReason", "");
        try {
            return ResponseEntity.ok(invoiceService.applyWaiver(invoiceId, itemId, amount, reason, user));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().build();
        }
    }
}
