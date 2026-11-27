package com.zenlocare.clinics.service;

import com.zenlocare.clinics.entity.Hospital;
import com.zenlocare.clinics.shared.DocumentNumbers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Every number HMS hands out, drawn from the shared {@code document_counters} table through
 * {@link DocumentNumbers}. Nothing here counts or scans a business table: two instances can never
 * draw the same value, and a number is never derived from {@code count()}, {@code max()}, a random
 * or the clock.
 *
 * <p>Gap-free ({@code next}, joins the caller's transaction) for the series a patient or inspector
 * holds a copy of — advance receipts, birth and death certificates. With gaps ({@code nextWithGaps},
 * own short transaction) for operational references — admission, IPD id, invoice reference, MRN,
 * token, donor and bag codes — where a rolled-back caller leaving a hole costs nothing.
 *
 * <p>Formats keep the shapes the data already has (seeded by V15 from the current maxima), so numbering
 * continues where it left off: {@code 1001-ADM-2026-0042}, {@code 1001-IPD-2026-0042},
 * {@code BG-2026-0042}, {@code DON-0042}, {@code BC-000042}, {@code DC-000042}. New shapes only
 * where the old one was random or per-patient: the invoice reference {@code 1001-INV-2026-27-00042},
 * the advance receipt {@code 1001-ADV-2026-27-00042}, the UHID {@code 1001-20260000000042}
 * (14 digits, as before).
 */
@Component
@RequiredArgsConstructor
public class HmsNumbers {

    static final int TOKEN_CAP_PER_DAY = 100;

    private final DocumentNumbers numbers;

    /** {@code <hospital>-ADM-<year>-NNNN}; one series per hospital and calendar year. */
    public String admissionNumber(Hospital hospital) {
        String year = DocumentNumbers.yearly();
        return HospitalIdPrefix.of(hospital)
                + DocumentNumbers.format("ADM", year, numbers.nextWithGaps(hospital.getId(), "hms.admission", year), 4);
    }

    /** {@code <hospital>-IPD-<year>-NNNN}; one series per hospital and calendar year. */
    public String ipdId(Hospital hospital) {
        String year = DocumentNumbers.yearly();
        return HospitalIdPrefix.of(hospital)
                + DocumentNumbers.format("IPD", year, numbers.nextWithGaps(hospital.getId(), "hms.ipd", year), 4);
    }

    /**
     * Internal reference of a bill created from the billing screen or by a peer app:
     * {@code <hospital>-INV-<FY>-NNNNN}. The statutory, gap-free series is the GST invoice number the
     * database trigger assigns; this reference is operational, so it may have gaps.
     */
    public String invoiceNumber(Hospital hospital) {
        String fy = DocumentNumbers.financialYear();
        return HospitalIdPrefix.of(hospital)
                + DocumentNumbers.format("INV", fy, numbers.nextWithGaps(hospital.getId(), "hms.invoice", fy), 5);
    }

    /** Advance receipt {@code <hospital>-ADV-<FY>-NNNNN}: a receipt series, gap-free (joins the transaction). */
    public String receiptNumber(Hospital hospital) {
        String fy = DocumentNumbers.financialYear();
        return HospitalIdPrefix.of(hospital)
                + DocumentNumbers.format("ADV", fy, numbers.next(hospital.getId(), "hms.receipt", fy), 5);
    }

    /** UHID / MRN: {@code <hospital>-<year><10-digit sequence>} — 14 digits, the shape the suite already stores. */
    public String uhid(Hospital hospital) {
        String year = DocumentNumbers.yearly();
        return HospitalIdPrefix.of(hospital) + year
                + String.format("%010d", numbers.nextWithGaps(hospital.getId(), "hms.mrn", year));
    }

    /**
     * Next token of a hospital's queue for {@code apptDate} (one series per day), or null once the day's
     * cap of {@value #TOKEN_CAP_PER_DAY} is reached. A day's series is never reused, so the partial unique
     * index on (hospital, date, token) always holds.
     */
    public Integer token(UUID hospitalId, LocalDate apptDate) {
        long n = numbers.nextWithGaps(hospitalId, "hms.token", apptDate.toString());
        return n <= TOKEN_CAP_PER_DAY ? (int) n : null;
    }

    /** Blood donor code {@code DON-NNNN}; one series per hospital. */
    public String donorCode(UUID hospitalId) {
        return DocumentNumbers.format("DON", null, numbers.nextWithGaps(hospitalId, "hms.donor", null), 4);
    }

    /** Blood bag number {@code BG-<year>-NNNN}; one series per hospital and calendar year. */
    public String bagNumber(UUID hospitalId) {
        String year = DocumentNumbers.yearly();
        return DocumentNumbers.format("BG", year, numbers.nextWithGaps(hospitalId, "hms.bag", year), 4);
    }

    /** Birth certificate {@code BC-NNNNNN}: a register series, gap-free. */
    public String birthCertificateNumber(UUID hospitalId) {
        return DocumentNumbers.format("BC", null, numbers.next(hospitalId, "hms.birth", null), 6);
    }

    /** Death certificate {@code DC-NNNNNN}: a register series, gap-free. */
    public String deathCertificateNumber(UUID hospitalId) {
        return DocumentNumbers.format("DC", null, numbers.next(hospitalId, "hms.death", null), 6);
    }
}
