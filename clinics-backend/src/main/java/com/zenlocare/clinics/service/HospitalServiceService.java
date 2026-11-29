package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.HospitalService;
import com.zenlocare.clinics.exception.BadRequestException;
import com.zenlocare.clinics.repository.HospitalServiceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;

@Transactional(readOnly = true)
@Service
@RequiredArgsConstructor
public class HospitalServiceService {

    private final HospitalServiceRepository repository;
    private final HospitalDepartmentService hospitalDepartmentService;

    public List<HospitalService> getServicesByHospital(UUID hospitalId) {
        return repository.findByHospitalId(hospitalId);
    }

    @Transactional
    public HospitalService createService(HospitalService service) {
        service.setId(null); // always a new row — a supplied id must not overwrite an existing one
        validateDepartment(service.getHospitalId(), service.getDepartmentId());
        return repository.save(service);
    }

    @Transactional
    public HospitalService updateService(UUID id, HospitalService details) {
        HospitalService service = repository.findById(id)
                .orElseThrow(() -> new RuntimeException("Service not found"));

        validateDepartment(service.getHospitalId(), details.getDepartmentId());

        service.setName(details.getName());
        service.setDepartmentId(details.getDepartmentId());
        service.setPrice(details.getPrice());
        service.setGstRate(details.getGstRate());
        service.setIsActive(details.getIsActive());

        return repository.save(service);
    }

    /**
     * A service belongs to a hospital department (Settings → Hospital Departments) of the same hospital. The
     * column is NOT NULL and references hospital_departments (HMS V16); this turns a missing or foreign id into
     * a clear 400 instead of a database error.
     */
    private void validateDepartment(UUID hospitalId, UUID departmentId) {
        if (departmentId == null) {
            throw new BadRequestException("Department is required");
        }
        hospitalDepartmentService.require(hospitalId, departmentId);
    }

    @Transactional
    public void deleteService(UUID id) {
        repository.deleteById(id);
    }

    @Transactional
    public void toggleStatus(UUID id) {
        HospitalService service = repository.findById(id)
                .orElseThrow(() -> new RuntimeException("Service not found"));
        service.setIsActive(!service.getIsActive());
        repository.save(service);
    }
}
