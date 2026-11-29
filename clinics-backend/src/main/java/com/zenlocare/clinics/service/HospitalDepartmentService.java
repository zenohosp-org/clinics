package com.zenlocare.clinics.service;

import com.zenlocare.clinics.dto.DepartmentDTO;
import com.zenlocare.clinics.dto.DepartmentRequest;
import com.zenlocare.clinics.entity.Hospital;
import com.zenlocare.clinics.entity.HospitalDepartment;
import com.zenlocare.clinics.exception.BadRequestException;
import com.zenlocare.clinics.exception.ConflictException;
import com.zenlocare.clinics.exception.ResourceNotFoundException;
import com.zenlocare.clinics.repository.HospitalDepartmentRepository;
import com.zenlocare.clinics.repository.HospitalRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Hospital (clinical) departments: Settings → Hospital Departments. See {@link HospitalDepartment}. */
@Transactional(readOnly = true)
@Service
@RequiredArgsConstructor
public class HospitalDepartmentService {

    private final HospitalDepartmentRepository repository;
    private final HospitalRepository hospitalRepository;

    public List<DepartmentDTO> getAll(UUID hospitalId) {
        return repository.findByHospitalIdOrderByTypeAscNameAsc(hospitalId).stream().map(this::toDTO).toList();
    }

    public List<DepartmentDTO> getActive(UUID hospitalId) {
        return repository.findByHospitalIdAndIsActiveTrueOrderByNameAsc(hospitalId).stream().map(this::toDTO).toList();
    }

    /** The department, which must belong to this hospital (a foreign or unknown id is the caller's mistake). */
    public HospitalDepartment require(UUID hospitalId, UUID departmentId) {
        HospitalDepartment dept = repository.findById(departmentId)
                .orElseThrow(() -> new BadRequestException("Hospital department not found"));
        if (dept.getHospital() == null || !dept.getHospital().getId().equals(hospitalId)) {
            throw new BadRequestException("Hospital department does not belong to this hospital");
        }
        return dept;
    }

    @Transactional
    public DepartmentDTO create(DepartmentRequest req) {
        String name = requireName(req);
        if (req.getType() == null) throw new BadRequestException("Department type is required");
        Hospital hospital = hospitalRepository.findById(req.getHospitalId())
                .orElseThrow(() -> new ResourceNotFoundException("Hospital not found"));
        if (repository.findByHospitalIdAndNameIgnoreCase(req.getHospitalId(), name).isPresent()) {
            throw new ConflictException("A hospital department named \"" + name + "\" already exists");
        }
        return toDTO(repository.save(HospitalDepartment.builder()
                .hospital(hospital)
                .name(name)
                .type(req.getType())
                .description(req.getDescription())
                .build()));
    }

    /**
     * Name, type and description. The code is not editable here: it is the stable key of the system departments
     * (LABS, RADIOLOGY) and the screen never sends it, so taking it from the request would erase it on every edit.
     */
    @Transactional
    public DepartmentDTO update(UUID id, DepartmentRequest req) {
        HospitalDepartment dept = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Hospital department not found"));
        String name = requireName(req);
        repository.findByHospitalIdAndNameIgnoreCase(dept.getHospital().getId(), name)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> { throw new ConflictException("A hospital department named \"" + name + "\" already exists"); });
        dept.setName(name);
        if (req.getType() != null) dept.setType(req.getType());
        dept.setDescription(req.getDescription());
        return toDTO(repository.save(dept));
    }

    @Transactional
    public DepartmentDTO toggle(UUID id) {
        HospitalDepartment dept = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Hospital department not found"));
        dept.setIsActive(!Boolean.TRUE.equals(dept.getIsActive()));
        return toDTO(repository.save(dept));
    }

    private static String requireName(DepartmentRequest req) {
        String name = req.getName() == null ? "" : req.getName().trim();
        if (name.isEmpty()) throw new BadRequestException("Department name is required");
        return name;
    }

    public DepartmentDTO toDTO(HospitalDepartment d) {
        return DepartmentDTO.builder()
                .id(d.getId())
                .name(d.getName())
                .type(d.getType())
                .code(d.getCode())
                .description(d.getDescription())
                .isActive(d.getIsActive())
                .build();
    }
}
