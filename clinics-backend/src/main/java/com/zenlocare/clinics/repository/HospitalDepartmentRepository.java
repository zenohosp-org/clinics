package com.zenlocare.clinics.repository;

import com.zenlocare.clinics.entity.HospitalDepartment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HospitalDepartmentRepository extends JpaRepository<HospitalDepartment, UUID> {
    List<HospitalDepartment> findByHospitalIdOrderByTypeAscNameAsc(UUID hospitalId);
    List<HospitalDepartment> findByHospitalIdAndIsActiveTrueOrderByNameAsc(UUID hospitalId);
    Optional<HospitalDepartment> findByHospitalIdAndNameIgnoreCase(UUID hospitalId, String name);
}
