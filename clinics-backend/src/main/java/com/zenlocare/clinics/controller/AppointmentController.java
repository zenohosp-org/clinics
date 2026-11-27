package com.zenlocare.clinics.controller;

import com.zenlocare.clinics.dto.AppointmentConflictDto;
import com.zenlocare.clinics.dto.AppointmentDto;
import com.zenlocare.clinics.dto.AppointmentRequest;
import com.zenlocare.clinics.entity.Appointment;
import com.zenlocare.clinics.entity.User;
import com.zenlocare.clinics.service.AppointmentService;
import com.zenlocare.clinics.shared.IdempotentWrites;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.zenlocare.clinics.security.RecordOwnership;
import com.zenlocare.clinics.entity.Doctor;
import com.zenlocare.clinics.entity.Patient;

@RestController
@RequestMapping("/api/appointments")
@RequiredArgsConstructor
public class AppointmentController {

    private final RecordOwnership ownership;

    private final AppointmentService appointmentService;
    private final com.zenlocare.clinics.repository.InvoicePaymentRepository invoicePaymentRepository;

    @GetMapping("/paginated")
    public ResponseEntity<Page<AppointmentDto>> getPaginatedAppointments(
            @RequestParam UUID hospitalId,
            @RequestParam(required = false) UUID doctorId,
            @RequestParam(required = false, defaultValue = "ALL") String dateFilter,
            @RequestParam(required = false, defaultValue = "") String search,
            @PageableDefault(size = 10) Pageable pageable) {
        return ResponseEntity.ok(appointmentService.getPaginatedAppointments(
                hospitalId, doctorId, dateFilter, search, pageable));
    }

    @GetMapping("/hospital/{hospitalId}")
    public ResponseEntity<List<AppointmentDto>> getHospitalAppointments(
            @PathVariable UUID hospitalId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok(appointmentService.getAppointmentsByHospital(hospitalId, date));
    }

    @GetMapping("/doctor/{doctorId}")
    public ResponseEntity<List<AppointmentDto>> getDoctorAppointments(
            @PathVariable UUID doctorId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        ownership.require(Doctor.class, doctorId);
        return ResponseEntity.ok(appointmentService.getAppointmentsByDoctor(doctorId, date));
    }

    /**
     * Cross-app leave-conflict lookup for the People/HR service. Given a shared
     * {@code users.id} (the doctor's identity) and a date range, returns that
     * doctor's still-live appointments + followups so People can warn the admin
     * recording leave. hospitalId scopes the read to the caller's tenant.
     */
    @GetMapping("/by-doctor-user/{userId}")
    public ResponseEntity<List<AppointmentConflictDto>> getLeaveConflicts(
            @PathVariable UUID userId,
            @RequestParam UUID hospitalId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        ownership.require(User.class, userId);
        return ResponseEntity.ok(
                appointmentService.getLeaveConflictsForDoctorUser(userId, hospitalId, from, to));
    }

    @GetMapping("/patient/{patientId}")
    public ResponseEntity<List<AppointmentDto>> getPatientAppointments(@PathVariable Integer patientId) {
        ownership.require(Patient.class, patientId);
        return ResponseEntity.ok(appointmentService.getAppointmentsByPatient(patientId));
    }

    @GetMapping("/patient/{patientId}/past-doctors")
    public ResponseEntity<List<AppointmentDto>> getPastDoctors(
            @PathVariable Integer patientId,
            @RequestParam UUID hospitalId) {
        ownership.require(Patient.class, patientId);
        return ResponseEntity.ok(appointmentService.getPastDoctorsForPatient(patientId, hospitalId));
    }

    /**
     * Single-appointment lookup. The print-consultation page opens in
     * a new tab and only knows the appointment id from the URL, so it
     * uses this to hydrate the patient + doctor + hospital header on
     * the print sheet.
     */
    @GetMapping("/{id}")
    public ResponseEntity<AppointmentDto> getAppointmentById(@PathVariable UUID id) {
        ownership.require(Appointment.class, id);
        return ResponseEntity.ok(appointmentService.getAppointmentById(id));
    }

    @PostMapping
    public ResponseEntity<AppointmentDto> createAppointment(
            @RequestBody AppointmentRequest request,
            @AuthenticationPrincipal User currentUser) {
        return ResponseEntity.ok(appointmentService.createAppointment(request, currentUser.getId()));
    }

    /**
     * Edits and status changes may refund a paid bill (cancellation, no-show, doctor change). Those
     * requests must carry {@code Idempotency-Key} (the service refuses a refund without one); a retry with
     * the same key finds the refund row it already wrote and returns the appointment instead of refunding
     * again. Changes that move no money work with or without the header.
     */
    @PutMapping("/{id}")
    public ResponseEntity<AppointmentDto> updateAppointment(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AppointmentRequest request,
            @AuthenticationPrincipal User currentUser) {
        ownership.require(Appointment.class, id);
        String key = idempotencyKey == null ? null : IdempotentWrites.requireKey(idempotencyKey);
        return ResponseEntity.ok(replayingRefund(id, key,
                () -> appointmentService.updateAppointment(id, request, currentUser, key)));
    }

    @PutMapping("/{id}/status")
    public ResponseEntity<AppointmentDto> updateAppointmentStatus(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody AppointmentRequest request,
            @AuthenticationPrincipal User currentUser) {
        ownership.require(Appointment.class, id);
        String key = idempotencyKey == null ? null : IdempotentWrites.requireKey(idempotencyKey);
        return ResponseEntity.ok(replayingRefund(id, key,
                () -> appointmentService.updateAppointmentStatus(
                        id, request.getStatus(), request.getCancelledReason(),
                        request.getRefundMode(), request.getRefundBankAccountId(), currentUser, key)));
    }

    private AppointmentDto replayingRefund(UUID id, String key, java.util.function.Supplier<AppointmentDto> write) {
        if (key == null) return write.get();
        return IdempotentWrites.create(
                () -> invoicePaymentRepository.findByInvoice_Appointment_IdAndClientRequestId(id, key)
                        .map(p -> appointmentService.getAppointmentById(id)),
                write);
    }

    /**
     * Re-number today's queue from 1, in booking-time order. Returns how many
     * tokens were assigned so the UI can show "Renumbered N appointments".
     */
    @PostMapping("/refresh-tokens")
    public ResponseEntity<java.util.Map<String, Object>> refreshTokens(@RequestParam UUID hospitalId) {
        int count = appointmentService.refreshTokensForToday(hospitalId);
        return ResponseEntity.ok(java.util.Map.of("assigned", count));
    }
}
