package com.zenlocare.clinics.repository;

import com.zenlocare.clinics.entity.BloodUnit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface BloodUnitRepository extends JpaRepository<BloodUnit, UUID> {

    Optional<BloodUnit> findByHospital_IdAndBagNumber(UUID hospitalId, String bagNumber);

    /**
     * Issues a bag exactly once: 1 when this call moved it from AVAILABLE/RESERVED to ISSUED, 0 when another
     * request already did (or it is in no issuable state). The version is bumped with the status, so the
     * caller refreshes its managed entity before writing the issuance fields.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query("""
        UPDATE BloodUnit u SET u.statusCode = 'ISSUED', u.version = u.version + 1
        WHERE u.id = :id AND u.hospital.id = :hospitalId AND u.statusCode IN ('AVAILABLE', 'RESERVED')
        """)
    int claimForIssue(@Param("id") UUID id, @Param("hospitalId") UUID hospitalId);

    long countByHospital_Id(UUID hospitalId);

    @Query("""
        SELECT u FROM BloodUnit u
        WHERE u.hospital.id = :hospitalId
          AND (:groupCode IS NULL OR u.bloodGroupCode = :groupCode)
          AND (:componentCode IS NULL OR u.componentCode = :componentCode)
          AND (:statusCode IS NULL OR u.statusCode = :statusCode)
        ORDER BY u.expiryDate ASC, u.createdAt DESC
        """)
    List<BloodUnit> filter(@Param("hospitalId") UUID hospitalId,
                           @Param("groupCode") String groupCode,
                           @Param("componentCode") String componentCode,
                           @Param("statusCode") String statusCode);

    /** Counts by (bloodGroupCode, componentCode) for AVAILABLE units —
     *  drives the stock dashboard's group × component matrix. */
    @Query("""
        SELECT u.bloodGroupCode, u.componentCode, COUNT(u)
        FROM BloodUnit u
        WHERE u.hospital.id = :hospitalId
          AND u.statusCode = 'AVAILABLE'
        GROUP BY u.bloodGroupCode, u.componentCode
        """)
    List<Object[]> stockMatrix(@Param("hospitalId") UUID hospitalId);

    @Query("""
        SELECT COUNT(u) FROM BloodUnit u
        WHERE u.hospital.id = :hospitalId
          AND u.statusCode = 'AVAILABLE'
          AND u.expiryDate <= :threshold
        """)
    long countExpiringSoon(@Param("hospitalId") UUID hospitalId,
                           @Param("threshold") LocalDate threshold);

    @Query("""
        SELECT u FROM BloodUnit u
        WHERE u.hospital.id = :hospitalId
          AND u.statusCode = 'AVAILABLE'
          AND u.expiryDate <= :threshold
        ORDER BY u.expiryDate ASC
        """)
    List<BloodUnit> findExpiringSoon(@Param("hospitalId") UUID hospitalId,
                                     @Param("threshold") LocalDate threshold);

    @Query("""
        SELECT COUNT(u) FROM BloodUnit u
        WHERE u.hospital.id = :hospitalId AND u.statusCode = :statusCode
        """)
    long countByStatus(@Param("hospitalId") UUID hospitalId,
                       @Param("statusCode") String statusCode);
}
