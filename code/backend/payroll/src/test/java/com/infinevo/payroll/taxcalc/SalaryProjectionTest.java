package com.infinevo.payroll.taxcalc;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.salary.PayoutMonth;
import com.infinevo.payroll.salary.SalaryComponentItemResponse;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.payroll.taxcalc.engine.SalaryProjection;
import com.infinevo.payroll.taxcalc.model.MonthProjection;
import com.infinevo.payroll.taxcalc.model.MonthSource;
import com.infinevo.payroll.taxcalc.model.SalaryProjectionResult;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SalaryProjection} annual salary projection engine (W-33.1 spec § 3, § 7).
 */
class SalaryProjectionTest {

    private static final FinancialYear FY_2025_2026 = FinancialYear.parse("2025-2026");
    private static final UUID EMPLOYEE_ID = UUID.randomUUID();
    private static final UUID BASIC_ID = UUID.randomUUID();
    private static final UUID HRA_ID = UUID.randomUUID();
    private static final UUID NON_TAXABLE_ALLOWANCE_ID = UUID.randomUUID();

    @Test
    @DisplayName("joined 2025-10-15, one version -> exactly 6 months projected (Oct to Mar)")
    void joinedMidYearProjectsRemainingMonths() {
        LocalDate dateOfJoining = LocalDate.of(2025, 10, 15);
        UUID versionId = UUID.randomUUID();

        SalaryVersionResponse version = new SalaryVersionResponse(
                versionId,
                EMPLOYEE_ID,
                LocalDate.of(2025, 10, 15),
                BigDecimal.valueOf(1200000),
                BigDecimal.valueOf(100000),
                false,
                null,
                "Initial",
                BigDecimal.ZERO,
                List.of(
                        new SalaryComponentItemResponse(
                                UUID.randomUUID(),
                                BASIC_ID,
                                "BASIC",
                                "Basic",
                                null,
                                null,
                                null,
                                BigDecimal.valueOf(50000),
                                BigDecimal.valueOf(600000),
                                true,
                                true,
                                "MONTHLY",
                                null),
                        new SalaryComponentItemResponse(
                                UUID.randomUUID(),
                                HRA_ID,
                                "HRA",
                                "HRA",
                                null,
                                null,
                                null,
                                BigDecimal.valueOf(25000),
                                BigDecimal.valueOf(300000),
                                true,
                                true,
                                "MONTHLY",
                                null)),
                List.of(),
                List.of());

        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026, dateOfJoining, date -> version, componentId -> true); // all taxable

        // 6 months (Oct, Nov, Dec, Jan, Feb, Mar) * (50k + 25k = 75k) = 4,50,000
        assertThat(result.months()).hasSize(6);
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("450000"));
    }

    @Test
    @DisplayName("mid-month joiner 2025-10-15: queries version as of joining date, counting October")
    void midMonthJoinerQueriesJoiningDateForJoiningMonth() {
        LocalDate dateOfJoining = LocalDate.of(2025, 10, 15);
        UUID versionId = UUID.randomUUID();

        SalaryVersionResponse version = new SalaryVersionResponse(
                versionId,
                EMPLOYEE_ID,
                LocalDate.of(2025, 10, 15),
                BigDecimal.valueOf(1200000),
                BigDecimal.valueOf(100000),
                false,
                null,
                "Initial",
                BigDecimal.ZERO,
                List.of(new SalaryComponentItemResponse(
                        UUID.randomUUID(),
                        BASIC_ID,
                        "BASIC",
                        "Basic",
                        null,
                        null,
                        null,
                        BigDecimal.valueOf(50000),
                        BigDecimal.valueOf(600000),
                        true,
                        true,
                        "MONTHLY",
                        null)),
                List.of(),
                List.of());

        // Resolver returns null for 2025-10-01, but returns version for 2025-10-15 onwards
        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026,
                dateOfJoining,
                date -> date.isBefore(dateOfJoining) ? null : version,
                componentId -> true);

        assertThat(result.months()).hasSize(6);
        assertThat(result.months().get(0).month()).isEqualTo(java.time.YearMonth.of(2025, 10));
        assertThat(result.months().get(0).taxableSalary()).isEqualTo(Money.of("50000"));
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("300000"));
    }

    @Test
    @DisplayName("revision from 2026-01-01 -> 3 + 3 months at the two rates")
    void revisionMidYearProjectsTwoRates() {
        LocalDate dateOfJoining = LocalDate.of(2025, 10, 1);
        UUID v1Id = UUID.randomUUID();
        UUID v2Id = UUID.randomUUID();

        SalaryVersionResponse v1 = new SalaryVersionResponse(
                v1Id,
                EMPLOYEE_ID,
                LocalDate.of(2025, 10, 1),
                BigDecimal.valueOf(1200000),
                BigDecimal.valueOf(100000),
                false,
                null,
                "Oct rate",
                BigDecimal.ZERO,
                List.of(new SalaryComponentItemResponse(
                        UUID.randomUUID(),
                        BASIC_ID,
                        "BASIC",
                        "Basic",
                        null,
                        null,
                        null,
                        BigDecimal.valueOf(60000),
                        BigDecimal.valueOf(720000),
                        true,
                        true,
                        "MONTHLY",
                        null)),
                List.of(),
                List.of());

        SalaryVersionResponse v2 = new SalaryVersionResponse(
                v2Id,
                EMPLOYEE_ID,
                LocalDate.of(2026, 1, 1),
                BigDecimal.valueOf(1500000),
                BigDecimal.valueOf(125000),
                false,
                null,
                "Jan revision",
                BigDecimal.valueOf(25),
                List.of(new SalaryComponentItemResponse(
                        UUID.randomUUID(),
                        BASIC_ID,
                        "BASIC",
                        "Basic",
                        null,
                        null,
                        null,
                        BigDecimal.valueOf(80000),
                        BigDecimal.valueOf(960000),
                        true,
                        true,
                        "MONTHLY",
                        null)),
                List.of(),
                List.of());

        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026,
                dateOfJoining,
                date -> date.isBefore(LocalDate.of(2026, 1, 1)) ? v1 : v2,
                componentId -> true);

        // Oct, Nov, Dec @ 60,000 = 1,80,000
        // Jan, Feb, Mar @ 80,000 = 2,40,000
        // Total = 4,20,000
        assertThat(result.months()).hasSize(6);
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("420000"));
    }

    @Test
    @DisplayName("non-taxable earning component is excluded from taxable salary sum")
    void nonTaxableEarningExcluded() {
        LocalDate dateOfJoining = LocalDate.of(2025, 4, 1);

        SalaryVersionResponse version = new SalaryVersionResponse(
                UUID.randomUUID(),
                EMPLOYEE_ID,
                LocalDate.of(2025, 4, 1),
                BigDecimal.valueOf(1200000),
                BigDecimal.valueOf(100000),
                false,
                null,
                "Version",
                BigDecimal.ZERO,
                List.of(
                        new SalaryComponentItemResponse(
                                UUID.randomUUID(),
                                BASIC_ID,
                                "BASIC",
                                "Basic",
                                null,
                                null,
                                null,
                                BigDecimal.valueOf(50000),
                                BigDecimal.valueOf(600000),
                                true,
                                true,
                                "MONTHLY",
                                null),
                        new SalaryComponentItemResponse(
                                UUID.randomUUID(),
                                NON_TAXABLE_ALLOWANCE_ID,
                                "EXEMPT_ALLOW",
                                "Exempt Allowance",
                                null,
                                null,
                                null,
                                BigDecimal.valueOf(10000),
                                BigDecimal.valueOf(120000),
                                true,
                                true,
                                "MONTHLY",
                                null)),
                List.of(),
                List.of());

        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026,
                dateOfJoining,
                date -> version,
                componentId -> !componentId.equals(NON_TAXABLE_ALLOWANCE_ID)); // only BASIC is taxable

        // 12 months @ 50,000 = 6,00,000 (10,000 exempt allowance excluded)
        assertThat(result.months()).hasSize(12);
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("600000"));
    }

    @Test
    @DisplayName("no version in force returns ZERO for month and adds assumption line")
    void noVersionInForceAddsZeroAndAssumption() {
        LocalDate dateOfJoining = LocalDate.of(2025, 4, 1);

        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026,
                dateOfJoining,
                date -> null, // no version
                componentId -> true);

        assertThat(result.months()).hasSize(12);
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.ZERO);
        assertThat(result.assumptions()).anyMatch(a -> a.contains("No salary structure in force for 2025-04"));
    }

    // W-128.1: paid months, payout months and one-time pay

    private static final UUID BONUS_ID = UUID.randomUUID();
    private static final LocalDate FY_START = LocalDate.of(2025, 4, 1);

    @Test
    @DisplayName("W-128.1: a paid month counts what the run paid, not the structure, payout or extras")
    void paidMonthOverridesStructure() {
        SalaryVersionResponse version =
                versionWithBonus(List.of(new PayoutMonth(4, new BigDecimal("120000"), null, null)));
        YearMonth april = YearMonth.of(2025, 4);

        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026,
                FY_START,
                date -> version,
                componentId -> true,
                month -> month.equals(april) ? Optional.of(Money.of("61234.50")) : Optional.empty(),
                month -> month.equals(april)
                        ? List.of(new SalaryProjection.Extra("Scheduled earning", Money.of("999")))
                        : List.of());

        MonthProjection paid = result.months().get(0);
        assertThat(paid.taxableSalary()).isEqualTo(Money.of("61234.50"));
        assertThat(paid.source()).isEqualTo(MonthSource.PAID);
        assertThat(paid.notes()).isEqualTo("Paid run");
        assertThat(paid.version()).isSameAs(version);
        assertThat(result.months().get(1).source()).isEqualTo(MonthSource.PROJECTED);
        // 61,234.50 + 11 x 50,000
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("611234.50"));
    }

    @Test
    @DisplayName("W-128.1: a paid month counts even with no salary version in force")
    void paidMonthWithoutVersion() {
        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026,
                FY_START,
                date -> null,
                componentId -> true,
                month -> month.equals(YearMonth.of(2025, 4)) ? Optional.of(Money.of("40000")) : Optional.empty(),
                month -> List.of());

        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("40000"));
        assertThat(result.assumptions()).noneMatch(a -> a.contains("No salary structure in force for 2025-04"));
    }

    @Test
    @DisplayName("W-128.1: a payout line counts in its payout month only, not planned / 12")
    void payoutMonthUsesPayoutAmount() {
        SalaryVersionResponse version =
                versionWithBonus(List.of(new PayoutMonth(1, new BigDecimal("120000"), null, null)));

        SalaryProjectionResult result =
                SalaryProjection.annual(FY_2025_2026, FY_START, date -> version, componentId -> true);

        assertThat(result.months().get(8).taxableSalary()).isEqualTo(Money.of("50000")); // December
        assertThat(result.months().get(9).taxableSalary()).isEqualTo(Money.of("170000")); // January
        assertThat(result.months().get(9).notes()).isEqualTo("Structure + Bonus payout 120000.00");
        assertThat(result.assumptions()).contains("2026-01: Structure + Bonus payout 120000.00");
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("720000"));
    }

    @Test
    @DisplayName("W-128.1: the amount HR set for a payout month wins, for that year only")
    void payoutMonthUsesEditedAmount() {
        SalaryVersionResponse editedThisYear = versionWithBonus(
                List.of(new PayoutMonth(1, new BigDecimal("120000"), new BigDecimal("80000"), "2026-01")));
        SalaryVersionResponse editedNextYear = versionWithBonus(
                List.of(new PayoutMonth(1, new BigDecimal("120000"), new BigDecimal("80000"), "2027-01")));

        assertThat(SalaryProjection.annual(FY_2025_2026, FY_START, date -> editedThisYear, componentId -> true)
                        .annualTaxableSalary())
                .isEqualTo(Money.of("680000"));
        assertThat(SalaryProjection.annual(FY_2025_2026, FY_START, date -> editedNextYear, componentId -> true)
                        .annualTaxableSalary())
                .isEqualTo(Money.of("720000"));
    }

    @Test
    @DisplayName("W-128.1: an extra is added once, in its own month, and named in the notes")
    void extraAddedOnce() {
        SalaryVersionResponse version = versionWithBonus(List.of());

        SalaryProjectionResult result = SalaryProjection.annual(
                FY_2025_2026,
                FY_START,
                date -> version,
                componentId -> componentId.equals(BASIC_ID),
                month -> Optional.empty(),
                month -> month.equals(YearMonth.of(2025, 12))
                        ? List.of(
                                new SalaryProjection.Extra("Scheduled earning Joining bonus 2 of 3", Money.of("5000")))
                        : List.of());

        assertThat(result.months().get(8).taxableSalary()).isEqualTo(Money.of("55000"));
        assertThat(result.months().get(8).notes()).isEqualTo("Structure + Scheduled earning Joining bonus 2 of 3");
        assertThat(result.annualTaxableSalary()).isEqualTo(Money.of("605000"));
    }

    @Test
    @DisplayName("W-128.1: with nothing paid and no extras the result is the structure-only one")
    void noSuppliersSameAsBefore() {
        SalaryVersionResponse version = versionWithBonus(List.of());

        SalaryProjectionResult structureOnly =
                SalaryProjection.annual(FY_2025_2026, FY_START, date -> version, componentId -> true);
        SalaryProjectionResult withEmpty = SalaryProjection.annual(
                FY_2025_2026,
                FY_START,
                date -> version,
                componentId -> true,
                month -> Optional.empty(),
                month -> List.of());

        assertThat(withEmpty).isEqualTo(structureOnly);
        // A line with no payout months keeps its monthly amount: 12 x (50,000 + 10,000)
        assertThat(structureOnly.annualTaxableSalary()).isEqualTo(Money.of("720000"));
        assertThat(structureOnly.months()).allSatisfy(month -> {
            assertThat(month.notes()).isEqualTo("Version effective from 2025-04-01");
            assertThat(month.source()).isEqualTo(MonthSource.PROJECTED);
        });
        assertThat(structureOnly.assumptions())
                .containsExactly(
                        "Salary projected to March with no exit date assumed",
                        "Employer NPS (80CCD(2)) not applied (deferred to W-26.x)");
    }

    /** BASIC 50,000 a month and a BONUS planned at 1,20,000 a year (10,000 a month) with the given payouts. */
    private static SalaryVersionResponse versionWithBonus(List<PayoutMonth> payouts) {
        return new SalaryVersionResponse(
                UUID.randomUUID(),
                EMPLOYEE_ID,
                FY_START,
                BigDecimal.valueOf(720000),
                BigDecimal.valueOf(60000),
                false,
                null,
                "test",
                BigDecimal.ZERO,
                List.of(
                        item(BASIC_ID, "BASIC", "Basic", 50000, List.of()),
                        item(BONUS_ID, "BONUS", "Bonus", 10000, payouts)),
                List.of(),
                List.of());
    }

    private static SalaryComponentItemResponse item(
            UUID componentId, String code, String name, long monthly, List<PayoutMonth> payouts) {
        return new SalaryComponentItemResponse(
                UUID.randomUUID(),
                componentId,
                code,
                name,
                null,
                null,
                null,
                BigDecimal.valueOf(monthly),
                BigDecimal.valueOf(monthly * 12),
                true,
                true,
                "YEARLY",
                null,
                false,
                null,
                null,
                payouts,
                null);
    }
}
