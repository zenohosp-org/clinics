package com.zenlocare.clinics.repository;

import com.zenlocare.clinics.entity.PatientAdvance;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PatientAdvanceRepository extends JpaRepository<PatientAdvance, UUID> {

    List<PatientAdvance> findByPatient_Id(Integer patientId);

    // Floating registration advances — not yet linked to any admission
    List<PatientAdvance> findByPatient_IdAndAdmission_IdIsNullAndAppliedFalse(Integer patientId);

    List<PatientAdvance> findByAdmission_Id(UUID admissionId);

    List<PatientAdvance> findByAdmission_IdAndAppliedFalse(UUID admissionId);

    /**
     * The admission's unapplied advances, row-locked in a fixed order (oldest first, id as tie-break) so
     * two bills settling against the same advances at once take turns instead of both consuming them.
     */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT a FROM PatientAdvance a WHERE a.admission.id = :admissionId "
            + "AND a.applied = false ORDER BY a.createdAt ASC, a.id ASC")
    List<PatientAdvance> findUnappliedForUpdate(@org.springframework.data.repository.query.Param("admissionId") UUID admissionId);

    /** Idempotency lookup (IdempotentWrites): the advance a client's key already collected on this admission. */
    java.util.Optional<PatientAdvance> findByAdmission_IdAndClientRequestId(UUID admissionId, String clientRequestId);
}
