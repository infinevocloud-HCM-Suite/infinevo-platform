package com.infinevo.payroll.payee;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.shared.authz.AuthzExceptionHandler;
import com.infinevo.shared.authz.PermissionDeniedException;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.authz.RequiresActionAspect;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** W-125.6 §7 — the payee endpoints behind the real {@link RequiresActionAspect}, as {@code TdsPayeeRateControllerTest}. */
class PayeeControllerTest {

    private static final String READ = "payroll.payee.read";
    private static final String MANAGE = "payroll.payee.manage";
    private static final String BASE = "/api/v1/payroll/payees";
    private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID CERT = UUID.fromString("99999999-2222-3333-4444-555555555555");
    private static final String BODY = "{\"payee_type\":\"OUTSIDE\",\"legal_name\":\"ABC Caterers\","
            + "\"constitution\":\"FIRM\",\"pan\":\"AAAFA1234B\",\"default_kind_code\":\"CONTRACTOR_OTHER\","
            + "\"payment_mode\":\"BANK_TRANSFER\",\"ifsc_code\":\"SBIN0001234\",\"bank_account_number\":\"001234567890\"}";
    private static final String CERT_BODY = "{\"certificate_number\":\"LDC-1\",\"kind_code\":\"CONTRACTOR_OTHER\","
            + "\"rate_percent\":0.5,\"valid_from\":\"2026-04-01\",\"valid_to\":\"2027-03-31\",\"amount_limit\":500000}";

    private PayeeService service;
    private PermissionService permissions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(PayeeService.class);
        permissions = mock(PermissionService.class);
        doAnswer(invocation -> {
                    String action = invocation.getArgument(0);
                    if (!permissions.holds(action)) {
                        throw new PermissionDeniedException(action);
                    }
                    return null;
                })
                .when(permissions)
                .require(any());
        AspectJProxyFactory factory = new AspectJProxyFactory(new PayeeController(service));
        factory.setProxyTargetClass(true);
        factory.addAspect(new RequiresActionAspect(permissions));
        mvc = MockMvcBuilders.standaloneSetup((Object) factory.getProxy())
                .setControllerAdvice(new AuthzExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(new ObjectMapper()
                        .registerModule(new JavaTimeModule())
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)))
                .build();
    }

    /** What the service returns: the bank number already masked (PayeeView). */
    static PayeeResponse payee() {
        return new PayeeResponse(
                ID,
                PayeeType.OUTSIDE,
                null,
                null,
                "ABC Caterers",
                "ABC Caterers",
                PayeeConstitution.FIRM,
                "AAAFA1234B",
                PanStatus.VALID,
                false,
                null,
                null,
                null,
                null,
                "CONTRACTOR_OTHER",
                "Contractor – others",
                null,
                null,
                new BigDecimal("2.00"),
                new BigDecimal("2.00"),
                PayeeFeeBasis.DAILY,
                new BigDecimal("2500.0000"),
                new PayeeBankResponse(
                        PayeeBankResponse.FROM_PAYEE,
                        "BANK_TRANSFER",
                        "ABC Caterers",
                        "State Bank of India",
                        "SBIN0001234",
                        PayeeBankResponse.mask("001234567890"),
                        "CURRENT",
                        "NEFT"),
                PayeeStatus.ACTIVE,
                null,
                List.of(),
                Instant.parse("2026-06-15T06:00:00Z"),
                Instant.parse("2026-06-15T06:00:00Z"));
    }

    static PayeeCertificateResponse cert() {
        return new PayeeCertificateResponse(
                CERT,
                ID,
                "LDC-1",
                "CONTRACTOR_OTHER",
                "Contractor – others",
                new BigDecimal("0.50"),
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                new BigDecimal("500000.0000"),
                null,
                true,
                true);
    }

    @Test
    @DisplayName("reads take payroll.payee.read; without it every GET is 403")
    void readsNeedRead() throws Exception {
        given(service.list(any())).willReturn(List.of(payee()));
        given(service.get(ID)).willReturn(payee());
        given(service.certificates(ID)).willReturn(List.of(cert()));

        given(permissions.holds(any())).willAnswer(inv -> READ.equals(inv.getArgument(0)));
        mvc.perform(get(BASE)
                        .param("type", "outside")
                        .param("pan_status", "VALID")
                        .param("q", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("ABC Caterers"))
                .andExpect(jsonPath("$.data[0].pan_status").value("VALID"));
        verify(service).list(new PayeeFilter(PayeeType.OUTSIDE, null, null, PanStatus.VALID, "abc"));
        mvc.perform(get(BASE + "/" + ID)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/" + ID + "/certificates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].certificate_number").value("LDC-1"))
                .andExpect(jsonPath("$.data[0].in_force_today").value(true));

        given(permissions.holds(any())).willAnswer(inv -> MANAGE.equals(inv.getArgument(0)));
        mvc.perform(get(BASE)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/" + ID)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/" + ID + "/certificates")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("writes take payroll.payee.manage; read alone is 403 and the service is never called")
    void writesNeedManage() throws Exception {
        given(permissions.holds(any())).willAnswer(inv -> READ.equals(inv.getArgument(0)));
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(put(BASE + "/" + ID).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/" + ID + "/close")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"closed_on\":\"2026-06-30\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/" + ID + "/reopen")).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/" + ID + "/certificates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CERT_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/" + ID + "/certificates/" + CERT + "/retire")).andExpect(status().isForbidden());
        verify(service, never()).create(any());
        verify(service, never()).close(any(), any());
        verify(service, never()).addCertificate(any(), any());

        given(permissions.holds(any())).willAnswer(inv -> MANAGE.equals(inv.getArgument(0)));
        given(service.create(any())).willReturn(payee());
        given(service.close(ID, LocalDate.of(2026, 6, 30))).willReturn(payee());
        given(service.reopen(ID)).willReturn(payee());
        given(service.addCertificate(eq(ID), any())).willReturn(cert());
        given(service.updateCertificate(eq(ID), eq(CERT), any())).willReturn(cert());
        given(service.retireCertificate(ID, CERT)).willReturn(cert());
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(201));
        mvc.perform(post(BASE + "/" + ID + "/close")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"closed_on\":\"2026-06-30\"}"))
                .andExpect(status().isOk());
        mvc.perform(post(BASE + "/" + ID + "/reopen")).andExpect(status().isOk());
        mvc.perform(post(BASE + "/" + ID + "/certificates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CERT_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rate_percent").value(0.5));
        mvc.perform(put(BASE + "/" + ID + "/certificates/" + CERT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CERT_BODY))
                .andExpect(status().isOk());
        mvc.perform(post(BASE + "/" + ID + "/certificates/" + CERT + "/retire")).andExpect(status().isOk());
        verify(service).close(ID, LocalDate.of(2026, 6, 30));
    }

    @Test
    @DisplayName("the bank account number is masked except the last four; the full number never leaves")
    void bankMasked() throws Exception {
        given(permissions.holds(any())).willReturn(true);
        given(service.get(ID)).willReturn(payee());
        mvc.perform(get(BASE + "/" + ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bank.bank_account_number_masked").value("XXXXXXXX7890"))
                .andExpect(jsonPath("$.data.bank.source").value("PAYEE"))
                .andExpect(jsonPath("$.data.bank.bank_account_number").doesNotExist())
                .andExpect(content().string(Matchers.not(Matchers.containsString("001234567890"))));
        org.assertj.core.api.Assertions.assertThat(PayeeBankResponse.mask("1234"))
                .isEqualTo("XXXX");
        org.assertj.core.api.Assertions.assertThat(PayeeBankResponse.mask(" ")).isNull();
    }

    @Test
    @DisplayName("400 with fieldErrors, 404, 409, and a bad filter value")
    void errors() throws Exception {
        given(permissions.holds(any())).willReturn(true);
        given(service.create(any()))
                .willThrow(new PayeeValidationException(
                        Map.of("own_rate_reason", "A reason is required: the own rate 5.00% is below")));
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors.own_rate_reason").exists());

        given(service.get(ID)).willThrow(new PayeeNotFoundException("No payee"));
        mvc.perform(get(BASE + "/" + ID)).andExpect(status().isNotFound());

        given(service.reopen(ID)).willThrow(new PayeeConflictException("already open"));
        mvc.perform(post(BASE + "/" + ID + "/reopen"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        mvc.perform(get(BASE).param("status", "SLEEPING")).andExpect(status().isBadRequest());
        mvc.perform(get(BASE + "/not-a-uuid")).andExpect(status().isBadRequest());
        mvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{nope"))
                .andExpect(status().isBadRequest());
    }
}
