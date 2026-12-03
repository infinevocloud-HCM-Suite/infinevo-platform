package com.infinevo.payroll.salary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.statutory.settings.EpfSetting;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-124.1: a variable line with payout months is the sum of its payouts a year (monthly = annual / 12);
 * a line without them keeps a FLAT value as a monthly amount. The line's in-CTC flag decides whether it
 * counts toward CTC.
 */
class SalarySplitCalculatorPeriodicTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID EMPLOYEE = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final LocalDate FROM = LocalDate.of(2026, 4, 1);

    private static final UUID BASIC_ID = UUID.randomUUID();
    private static final UUID HRA_ID = UUID.randomUUID();
    private static final UUID CONV_ID = UUID.randomUUID();
    private static final UUID FIXED_ID = UUID.randomUUID();
    private static final UUID BONUS_ID = UUID.randomUUID();

    @Test
    @DisplayName("payouts 30,000 + 20,000: annual 50,000, monthly 4,166.6667")
    void plannedAnnualIsTheSum() {
        SalarySplitCalculator.SplitOutput split = SalarySplitCalculator.resolve(
                new BigDecimal("50000"), List.of(bonus("50000", true, true)), List.of(), List.of());

        SalarySplitCalculator.CalculatedResult bonus = line(split, BONUS_ID);
        assertThat(bonus.annualAmount()).isEqualByComparingTo("50000.00");
        assertThat(bonus.monthlyAmount()).isEqualByComparingTo("4166.6667");
    }

    @Test
    @DisplayName("without payout months a FLAT value stays a monthly amount")
    void withoutPlanStaysMonthly() {
        SalarySplitCalculator.SplitOutput split = SalarySplitCalculator.resolve(
                new BigDecimal("120000"), List.of(bonus(null, true, true)), List.of(), List.of());

        assertThat(line(split, BONUS_ID).annualAmount()).isEqualByComparingTo("120000.00");
    }

    @Test
    @DisplayName("migrated P063 shape: bonus 50,000 a year in CTC, CTC 5,10,008 -> Fixed Allowance 12,034")
    void balancesWithBonusInCtc() {
        assertThat(fixedAllowance(new BigDecimal("510008"), true)).isEqualByComparingTo("12034.00");
    }

    @Test
    @DisplayName("same bonus switched out of CTC for this employee: CTC 4,60,008 gives the same Fixed Allowance")
    void bonusOutsideCtcIsNotBalanced() {
        assertThat(fixedAllowance(new BigDecimal("460008"), false)).isEqualByComparingTo("12034.00");
    }

    private static BigDecimal fixedAllowance(BigDecimal ctc, boolean bonusInCtc) {
        EpfSetting epf = new EpfSetting(TENANT);
        epf.setEnabled(true);
        epf.setIncludeEmployerInCtc(true);
        epf.setIncludeEdliInCtc(false);
        epf.setIncludeAdminInCtc(false);
        EmployeeStatutoryProfile profile = new EmployeeStatutoryProfile(TENANT, EMPLOYEE, "system");
        profile.setEligibleForPf(true);
        SalarySplitCalculator.StatutoryInputs st =
                new SalarySplitCalculator.StatutoryInputs(profile, epf, null, null, FROM);

        SalarySplitCalculator.SplitOutput split = SalarySplitCalculator.resolveWithBalancing(
                ctc,
                List.of(
                        flat(BASIC_ID, "BASIC", "15000", false),
                        flat(HRA_ID, "HOUSE_RENT_ALLOWANCE", "7500", false),
                        flat(CONV_ID, "CONVEYANCE_ALLOWANCE", "2000", false),
                        flat(FIXED_ID, "FIXED_ALLOWANCE", "0", true),
                        bonus("50000", true, bonusInCtc)),
                List.of(),
                List.of(),
                st);

        assertThat(line(split, BONUS_ID).annualAmount()).isEqualByComparingTo("50000.00");
        BigDecimal statutory =
                SalarySplitCalculator.includedStatutoryAnnual(SalarySplitCalculator.deriveStatutory(split, st));
        assertThatCode(() -> SalarySplitCalculator.validateCtcBalance(ctc, split, statutory))
                .doesNotThrowAnyException();
        return line(split, FIXED_ID).monthlyAmount();
    }

    private static SalarySplitCalculator.ComponentInput bonus(String plannedAnnual, boolean variable, boolean inCtc) {
        return new SalarySplitCalculator.ComponentInput(
                BONUS_ID,
                "BONUS",
                "Bonus",
                CalculationType.FLAT,
                new BigDecimal("10000"),
                null,
                inCtc,
                "Bonus",
                "HALF_YEARLY",
                null,
                false,
                false,
                variable,
                plannedAnnual == null ? null : new BigDecimal(plannedAnnual));
    }

    private static SalarySplitCalculator.ComponentInput flat(UUID id, String code, String value, boolean balancing) {
        return new SalarySplitCalculator.ComponentInput(
                id,
                code,
                code,
                CalculationType.FLAT,
                new BigDecimal(value),
                null,
                true,
                code,
                "MONTHLY",
                null,
                balancing,
                false,
                false);
    }

    private static SalarySplitCalculator.CalculatedResult line(SalarySplitCalculator.SplitOutput split, UUID id) {
        return split.earnings().stream()
                .filter(e -> id.equals(e.componentId()))
                .findFirst()
                .orElseThrow();
    }
}
