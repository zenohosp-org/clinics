package com.zenlocare.clinics.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A hospital (clinical) department: what a patient is admitted under (IPD), what a priced service belongs to
 * (Labs, Radiology, Cardiology…), what a room can be assigned to. Managed under Settings → Hospital Departments.
 *
 * <p>Not the same list as {@link Department}, which is the employee (HR) department a staff member works in.
 * The two were one table until HMS V16; keeping them apart means an admission can never be filed under
 * "Human Resources", and HR can reorganise teams without touching admissions or the service catalogue.
 */
@Entity
@Table(name = "hospital_departments", uniqueConstraints = @UniqueConstraint(columnNames = {"hospital_id", "name"}))
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class HospitalDepartment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "hospital_id", nullable = false)
    private Hospital hospital;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DepartmentType type;

    /** Stable key for system departments (LABS, RADIOLOGY); null for ones an admin adds. Unique per hospital. */
    @Column(length = 20)
    private String code;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "is_active")
    @Builder.Default
    private Boolean isActive = true;

    @Column(name = "created_at", updatable = false)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
}
