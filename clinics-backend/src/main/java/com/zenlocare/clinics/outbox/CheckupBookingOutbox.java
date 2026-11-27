package com.zenlocare.clinics.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zenlocare.clinics.entity.Appointment;
import com.zenlocare.clinics.entity.User;
import com.zenlocare.clinics.integration.LabsClient;
import com.zenlocare.clinics.integration.dto.LabsCheckupBookingRequest;
import com.zenlocare.clinics.integration.dto.LabsCheckupBookingResponse;
import com.zenlocare.clinics.security.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Books the Labs health checkup for an appointment with a package — after the appointment committed.
 * The idempotency key is the appointment id ({@code hms-appointment-checkup:<id>}), so a retried call can
 * never book twice; the booking id Labs returns is written to {@code appointments.checkup_booking_id}.
 */
@Component
@RequiredArgsConstructor
public class CheckupBookingOutbox implements OutboxDispatcher {

    public static final String KIND = "labs.checkup-booking";

    private final OutboxService outbox;
    private final LabsClient labsClient;
    private final JwtUtil jwtUtil;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /** What the retry job needs to call Labs as the booking user, without storing any credential. */
    public record Payload(LabsCheckupBookingRequest booking, String userEmail, String userRole) {}

    @Override
    public String kind() {
        return KIND;
    }

    /** Called inside the appointment's transaction: the outbox row commits with the appointment. */
    public void enqueue(Appointment appointment, LabsCheckupBookingRequest booking, User createdBy, String callerJwt) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(new Payload(booking, createdBy.getEmail(),
                    createdBy.getRole() != null ? createdBy.getRole().getName() : null));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise checkup booking", e);
        }
        UUID hospitalId = appointment.getHospital().getId();
        String key = "hms-appointment-checkup:" + appointment.getId();
        outbox.enqueue(hospitalId, KIND, appointment.getId(), key, payload,
                rowId -> outbox.deliverNow(rowId, callerJwt));
    }

    @Override
    public void deliver(OutboxService.OutboxRow row, String bearerToken) {
        Payload payload;
        try {
            payload = objectMapper.readValue(row.payload(), Payload.class);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Unreadable checkup booking payload", e);
        }
        String jwt = bearerToken != null ? bearerToken
                : jwtUtil.generateToken(payload.userEmail(), payload.userRole(), row.hospitalId().toString());
        LabsCheckupBookingResponse created = labsClient.createHealthCheckupBooking(payload.booking(), jwt, row.idempotencyKey());
        if (created == null || created.getId() == null) {
            throw new IllegalStateException("Labs returned no booking id for the checkup");
        }
        jdbc.update("UPDATE appointments SET checkup_booking_id = ? WHERE id = ? AND checkup_booking_id IS NULL",
                created.getId(), row.aggregateId());
    }
}
