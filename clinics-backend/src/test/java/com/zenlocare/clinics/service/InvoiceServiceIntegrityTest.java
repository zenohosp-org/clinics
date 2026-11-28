package com.zenlocare.clinics.service;

import com.zenlocare.clinics.dto.InvoiceRequest;
import com.zenlocare.clinics.entity.*;
import com.zenlocare.clinics.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** One money transaction: nothing isolated, nothing swallowed, nothing the browser writes into total. */
@ExtendWith(MockitoExtension.class)
class InvoiceServiceIntegrityTest {

    @Mock InvoiceRepository invoiceRepository;
    @Mock InvoicePaymentRepository invoicePaymentRepository;
    @Mock PatientAdvanceService patientAdvanceService;
    @Mock BankLedgerService bankLedgerService;
    @Mock AdmissionRepository admissionRepository;
    @Mock GstRateRepository gstRateRepository;
    @Mock BillingUnits billingUnits;
    @InjectMocks InvoiceService service;

    private static final String KEY = "11111111-2222-4333-8444-555555555555";
    private final Hospital hospital = Hospital.builder().id(UUID.randomUUID()).build();
    private final UUID accountId = UUID.randomUUID();

    private Invoice ipdInvoice(String total, String paid, String advance) {
        Invoice inv = Invoice.builder().id(UUID.randomUUID()).invoiceNumber("1001-IPD-1").hospital(hospital)
                .admission(Admission.builder().id(UUID.randomUUID()).status(AdmissionStatus.ADMITTED).build())
                .status(InvoiceStatus.UNSETTLED).total(new BigDecimal(total)).subtotal(new BigDecimal(total))
                .tax(BigDecimal.ZERO).discount(BigDecimal.ZERO)
                .paidAmount(new BigDecimal(paid)).advanceAdjusted(new BigDecimal(advance))
                .items(new ArrayList<>()).build();
        lenient().when(invoiceRepository.findById(inv.getId())).thenReturn(Optional.of(inv));
        lenient().when(invoiceRepository.save(any(Invoice.class))).thenAnswer(c -> c.getArgument(0));
        return inv;
    }

    @Test
    void aLedgerFailureFailsTheCounterPayment() {
        Invoice inv = ipdInvoice("1000.00", "0", "0");
        doThrow(new IllegalStateException("ledger down")).when(bankLedgerService)
                .creditPaymentRequired(any(), any(), any(), any(), any());

        assertThrows(IllegalStateException.class, () -> service.collectPayment(
                inv.getId(), new BigDecimal("400.00"), "UPI", accountId, "Desk", null, KEY));
    }

    @Test
    void aFailureMarkingAdvancesAppliedFailsTheSettlement() {
        Invoice inv = ipdInvoice("1000.00", "0", "600.00");
        doThrow(new com.zenlocare.clinics.exception.ConflictException("advances changed"))
                .when(patientAdvanceService).markAdvancesApplied(any(), any(), any());

        assertThrows(com.zenlocare.clinics.exception.ConflictException.class, () -> service.collectPayment(
                inv.getId(), new BigDecimal("400.00"), "Cash", null, "Desk", null, KEY));
        verify(bankLedgerService, never()).creditPaymentRequired(any(), any(), any(), any(), any());
    }

    @Test
    void settlingAnIpdBillMarksItsAdvancesAppliedInTheSameCall() {
        Invoice inv = ipdInvoice("1000.00", "0", "600.00");

        service.collectPayment(inv.getId(), new BigDecimal("400.00"), "Cash", null, "Desk", null, KEY);

        assertEquals(InvoiceStatus.SETTLED, inv.getStatus());
        verify(patientAdvanceService).markAdvancesApplied(inv.getAdmission().getId(), inv.getId(), new BigDecimal("600.00"));
    }

    private InvoiceRequest lines(String... prices) {
        InvoiceRequest req = new InvoiceRequest();
        List<InvoiceRequest.InvoiceItemRequest> items = new ArrayList<>();
        for (String p : prices) {
            InvoiceRequest.InvoiceItemRequest ir = new InvoiceRequest.InvoiceItemRequest();
            ir.setItemType("ROOM_CHARGE"); ir.setDescription("Room " + p); ir.setQuantity(1);
            ir.setUnitPrice(new BigDecimal(p)); ir.setTotalPrice(new BigDecimal(p));
            items.add(ir);
        }
        req.setItems(items);
        return req;
    }

    @Test
    void collectAndSaveValidatesTheAmountAgainstTheLinesJustSaved() {
        Invoice inv = ipdInvoice("0", "0", "0");

        RuntimeException over = assertThrows(RuntimeException.class, () -> service.collectAndSave(
                inv.getId(), lines("1000.00"), new BigDecimal("1000.01"), "Cash", null, "Desk", null, KEY));
        assertTrue(over.getMessage().contains("exceeds outstanding balance ₹1000.00"), over.getMessage());
        assertThrows(RuntimeException.class, () -> service.collectAndSave(
                inv.getId(), lines("1000.00"), BigDecimal.ZERO, "Cash", null, "Desk", null, KEY));
        assertThrows(RuntimeException.class, () -> service.collectAndSave(
                inv.getId(), lines("1000.00"), new BigDecimal("-5"), "Cash", null, "Desk", null, KEY));
        verify(invoicePaymentRepository, never()).save(any());
    }

    @Test
    void collectAndSaveCreditsTheLedgerInTheSameTransactionAndKeepsTheKey() {
        Invoice inv = ipdInvoice("0", "0", "0");

        service.collectAndSave(inv.getId(), lines("1000.00"), new BigDecimal("1000.00"), "UPI", accountId, "Desk", null, KEY);

        org.mockito.ArgumentCaptor<InvoicePayment> payment = org.mockito.ArgumentCaptor.forClass(InvoicePayment.class);
        verify(invoicePaymentRepository).save(payment.capture());
        assertEquals(KEY, payment.getValue().getClientRequestId());
        verify(bankLedgerService).creditPaymentRequired(accountId, inv, new BigDecimal("1000.00"), "Payment — 1001-IPD-1", "UPI");
        assertEquals(InvoiceStatus.SETTLED, inv.getStatus());
        assertEquals(new BigDecimal("1000.00"), inv.getTotal());
    }

    @Test
    void collectAndSaveLedgerFailureRollsEverythingBackTogether() {
        Invoice inv = ipdInvoice("0", "0", "0");
        doThrow(new IllegalStateException("ledger down")).when(bankLedgerService)
                .creditPaymentRequired(any(), any(), any(), any(), any());

        assertThrows(IllegalStateException.class, () -> service.collectAndSave(
                inv.getId(), lines("1000.00"), new BigDecimal("1000.00"), "UPI", accountId, "Desk", null, KEY));
    }

    @Test
    void theEstimateNeverTouchesTheTotal() {
        Invoice inv = ipdInvoice("250.00", "0", "0");

        service.updateEstimatedTotal(inv.getId(), new BigDecimal("4999.999"));

        assertEquals(new BigDecimal("250.00"), inv.getTotal());
        assertEquals(new BigDecimal("5000.00"), inv.getEstimatedTotal());
    }

    @Test
    void theEstimateLeavesASettledBillAlone() {
        Invoice inv = ipdInvoice("250.00", "250.00", "0");
        inv.setStatus(InvoiceStatus.SETTLED);

        service.updateEstimatedTotal(inv.getId(), new BigDecimal("9000"));

        assertNull(inv.getEstimatedTotal());
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void markAsPaidOnAPaidBillIsANoOpThatReturnsIt() {
        Invoice inv = ipdInvoice("250.00", "250.00", "0");
        inv.setStatus(InvoiceStatus.SETTLED);

        assertSame(inv, service.markAsPaid(inv.getId(), accountId, null));
        verify(bankLedgerService, never()).creditPaymentRequired(any(), any(), any(), any(), any());
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void anAmbulanceChargeNeverLandsOnADischargedStaysBill() {
        when(admissionRepository.findByPatientIdAndStatus(7, AdmissionStatus.ADMITTED)).thenReturn(Optional.empty());

        assertFalse(service.addAmbulanceItemToIpdInvoice(7, 55L, new BigDecimal("500.00"), "Ambulance"));

        verify(invoiceRepository, never()).findByPatientIdOrderByCreatedAtDesc(any());
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    void anAmbulanceChargeWaitsWhenTheAdmissionHasNoBillYet() {
        Admission adm = Admission.builder().id(UUID.randomUUID()).status(AdmissionStatus.ADMITTED).build();
        when(admissionRepository.findByPatientIdAndStatus(7, AdmissionStatus.ADMITTED)).thenReturn(Optional.of(adm));
        when(invoiceRepository.findAllByAdmission_IdOrderByCreatedAtDesc(adm.getId())).thenReturn(List.of());

        assertFalse(service.addAmbulanceItemToIpdInvoice(7, 55L, new BigDecimal("500.00"), "Ambulance"));
    }

    @Test
    void anAppointmentRefundNeedsAnIdempotencyKey() {
        Invoice inv = ipdInvoice("500.00", "500.00", "0");
        assertThrows(com.zenlocare.clinics.exception.BadRequestException.class,
                () -> service.refundInvoicePayment(inv, new BigDecimal("500.00"), "Cash", null, null, null));
        verify(invoicePaymentRepository, never()).save(any());
    }

    /** Cash at the counter with no account named still reaches the ledger (it was skipped): queued by the ledger. */
    @Test
    void aCashPaymentWithoutAnAccountStillGoesToTheLedger() {
        Invoice inv = ipdInvoice("1000.00", "0", "0");

        service.collectPayment(inv.getId(), new BigDecimal("400.00"), "Cash", null, "Desk", null, KEY);

        verify(bankLedgerService).creditPaymentRequired(null, inv, new BigDecimal("400.00"), "Payment — 1001-IPD-1", "Cash");
    }
}
