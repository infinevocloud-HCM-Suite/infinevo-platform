package com.infinevo.payroll.tdsrate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** W-125.5 §7 — the endpoints behind the real {@link RequiresActionAspect}, as {@code BankFileGuardIT}. */
class TdsPayeeRateControllerTest {

    private static final String MANAGE = "payroll.tds_rate.manage";
    private static final String SETTINGS = "payroll.settings.manage";
    private static final String STATUTORY = "payroll.statutory_report.read";
    private static final String BASE = "/api/v1/payroll/settings/tds-rates";
    private static final String BODY =
            "{\"rate_percent\":10,\"annual_threshold\":50000,\"no_pan_rate_percent\":20,\"reason\":null}";

    private TdsPayeeRateService service;
    private PermissionService permissions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(TdsPayeeRateService.class);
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
        AspectJProxyFactory factory = new AspectJProxyFactory(new TdsPayeeRateController(service));
        factory.setProxyTargetClass(true);
        factory.addAspect(new RequiresActionAspect(permissions));
        mvc = MockMvcBuilders.standaloneSetup((Object) factory.getProxy())
                .setControllerAdvice(new AuthzExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(new ObjectMapper()
                        .registerModule(new JavaTimeModule())
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)))
                .build();
    }

    private static TdsPayeeRateResponse row() {
        TdsPayeeRateValues suggested = new TdsPayeeRateValues(
                new BigDecimal("10.00"), null, new BigDecimal("50000.0000"), new BigDecimal("20.00"));
        return new TdsPayeeRateResponse(
                "PROFESSIONAL_FEES",
                "Professional fees",
                "393(1)",
                "6(iii)",
                "D(b)",
                TdsThresholdRule.ANNUAL,
                LocalDate.of(2026, 4, 1),
                suggested,
                null,
                suggested,
                TdsRateSource.SUGGESTED,
                List.of());
    }

    @Test
    @DisplayName("PUT and DELETE need payroll.tds_rate.manage: settings.manage and statutory_report.read are 403")
    void writesNeedManage() throws Exception {
        given(permissions.holds(SETTINGS)).willReturn(true);
        given(permissions.holds(STATUTORY)).willReturn(true);
        given(permissions.holds(MANAGE)).willReturn(false);

        mvc.perform(put(BASE + "/PROFESSIONAL_FEES")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(delete(BASE + "/PROFESSIONAL_FEES/override")).andExpect(status().isForbidden());
        verify(service, never()).save(any(), any());
        verify(service, never()).reset(any(), any());

        given(permissions.holds(MANAGE)).willReturn(true);
        given(service.save(eq("PROFESSIONAL_FEES"), any())).willReturn(row());
        mvc.perform(put(BASE + "/PROFESSIONAL_FEES")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.data.kind_code").value("PROFESSIONAL_FEES"))
                .andExpect(jsonPath("$.data.suggested.rate_percent").value(10.00))
                .andExpect(jsonPath("$.data.suggested.annual_threshold").value(50000.0))
                .andExpect(jsonPath("$.data.threshold_rule").value("ANNUAL"))
                .andExpect(jsonPath("$.data.rule_effective_from").value("2026-04-01"));
        mvc.perform(delete(BASE + "/PROFESSIONAL_FEES/override").param("reason", "Back to the law"))
                .andExpect(status().isNoContent());
        verify(service).reset("PROFESSIONAL_FEES", "Back to the law");
    }

    @Test
    @DisplayName("GET list and history open to tds_rate.manage, settings.manage or statutory_report.read; none is 403")
    void readsOpenToThree() throws Exception {
        given(service.list()).willReturn(List.of(row()));
        given(service.history("PROFESSIONAL_FEES")).willReturn(List.of());

        for (String held : List.of(MANAGE, SETTINGS, STATUTORY)) {
            given(permissions.holds(any())).willAnswer(inv -> held.equals(inv.getArgument(0)));
            mvc.perform(get(BASE))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].kind_code").value("PROFESSIONAL_FEES"))
                    .andExpect(jsonPath("$.data[0].source").value("SUGGESTED"));
            mvc.perform(get(BASE + "/PROFESSIONAL_FEES/history")).andExpect(status().isOk());
        }

        given(permissions.holds(any())).willReturn(false);
        mvc.perform(get(BASE)).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/PROFESSIONAL_FEES/history")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("400 on a rate over 100 and on a missing reason, with the field named; 404 for an unknown kind")
    void errors() throws Exception {
        given(permissions.holds(any())).willReturn(true);
        given(service.save(eq("PROFESSIONAL_FEES"), any()))
                .willThrow(new TdsRateValidationException(
                        "The rate must be between 0 and 100",
                        Map.of("rate_percent", "The rate must be between 0 and 100")));
        mvc.perform(put(BASE + "/PROFESSIONAL_FEES")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rate_percent\":101,\"annual_threshold\":50000,\"no_pan_rate_percent\":20}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors.rate_percent").value("The rate must be between 0 and 100"));

        given(service.save(eq("TECHNICAL_FEES"), any()))
                .willThrow(new TdsRateValidationException(
                        "A reason is required: the rate 1.00% is below the suggested 2.00%",
                        Map.of("reason", "A reason is required: the rate 1.00% is below the suggested 2.00%")));
        mvc.perform(put(BASE + "/TECHNICAL_FEES")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.reason").exists());

        given(service.history("NOPE")).willThrow(new TdsRateNotFoundException("Unknown payment kind: NOPE"));
        mvc.perform(get(BASE + "/NOPE/history"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mvc.perform(put(BASE + "/PROFESSIONAL_FEES")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest());
    }
}
