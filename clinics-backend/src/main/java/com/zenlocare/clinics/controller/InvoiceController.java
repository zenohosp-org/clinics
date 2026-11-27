package com.zenlocare.clinics.controller;

import com.zenlocare.clinics.dto.InvoiceDTO;
import com.zenlocare.clinics.entity.Invoice;
import com.zenlocare.clinics.service.InvoiceService;
import com.zenlocare.clinics.dto.InvoiceRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.zenlocare.clinics.security.RecordOwnership;
import com.zenlocare.clinics.entity.Appointment;

@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class InvoiceController {

    private final RecordOwnership ownership;

    private final InvoiceService invoiceService;

    private final com.zenlocare.clinics.repository.InvoiceRepository invoiceRepository;

    /**
     * Creates a bill. Requires {@code Idempotency-Key}; a retry with the same key returns the bill it
     * created. The internal invoice number is assigned by the server (a number in the body is ignored).
     * Transitional: a peer app that sends its own deterministic {@code invoiceNumber} but no header yet
     * (OTM's walk-in push today) is keyed by that number, so its retries still deduplicate; remove once OTM
     * sends the header.
     */
    @PostMapping
    public ResponseEntity<Invoice> createInvoice(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody com.zenlocare.clinics.dto.InvoiceRequest request) {
        String key = idempotencyKey == null && request.getInvoiceNumber() != null && !request.getInvoiceNumber().isBlank()
                ? com.zenlocare.clinics.shared.IdempotentWrites.requireKey("peer-invoice:" + request.getInvoiceNumber().trim())
                : com.zenlocare.clinics.shared.IdempotentWrites.requireKey(idempotencyKey);
        return ResponseEntity.ok(com.zenlocare.clinics.shared.IdempotentWrites.create(
                () -> invoiceRepository.findByHospital_IdAndClientRequestId(request.getHospitalId(), key),
                () -> invoiceService.createInvoice(request, key)));
    }

    @GetMapping("/hospital/{hospitalId}")
    public ResponseEntity<List<InvoiceDTO>> getHospitalInvoices(@PathVariable UUID hospitalId) {
        return ResponseEntity.ok(invoiceService.getHospitalInvoices(hospitalId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Invoice> getInvoice(@PathVariable UUID id) {
        ownership.require(Invoice.class, id);
        try {
            return ResponseEntity.ok(invoiceService.getInvoice(id));
        } catch (RuntimeException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/opd/paginated")
    public ResponseEntity<Map<String, Object>> getPaginatedOpd(
        @RequestParam UUID hospitalId,
        @RequestParam(defaultValue = "0")   int page,
        @RequestParam(defaultValue = "10")  int size,
        @RequestParam(defaultValue = "ALL") String status,
        @RequestParam(defaultValue = "")    String search
    ) {
        return ResponseEntity.ok(
            invoiceService.getPaginatedOpdInvoices(hospitalId, page, size, status, search)
        );
    }

    @GetMapping("/ipd/paginated")
    public ResponseEntity<Map<String, Object>> getPaginatedIpd(
        @RequestParam UUID hospitalId,
        @RequestParam(defaultValue = "0")    int page,
        @RequestParam(defaultValue = "10")   int size,
        @RequestParam(defaultValue = "ALL")  String status,
        @RequestParam(defaultValue = "")     String search
    ) {
        return ResponseEntity.ok(
            invoiceService.getPaginatedIpdInvoices(hospitalId, page, size, status, search)
        );
    }

    @GetMapping("/appointment/{appointmentId}")
    public ResponseEntity<InvoiceDTO> getInvoiceByAppointment(@PathVariable UUID appointmentId) {
        ownership.require(Appointment.class, appointmentId);
        return invoiceService.getInvoiceByAppointment(appointmentId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
