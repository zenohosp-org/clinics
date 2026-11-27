package com.zenlocare.clinics.controller;

import com.zenlocare.clinics.dto.InvoiceDTO;
import com.zenlocare.clinics.entity.Invoice;
import com.zenlocare.clinics.entity.InvoicePayment;
import com.zenlocare.clinics.exception.GlobalExceptionHandler;
import com.zenlocare.clinics.repository.InvoicePaymentRepository;
import com.zenlocare.clinics.repository.PatientAdvanceRepository;
import com.zenlocare.clinics.security.RecordOwnership;
import com.zenlocare.clinics.service.BillingUnits;
import com.zenlocare.clinics.service.InvoiceService;
import com.zenlocare.clinics.service.PatientAdvanceService;
import com.zenlocare.clinics.service.SmartBillingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Design I at the HTTP edge: the key is required, and a replay returns the first result without a second write. */
@ExtendWith(MockitoExtension.class)
class BillingControllerIdempotencyTest {

    @Mock RecordOwnership ownership;
    @Mock SmartBillingService smartBillingService;
    @Mock InvoiceService invoiceService;
    @Mock BillingUnits billingUnits;
    @Mock PatientAdvanceService patientAdvanceService;
    @Mock InvoicePaymentRepository invoicePaymentRepository;
    @Mock PatientAdvanceRepository patientAdvanceRepository;

    private MockMvc mvc;
    private final UUID invoiceId = UUID.randomUUID();
    private static final String KEY = "11111111-2222-4333-8444-555555555555";
    private static final String BODY = "{\"amount\":400,\"paymentMethod\":\"Cash\",\"collectedBy\":\"Desk\"}";

    @BeforeEach
    void setUp() {
        BillingController controller = new BillingController(ownership, smartBillingService, invoiceService, billingUnits,
                patientAdvanceService, invoicePaymentRepository, patientAdvanceRepository);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void collectPaymentWithoutAKeyIs400AndWritesNothing() throws Exception {
        mvc.perform(post("/api/billing/invoices/{id}/payments", invoiceId).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Idempotency-Key")));
        verify(invoiceService, never()).collectPayment(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void collectPaymentWithAKeyWritesOnceAndPassesTheKeyDown() throws Exception {
        when(invoicePaymentRepository.findByInvoice_IdAndClientRequestId(invoiceId, KEY)).thenReturn(Optional.empty());
        when(invoiceService.collectPayment(eq(invoiceId), eq(new BigDecimal("400")), eq("Cash"), isNull(), eq("Desk"), isNull(), eq(KEY)))
                .thenReturn(InvoiceDTO.builder().status("PARTIAL").build());

        mvc.perform(post("/api/billing/invoices/{id}/payments", invoiceId).header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PARTIAL"));
    }

    @Test
    void aReplayReturnsTheBillWithoutCollectingAgain() throws Exception {
        when(invoicePaymentRepository.findByInvoice_IdAndClientRequestId(invoiceId, KEY))
                .thenReturn(Optional.of(InvoicePayment.builder().invoice(Invoice.builder().id(invoiceId).build()).build()));
        when(invoiceService.getInvoiceDetail(invoiceId)).thenReturn(InvoiceDTO.builder().status("PAID").build());

        mvc.perform(post("/api/billing/invoices/{id}/payments", invoiceId).header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
        verify(invoiceService, never()).collectPayment(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void anAdvanceWithoutAKeyIs400() throws Exception {
        mvc.perform(post("/api/billing/admissions/{id}/advances", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500,\"paymentMethod\":\"Cash\"}"))
                .andExpect(status().isBadRequest());
        verify(patientAdvanceService, never()).createAdmissionAdvance(any(), any(), any(), any(), any(), any(), any());
    }
}
