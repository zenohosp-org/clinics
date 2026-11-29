package com.zenlocare.clinics.controller;

import com.zenlocare.clinics.dto.DepartmentDTO;
import com.zenlocare.clinics.dto.DepartmentRequest;
import com.zenlocare.clinics.service.HospitalDepartmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;
import com.zenlocare.clinics.security.RecordOwnership;
import com.zenlocare.clinics.entity.HospitalDepartment;

/**
 * Hospital (clinical) departments, under Settings → Hospital Departments: chosen at IPD admission and on every
 * priced service. Employee (HR) departments stay on /api/departments.
 */
@RestController
@RequestMapping("/api/hospital-departments")
@RequiredArgsConstructor
public class HospitalDepartmentController {

    private final RecordOwnership ownership;

    private final HospitalDepartmentService service;

    @GetMapping
    public ResponseEntity<List<DepartmentDTO>> getAll(@RequestParam UUID hospitalId,
                                                       @RequestParam(defaultValue = "false") boolean activeOnly) {
        return ResponseEntity.ok(activeOnly ? service.getActive(hospitalId) : service.getAll(hospitalId));
    }

    @PostMapping
    public ResponseEntity<DepartmentDTO> create(@RequestBody DepartmentRequest req) {
        return ResponseEntity.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DepartmentDTO> update(@PathVariable UUID id, @RequestBody DepartmentRequest req) {
        ownership.require(HospitalDepartment.class, id);
        return ResponseEntity.ok(service.update(id, req));
    }

    @PatchMapping("/{id}/toggle")
    public ResponseEntity<DepartmentDTO> toggle(@PathVariable UUID id) {
        ownership.require(HospitalDepartment.class, id);
        return ResponseEntity.ok(service.toggle(id));
    }
}
