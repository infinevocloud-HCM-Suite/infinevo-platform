package com.infinevo.payroll.dashboard;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.shared.authz.PermissionService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Unit tests verifying W-126.3 dashboard response masking based on {@code payroll.run.view_amounts}. */
class PayrollDashboardControllerTest {

    private PayrollDashboardService dashboardService;
    private PermissionService permissionService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        dashboardService = mock(PayrollDashboardService.class);
        permissionService = mock(PermissionService.class);
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(new PayrollDashboardController(dashboardService, permissionService))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
        UUID runId = UUID.randomUUID();
        PayrollDashboardResponse.RunCard card = new PayrollDashboardResponse.RunCard(
                runId,
                "2026-10",
                PayRunStatus.PAID,
                LocalDate.of(2026, 10, 31),
                LocalDate.of(2026, 10, 31),
                10,
                1,
                null,
                null,
                new BigDecimal("100000.00"),
                new BigDecimal("15000.00"),
                new BigDecimal("85000.00"));
        given(dashboardService.summary(null))
                .willReturn(new PayrollDashboardResponse(
                        new PayrollDashboardResponse.Year(LocalDate.of(2026, 4, 1), LocalDate.of(2027, 3, 31)),
                        new PayrollDashboardResponse.Employees(
                                12,
                                new PayrollDashboardResponse.AsAtRun(runId, "2026-10", 10, 1, Map.of("NO_SALARY", 1L))),
                        card,
                        List.of(card),
                        List.of(new PayrollDashboardResponse.MonthRow(
                                runId,
                                "2026-10",
                                PayRunStatus.PAID,
                                PayRunType.REGULAR,
                                new BigDecimal("100000.00"),
                                new BigDecimal("15000.00"),
                                new BigDecimal("5000.00"),
                                new BigDecimal("85000.00"))),
                        new PayrollDashboardResponse.YearTotals(
                                new BigDecimal("100000.00"),
                                new BigDecimal("15000.00"),
                                new BigDecimal("5000.00"),
                                new BigDecimal("85000.00"),
                                1),
                        new PayrollDashboardResponse.Statutory(
                                new PayrollDashboardResponse.StatutoryTile(
                                        new BigDecimal("5000.00"), new BigDecimal("5000.00")),
                                new PayrollDashboardResponse.StatutoryTile(
                                        new BigDecimal("200.00"), new BigDecimal("800.00")),
                                new PayrollDashboardResponse.StatutoryTile(new BigDecimal("200.00"), null),
                                new PayrollDashboardResponse.StatutoryTile(new BigDecimal("5000.00"), null))));
    }

    @Test
    @DisplayName("Without payroll.run.view_amounts, money fields are masked while headcount and status stay")
    void blindProcessorGetsMaskedDashboard() throws Exception {
        given(permissionService.holds("payroll.run.view_amounts")).willReturn(false);

        mvc.perform(get("/api/v1/payroll/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.employees.active_today").value(12))
                .andExpect(jsonPath("$.data.current_run.status").value("PAID"))
                .andExpect(jsonPath("$.data.current_run.included").value(10))
                .andExpect(jsonPath("$.data.current_run.gross").doesNotExist())
                .andExpect(jsonPath("$.data.current_run.deductions").doesNotExist())
                .andExpect(jsonPath("$.data.current_run.net_pay").doesNotExist())
                .andExpect(jsonPath("$.data.months[0].gross").doesNotExist())
                .andExpect(jsonPath("$.data.months[0].net_pay").doesNotExist())
                .andExpect(jsonPath("$.data.year_totals").doesNotExist())
                .andExpect(jsonPath("$.data.statutory").doesNotExist());
    }

    @Test
    @DisplayName("With payroll.run.view_amounts, full monetary totals are returned")
    void withViewAmountsReturnsFullDashboard() throws Exception {
        given(permissionService.holds("payroll.run.view_amounts")).willReturn(true);

        mvc.perform(get("/api/v1/payroll/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current_run.net_pay").value(85000.0))
                .andExpect(jsonPath("$.data.months[0].gross").value(100000.0))
                .andExpect(jsonPath("$.data.year_totals.paid_runs").value(1))
                .andExpect(jsonPath("$.data.statutory.tds.employee").value(5000.0));
    }
}
