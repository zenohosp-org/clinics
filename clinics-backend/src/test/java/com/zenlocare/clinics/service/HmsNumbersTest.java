package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.Hospital;
import com.zenlocare.clinics.shared.DocumentNumbers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Every HMS number comes from the shared counter table; the formats keep the shapes already in the data. */
@ExtendWith(MockitoExtension.class)
class HmsNumbersTest {

    @Mock DocumentNumbers counters;
    @InjectMocks HmsNumbers numbers;

    private final Hospital hospital = Hospital.builder().id(UUID.randomUUID()).numericCode("1001").build();
    private final String year = DocumentNumbers.yearly();
    private final String fy = DocumentNumbers.financialYear();

    @Test
    void operationalNumbersMayHaveGapsAndKeepTheirShapes() {
        when(counters.nextWithGaps(hospital.getId(), "hms.admission", year)).thenReturn(42L);
        when(counters.nextWithGaps(hospital.getId(), "hms.ipd", year)).thenReturn(43L);
        when(counters.nextWithGaps(hospital.getId(), "hms.invoice", fy)).thenReturn(7L);
        when(counters.nextWithGaps(hospital.getId(), "hms.mrn", year)).thenReturn(9L);
        when(counters.nextWithGaps(hospital.getId(), "hms.donor", null)).thenReturn(5L);
        when(counters.nextWithGaps(hospital.getId(), "hms.bag", year)).thenReturn(12L);

        assertThat(numbers.admissionNumber(hospital)).isEqualTo("1001-ADM-" + year + "-0042");
        assertThat(numbers.ipdId(hospital)).isEqualTo("1001-IPD-" + year + "-0043");
        assertThat(numbers.invoiceNumber(hospital)).isEqualTo("1001-INV-" + fy + "-00007");
        assertThat(numbers.uhid(hospital)).isEqualTo("1001-" + year + "0000000009").matches("1001-\\d{14}");
        assertThat(numbers.donorCode(hospital.getId())).isEqualTo("DON-0005");
        assertThat(numbers.bagNumber(hospital.getId())).isEqualTo("BG-" + year + "-0012");
        verify(counters, never()).next(eq(hospital.getId()), eq("hms.admission"), eq(year));
    }

    @Test
    void receiptsAndCertificatesAreGapFree() {
        when(counters.next(hospital.getId(), "hms.receipt", fy)).thenReturn(3L);
        when(counters.next(hospital.getId(), "hms.birth", null)).thenReturn(4L);
        when(counters.next(hospital.getId(), "hms.death", null)).thenReturn(5L);

        assertThat(numbers.receiptNumber(hospital)).isEqualTo("1001-ADV-" + fy + "-00003");
        assertThat(numbers.birthCertificateNumber(hospital.getId())).isEqualTo("BC-000004");
        assertThat(numbers.deathCertificateNumber(hospital.getId())).isEqualTo("DC-000005");
        verify(counters, never()).nextWithGaps(eq(hospital.getId()), eq("hms.receipt"), eq(fy));
    }

    @Test
    void aHospitalWithoutANumericCodeHasNoPrefix() {
        Hospital bare = Hospital.builder().id(UUID.randomUUID()).build();
        when(counters.nextWithGaps(bare.getId(), "hms.admission", year)).thenReturn(1L);
        assertThat(numbers.admissionNumber(bare)).isEqualTo("ADM-" + year + "-0001");
    }

    @Test
    void tokensAreOneSeriesPerDayAndNullPastTheCap() {
        LocalDate day = LocalDate.of(2026, 11, 27);
        when(counters.nextWithGaps(hospital.getId(), "hms.token", "2026-11-27")).thenReturn(100L, 101L);
        assertThat(numbers.token(hospital.getId(), day)).isEqualTo(100);
        assertThat(numbers.token(hospital.getId(), day)).isNull();
    }
}
