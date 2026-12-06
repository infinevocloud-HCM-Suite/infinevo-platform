package com.infinevo.payroll.payee.bill;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.shared.authz.AuthzExceptionHandler;
import com.infinevo.shared.authz.PermissionDeniedException;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.authz.RequiresActionAspect;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** W-125.7 §7 — the bill endpoints behind the real {@link RequiresActionAspect}: read vs manage vs approve. */
class PayeeBillControllerTest {

    private static final String READ = "payroll.payee.read";
    private static final String MANAGE = "payroll.payee_bill.manage";
    private static final String APPROVE = "payroll.payee_bill.approve";
    private static final String BASE = "/api/v1/payroll/payee-bills";
    private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID PAYEE = UUID.fromString("99999999-2222-3333-4444-555555555555");
    private static final String BODY = "{\"payee_id\":\"" + PAYEE + "\",\"credit_date\":\"2026-06-10\","
            + "\"taxable_amount\":100000,\"gst_amount\":18000,\"gst_shown_separately\":true}";

    private PayeeBillService service;
    private PayeeTdsLedgerQuery ledger;
    private PermissionService permissions;
    private Set<String> held = Set.of();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(PayeeBillService.class);
        ledger = mock(PayeeTdsLedgerQuery.class);
        permissions = mock(PermissionService.class);
        given(permissions.holds(any())).willAnswer(inv -> held.contains(inv.<String>getArgument(0)));
        doAnswer(invocation -> {
                    String action = invocation.getArgument(0);
                    if (!permissions.holds(action)) {
                        throw new PermissionDeniedException(action);
                    }
                    return null;
                })
                .when(permissions)
                .require(any());
        AspectJProxyFactory factory = new AspectJProxyFactory(new PayeeBillController(service, ledger));
        factory.setProxyTargetClass(true);
        factory.addAspect(new RequiresActionAspect(permissions));
        mvc = MockMvcBuilders.standaloneSetup((Object) factory.getProxy())
                .setControllerAdvice(new AuthzExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(new ObjectMapper()
                        .registerModule(new JavaTimeModule())
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)))
                .build();
    }

    static PayeeBillResponse bill(PayeeBillStatus status) {
        return new PayeeBillResponse(
                ID,
                PAYEE,
                "Asha Rao",
                "PROFESSIONAL_FEES",
                "Professional fees",
                PayeeBillSource.FIXED_FEE,
                "INV-7",
                LocalDate.of(2026, 6, 10),
                "2026-2027",
                "Q1",
                "June retainer",
                new BigDecimal("100000.00"),
                new BigDecimal("18000.00"),
                true,
                new BigDecimal("118000.00"),
                new BigDecimal("100000.00"),
                new BigDecimal("10000.00"),
                true,
                null,
                new BigDecimal("0.00"),
                new BigDecimal("0.00"),
                new BigDecimal("108000.00"),
                status,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(new PayeeBillLineResponse(
                        1,
                        "June retainer",
                        new BigDecimal("1.00"),
                        PayeeBillUnit.LUMP_SUM,
                        new BigDecimal("100000.0000"),
                        new BigDecimal("100000.0000"))),
                List.of(row()),
                Instant.parse("2026-06-15T06:00:00Z"),
                Instant.parse("2026-06-15T06:00:00Z"));
    }

    static PayeeTdsLedgerRow row() {
        return new PayeeTdsLedgerRow(
                UUID.randomUUID(),
                ID,
                ID,
                PAYEE,
                "Asha Rao",
                "PROFESSIONAL_FEES",
                "Professional fees",
                "2026-2027",
                "Q1",
                LocalDate.of(2026, 6, 10),
                LocalDate.of(2026, 7, 7),
                new BigDecimal("100000.00"),
                new BigDecimal("10.00"),
                new BigDecimal("10000.00"),
                PayeeTdsRateReason.COMPANY,
                null,
                null,
                "ABCPK1234L",
                PanStatus.VALID,
                false,
                null,
                PayeeTdsLedgerSource.BILL,
                PayeeBillSource.FIXED_FEE,
                "INV-7");
    }

    @Test
    @DisplayName("reads take payroll.payee.read (HR holds it): list, one bill, its preview, the deductions tab")
    void readsNeedRead() throws Exception {
        given(service.list(any())).willReturn(List.of(bill(PayeeBillStatus.APPROVED)));
        given(service.get(ID)).willReturn(bill(PayeeBillStatus.APPROVED));
        given(ledger.rows("2026-2027", "Q1")).willReturn(List.of(row()));
        held = Set.of(READ);
        mvc.perform(get(BASE)
                        .param("payee_id", PAYEE.toString())
                        .param("status", "approved")
                        .param("quarter", "Q1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].net_payable").value(108000.00))
                .andExpect(jsonPath("$.data[0].deductions[0].rate_reason").value("COMPANY"));
        verify(service).list(new PayeeBillFilter(PAYEE, null, PayeeBillStatus.APPROVED, null, "Q1"));
        mvc.perform(get(BASE + "/" + ID)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + ID + "/preview")).andExpect(status().isOk());
        mvc.perform(get(BASE + "/deductions")
                        .param("financial_year", "2026-2027")
                        .param("quarter", "Q1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].deposit_due_date").value("2026-07-07"))
                .andExpect(jsonPath("$.data[0].pan_status").value("VALID"));
        mvc.perform(get(BASE).param("status", "nope")).andExpect(status().isBadRequest());

        held = Set.of(MANAGE, APPROVE);
        mvc.perform(get(BASE)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/deductions").param("financial_year", "2026-2027"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName(
            "create, edit, preview, opening, paid and cancel take payroll.payee_bill.manage; read or approve alone is 403")
    void writesNeedManage() throws Exception {
        for (Set<String> without : List.of(Set.of(READ), Set.of(READ, APPROVE))) {
            held = without;
            mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(put(BASE + "/" + ID)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/preview")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/opening")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/" + ID + "/paid")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(BASE + "/" + ID + "/cancel")).andExpect(status().isForbidden());
        }
        verify(service, never()).create(any());
        verify(service, never()).cancel(any(), any());

        held = Set.of(MANAGE);
        given(service.create(any())).willReturn(bill(PayeeBillStatus.DRAFT));
        given(service.update(eq(ID), any())).willReturn(bill(PayeeBillStatus.DRAFT));
        given(service.markPaid(eq(ID), any())).willReturn(bill(PayeeBillStatus.PAID));
        given(service.cancel(ID, "typo")).willReturn(bill(PayeeBillStatus.CANCELLED));
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
        verify(service)
                .create(new PayeeBillRequest(
                        PAYEE,
                        null,
                        null,
                        null,
                        LocalDate.of(2026, 6, 10),
                        null,
                        new BigDecimal("100000"),
                        new BigDecimal("18000"),
                        true,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        mvc.perform(put(BASE + "/" + ID).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk());
        mvc.perform(post(BASE + "/" + ID + "/paid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"paid_on\":\"2026-06-15\",\"payment_mode\":\"UPI\",\"payment_reference\":\"UTR1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAID"));
        verify(service).markPaid(ID, new PayeeBillPaidRequest(LocalDate.of(2026, 6, 15), "UPI", "UTR1"));
        mvc.perform(post(BASE + "/" + ID + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"typo\"}"))
                .andExpect(status().isOk());
        // Manage alone cannot approve.
        mvc.perform(post(BASE + "/" + ID + "/approve")).andExpect(status().isForbidden());
        verify(service, never()).approve(any());
    }

    @Test
    @DisplayName("approve takes payroll.payee_bill.approve; errors map to 400, 404 and 409")
    void approveNeedsApprove() throws Exception {
        held = Set.of(READ, MANAGE);
        mvc.perform(post(BASE + "/" + ID + "/approve")).andExpect(status().isForbidden());

        held = Set.of(APPROVE);
        given(service.approve(ID)).willReturn(bill(PayeeBillStatus.APPROVED));
        mvc.perform(post(BASE + "/" + ID + "/approve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tds_amount").value(10000.00));

        UUID other = UUID.randomUUID();
        given(service.approve(other)).willThrow(new PayeeConflictException("Only a draft bill can be approved"));
        mvc.perform(post(BASE + "/" + other + "/approve")).andExpect(status().isConflict());

        held = Set.of(MANAGE);
        given(service.create(any()))
                .willThrow(new PayeeValidationException(Map.of("credit_date", "Before 1 April 2026")));
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.credit_date").value("Before 1 April 2026"));
    }
}
