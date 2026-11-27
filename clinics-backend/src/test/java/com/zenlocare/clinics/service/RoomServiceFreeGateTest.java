package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.*;
import com.zenlocare.clinics.exception.ConflictException;
import com.zenlocare.clinics.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Freeing a room or bed never discharges: an admitted patient leaves through AdmissionService.discharge only. */
@ExtendWith(MockitoExtension.class)
class RoomServiceFreeGateTest {

    @Mock RoomRepository roomRepository;
    @Mock BedRepository bedRepository;
    @Mock AdmissionRepository admissionRepository;
    @Mock RoomLogRepository roomLogRepository;
    @Mock RoomTypeConfigRepository roomTypeConfigRepository;
    @InjectMocks RoomService service;

    private final Hospital hospital = Hospital.builder().id(UUID.randomUUID()).build();
    private final Room room = Room.builder().id(5L).hospital(hospital).roomNumber("101").roomType("GENERAL").build();
    private final Admission admitted = Admission.builder().id(UUID.randomUUID()).admissionNumber("ADM-2026-0001")
            .status(AdmissionStatus.ADMITTED).patient(Patient.builder().id(7).firstName("Asha").lastName("K").build()).build();

    @Test
    void deallocateRefusesWhileAPatientIsAdmittedInTheRoom() {
        when(roomRepository.findById(5L)).thenReturn(Optional.of(room));
        when(admissionRepository.findByRoomIdAndStatus(5L, AdmissionStatus.ADMITTED)).thenReturn(Optional.of(admitted));

        ConflictException e = assertThrows(ConflictException.class, () -> service.deallocatePatient(5L, hospital.getId(), "nurse"));

        assertTrue(e.getMessage().contains("Discharge the patient"), e.getMessage());
        assertEquals(AdmissionStatus.ADMITTED, admitted.getStatus());
        verify(admissionRepository, never()).save(any());
        verify(roomLogRepository, never()).save(any());
    }

    @Test
    void freeBedRefusesWhileAPatientIsAdmittedInTheBed() {
        Bed bed = Bed.builder().id(9L).room(room).bedNumber("A").build();
        when(bedRepository.findById(9L)).thenReturn(Optional.of(bed));
        when(admissionRepository.findByBedIdAndStatus(9L, AdmissionStatus.ADMITTED)).thenReturn(Optional.of(admitted));

        assertThrows(ConflictException.class, () -> service.freeBed(9L, hospital.getId(), "nurse"));
        verify(admissionRepository, never()).save(any());
    }

    @Test
    void anEmptyRoomIsFreedAndLogged() {
        when(roomRepository.findById(5L)).thenReturn(Optional.of(room));
        when(admissionRepository.findByRoomIdAndStatus(5L, AdmissionStatus.ADMITTED)).thenReturn(Optional.empty());

        assertNotNull(service.deallocatePatient(5L, hospital.getId(), "nurse"));
        verify(roomLogRepository).save(any(RoomLog.class));
    }
}
