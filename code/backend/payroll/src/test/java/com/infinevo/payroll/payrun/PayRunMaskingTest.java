package com.infinevo.payroll.payrun;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.dashboard.PayrollDashboardResponse;
import com.infinevo.payroll.dashboard.PayrollDashboardService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for W-126.3 blind pay run response masking helpers. */
class PayRunMaskingTest {

    @Test
    @DisplayName("PayRunService.mask clears monetary totals on PayRunResponse while preserving status and counts")
    void maskPayRunResponse() {
        UUID id = UUID.randomUUID();
        PayRunResponse run = new PayRunResponse(
                id,
                "2026-10",
                LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 10, 31),
                LocalDate.of(2026, 10, 25),
                LocalDate.of(2026, 10, 31),
                PayRunType.FINAL_SETTLEMENT,
                "Leaver settlement",
                PayRunStatus.COMPUTED,
                12,
                2,
                new BigDecimal("500000.00"),
                new BigDecimal("75000.00"),
                new BigDecimal("425000.00"),
                1,
                Instant.now(),
                null,
                Instant.now(),
                "admin-sub",
                "Alice Admin",
                null,
                null,
                null,
                "job-1",
                1,
                Instant.now(),
                12,
                12,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now(),
                3L,
                LocalDate.of(2026, 10, 15),
                Boolean.TRUE);

        PayRunResponse masked = PayRunService.mask(run);

        assertThat(masked.id()).isEqualTo(id);
        assertThat(masked.period()).isEqualTo("2026-10");
        assertThat(masked.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(masked.includedCount()).isEqualTo(12);
        assertThat(masked.skippedCount()).isEqualTo(2);
        assertThat(masked.negativeNetCount()).isEqualTo(1);
        assertThat(masked.lockedByName()).isEqualTo("Alice Admin");
        assertThat(masked.inputsSinceCompute()).isEqualTo(3L);
        assertThat(masked.settlementLastDay()).isEqualTo(LocalDate.of(2026, 10, 15));
        assertThat(masked.settlementIncludesSalary()).isTrue();
        assertThat(masked.totalGross()).isNull();
        assertThat(masked.totalDeductions()).isNull();
        assertThat(masked.totalNetPay()).isNull();
        assertThat(PayRunService.mask((PayRunResponse) null)).isNull();
    }

    @Test
    @DisplayName(
            "PayRunService.mask clears salary version and money on EmployeePayRunResponse while preserving attendance/status")
    void maskEmployeePayRunResponse() {
        UUID rowId = UUID.randomUUID();
        UUID empId = UUID.randomUUID();
        UUID salaryVersionId = UUID.randomUUID();
        EmployeePayRunResponse row = new EmployeePayRunResponse(
                rowId,
                empId,
                "EMP-101",
                "Priya Patel",
                InclusionStatus.INCLUDED,
                null,
                salaryVersionId,
                new BigDecimal("80000.00"),
                new BigDecimal("2000.00"),
                new BigDecimal("3600.00"),
                new BigDecimal("9600.00"),
                new BigDecimal("72400.00"),
                new BigDecimal("1.0"),
                BigDecimal.ZERO,
                new BigDecimal("21.0"),
                0,
                Instant.now(),
                null,
                "Prorated");

        EmployeePayRunResponse masked = PayRunService.mask(row);

        assertThat(masked.id()).isEqualTo(rowId);
        assertThat(masked.employeeId()).isEqualTo(empId);
        assertThat(masked.employeeNumber()).isEqualTo("EMP-101");
        assertThat(masked.employeeName()).isEqualTo("Priya Patel");
        assertThat(masked.inclusionStatus()).isEqualTo(InclusionStatus.INCLUDED);
        assertThat(masked.lopDays()).isEqualByComparingTo("1.0");
        assertThat(masked.paidDays()).isEqualByComparingTo("21.0");
        assertThat(masked.computationNote()).isEqualTo("Prorated");
        assertThat(masked.salaryVersionId()).isNull();
        assertThat(masked.grossEarnings()).isNull();
        assertThat(masked.totalReimbursements()).isNull();
        assertThat(masked.totalBenefits()).isNull();
        assertThat(masked.totalDeductions()).isNull();
        assertThat(masked.netPay()).isNull();
        assertThat(PayRunService.mask((EmployeePayRunResponse) null)).isNull();
    }

    @Test
    @DisplayName("W-128.3: PayRunService.mask takes the suggested annual tax out of the row note, wherever it sits")
    void maskDropsSuggestedTaxFromNote() {
        assertThat(maskedNote("TDS suggestion pending: annual tax 2224800.00 suggested on 2026-12-29;"
                        + " the officer's figure is used until it is applied"))
                .isEqualTo("TDS suggestion pending: annual tax suggested on 2026-12-29;"
                        + " the officer's figure is used until it is applied");
        assertThat(maskedNote("Prorated; TDS suggestion pending: annual tax 2224800.00 suggested on 2026-12-29"))
                .isEqualTo("Prorated; TDS suggestion pending: annual tax suggested on 2026-12-29");
        assertThat(maskedNote(null)).isNull();
    }

    private static String maskedNote(String note) {
        return PayRunService.mask(new EmployeePayRunResponse(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "EMP-101",
                        "Priya Patel",
                        InclusionStatus.INCLUDED,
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
                        0,
                        null,
                        null,
                        note))
                .computationNote();
    }

    @Test
    @DisplayName("PayrollDashboardService.mask clears yearTotals, statutory, and all run/month money fields")
    void maskDashboardResponse() {
        UUID runId = UUID.randomUUID();
        PayrollDashboardResponse.RunCard card = new PayrollDashboardResponse.RunCard(
                runId,
                "2026-10",
                PayRunStatus.COMPUTED,
                LocalDate.of(2026, 10, 31),
                null,
                15,
                2,
                15,
                15,
                new BigDecimal("300000.00"),
                new BigDecimal("40000.00"),
                new BigDecimal("260000.00"));
        PayrollDashboardResponse response = new PayrollDashboardResponse(
                new PayrollDashboardResponse.Year(LocalDate.of(2026, 4, 1), LocalDate.of(2027, 3, 31)),
                new PayrollDashboardResponse.Employees(
                        20, new PayrollDashboardResponse.AsAtRun(runId, "2026-10", 15, 2, Map.of("NO_SALARY", 2L))),
                card,
                List.of(card),
                List.of(new PayrollDashboardResponse.MonthRow(
                        runId,
                        "2026-10",
                        PayRunStatus.COMPUTED,
                        PayRunType.REGULAR,
                        new BigDecimal("300000.00"),
                        new BigDecimal("40000.00"),
                        new BigDecimal("15000.00"),
                        new BigDecimal("260000.00"))),
                new PayrollDashboardResponse.YearTotals(
                        new BigDecimal("300000.00"),
                        new BigDecimal("40000.00"),
                        new BigDecimal("15000.00"),
                        new BigDecimal("260000.00"),
                        1),
                new PayrollDashboardResponse.Statutory(
                        new PayrollDashboardResponse.StatutoryTile(new BigDecimal("18000"), new BigDecimal("18000")),
                        new PayrollDashboardResponse.StatutoryTile(new BigDecimal("750"), new BigDecimal("3250")),
                        new PayrollDashboardResponse.StatutoryTile(new BigDecimal("2000"), null),
                        new PayrollDashboardResponse.StatutoryTile(new BigDecimal("15000"), null)));

        PayrollDashboardResponse masked = PayrollDashboardService.mask(response);

        assertThat(masked.employees().activeToday()).isEqualTo(20);
        assertThat(masked.employees().asAtRun().included()).isEqualTo(15);
        assertThat(masked.currentRun().status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(masked.currentRun().included()).isEqualTo(15);
        assertThat(masked.currentRun().gross()).isNull();
        assertThat(masked.currentRun().deductions()).isNull();
        assertThat(masked.currentRun().netPay()).isNull();
        assertThat(masked.recentRuns()).hasSize(1);
        assertThat(masked.recentRuns().get(0).netPay()).isNull();
        assertThat(masked.months()).hasSize(1);
        assertThat(masked.months().get(0).period()).isEqualTo("2026-10");
        assertThat(masked.months().get(0).gross()).isNull();
        assertThat(masked.months().get(0).deductions()).isNull();
        assertThat(masked.months().get(0).tax()).isNull();
        assertThat(masked.months().get(0).netPay()).isNull();
        assertThat(masked.yearTotals()).isNull();
        assertThat(masked.statutory()).isNull();
        assertThat(PayrollDashboardService.mask(null)).isNull();
    }
}
