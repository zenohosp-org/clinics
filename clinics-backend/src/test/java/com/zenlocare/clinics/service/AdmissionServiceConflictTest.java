package com.zenlocare.clinics.service;

import com.zenlocare.clinics.exception.ConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The database's partial unique indexes decide a double admit; the desk gets a plain message. */
class AdmissionServiceConflictTest {

    private static DataIntegrityViolationException violation(String index) {
        return new DataIntegrityViolationException("could not execute statement",
                new RuntimeException("ERROR: duplicate key value violates unique constraint \"" + index + "\""));
    }

    @Test
    void eachInvariantHasItsMessage() {
        assertThat(AdmissionService.admissionConflict(violation("ux_admissions_one_active_per_patient")).getMessage())
                .isEqualTo("Patient is already admitted");
        assertThat(AdmissionService.admissionConflict(violation("ux_admissions_one_active_per_bed")).getMessage())
                .contains("bed was just taken");
        assertThat(AdmissionService.admissionConflict(violation("ux_admissions_one_active_room_hold")).getMessage())
                .contains("Room was just taken");
    }

    @Test
    void anyOtherIntegrityFailurePropagatesUnchanged() {
        DataIntegrityViolationException other = violation("some_fk");
        assertThatThrownBy(() -> AdmissionService.admissionConflict(other)).isSameAs(other);
        assertThat(ConflictException.class).isAssignableFrom(ConflictException.class);
    }
}
