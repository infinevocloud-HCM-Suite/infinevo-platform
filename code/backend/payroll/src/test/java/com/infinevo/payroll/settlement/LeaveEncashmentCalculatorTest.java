package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.settlement.LeaveEncashmentCalculator.ExemptionInput;
import com.infinevo.payroll.settlement.LeaveEncashmentCalculator.LeaveDays;
import com.infinevo.payroll.settlement.LeaveEncashmentCalculator.Result;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LeaveEncashmentCalculatorTest {

    // Basic 24,000 + DA 6,000 = 30,000; gross 60,000.
    private static final SettlementWages WAGES =
            new SettlementWages(new BigDecimal("24000"), new BigDecimal("6000"), new BigDecimal("60000"));

    private static LeaveDays earned(String days) {
        return new LeaveDays(UUID.randomUUID(), "EL", "Earned Leave", new BigDecimal(days));
    }

    private static ExemptionInput plenty() {
        return new ExemptionInput(new BigDecimal("30000"), 10, BigDecimal.ZERO, false);
    }

    @Test
    @DisplayName("Each company rule gives its own day rate")
    void dayRatePerRule() {
        assertThat(LeaveEncashmentCalculator.dayRate(LeaveDayRate.BASIC_DA_30, WAGES))
                .isEqualByComparingTo("1000.00");
        assertThat(LeaveEncashmentCalculator.dayRate(LeaveDayRate.BASIC_DA_26, WAGES))
                .isEqualByComparingTo("1153.85");
        assertThat(LeaveEncashmentCalculator.dayRate(LeaveDayRate.GROSS_30, WAGES))
                .isEqualByComparingTo("2000.00");
    }

    @Test
    @DisplayName("Ten days at the default rule pay 10,000, all tax-free when no limit bites")
    void defaultRule() {
        Result r =
                LeaveEncashmentCalculator.calculate(List.of(earned("10")), WAGES, LeaveDayRate.BASIC_DA_30, plenty());

        assertThat(r.amount()).isEqualByComparingTo("10000.00");
        assertThat(r.totalDays()).isEqualByComparingTo("10");
        assertThat(r.taxExemptAmount()).isEqualByComparingTo("10000.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("Several leave types add up; half days count; a zero balance is left out")
    void severalTypes() {
        Result r = LeaveEncashmentCalculator.calculate(
                List.of(earned("10"), earned("2.5"), earned("0")), WAGES, LeaveDayRate.BASIC_DA_30, plenty());

        assertThat(r.types()).hasSize(2);
        assertThat(r.totalDays()).isEqualByComparingTo("12.5");
        assertThat(r.amount()).isEqualByComparingTo("12500.00");
    }

    @Test
    @DisplayName("Paid on gross, the part above the Basic + DA value of the days is taxable")
    void grossRuleLeavesATaxablePart() {
        Result r = LeaveEncashmentCalculator.calculate(List.of(earned("10")), WAGES, LeaveDayRate.GROSS_30, plenty());

        // Paid 10 x 2,000 = 20,000; the 30-days-per-year limb values 10 days at 30,000 / 30 = 10,000.
        assertThat(r.amount()).isEqualByComparingTo("20000.00");
        assertThat(r.thirtyDaysPerYearValue()).isEqualByComparingTo("10000.00");
        assertThat(r.taxExemptAmount()).isEqualByComparingTo("10000.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("10000.00");
    }

    @Test
    @DisplayName("At most 30 days per completed year are tax-free")
    void thirtyDaysPerYearLimb() {
        ExemptionInput oneYear = new ExemptionInput(new BigDecimal("30000"), 1, BigDecimal.ZERO, false);
        Result r = LeaveEncashmentCalculator.calculate(List.of(earned("45")), WAGES, LeaveDayRate.BASIC_DA_30, oneYear);

        assertThat(r.amount()).isEqualByComparingTo("45000.00");
        assertThat(r.taxExemptAmount()).isEqualByComparingTo("30000.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("15000.00");
    }

    @Test
    @DisplayName("Under one completed year nothing is tax-free")
    void noCompletedYear() {
        ExemptionInput none = new ExemptionInput(new BigDecimal("30000"), 0, BigDecimal.ZERO, false);
        Result r = LeaveEncashmentCalculator.calculate(List.of(earned("5")), WAGES, LeaveDayRate.BASIC_DA_30, none);

        assertThat(r.taxExemptAmount()).isEqualByComparingTo("0.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("5000.00");
    }

    @Test
    @DisplayName("Ten months' average salary caps the tax-free part")
    void tenMonthsLimb() {
        SettlementWages high = new SettlementWages(new BigDecimal("300000"), BigDecimal.ZERO, new BigDecimal("300000"));
        // Average of the last ten months was lower than today's pay.
        ExemptionInput input = new ExemptionInput(new BigDecimal("100000"), 30, BigDecimal.ZERO, false);
        Result r = LeaveEncashmentCalculator.calculate(List.of(earned("300")), high, LeaveDayRate.BASIC_DA_30, input);

        // Paid 300 x 10,000 = 30,00,000. Ceiling 25,00,000; ten months 10,00,000; 300 days at
        // 1,00,000 / 30 = 10,00,000. Least is 10,00,000.
        assertThat(r.amount()).isEqualByComparingTo("3000000.00");
        assertThat(r.tenMonthsSalary()).isEqualByComparingTo("1000000.00");
        assertThat(r.taxExemptAmount()).isEqualByComparingTo("1000000.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("2000000.00");
    }

    @Test
    @DisplayName("The lifetime ceiling is reduced by what an earlier employer already exempted")
    void lifetimeCeilingLimb() {
        SettlementWages high = new SettlementWages(new BigDecimal("300000"), BigDecimal.ZERO, new BigDecimal("300000"));
        ExemptionInput input = new ExemptionInput(new BigDecimal("300000"), 30, new BigDecimal("2400000"), false);
        Result r = LeaveEncashmentCalculator.calculate(List.of(earned("100")), high, LeaveDayRate.BASIC_DA_30, input);

        assertThat(r.amount()).isEqualByComparingTo("1000000.00");
        assertThat(r.ceilingLeft()).isEqualByComparingTo("100000.00");
        assertThat(r.taxExemptAmount()).isEqualByComparingTo("100000.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("900000.00");
    }

    @Test
    @DisplayName("An earlier exemption above the ceiling leaves nothing tax-free, never a negative")
    void ceilingAlreadyUsedUp() {
        ExemptionInput input = new ExemptionInput(new BigDecimal("30000"), 10, new BigDecimal("2600000"), false);
        Result r = LeaveEncashmentCalculator.calculate(List.of(earned("10")), WAGES, LeaveDayRate.BASIC_DA_30, input);

        assertThat(r.ceilingLeft()).isEqualByComparingTo("0.00");
        assertThat(r.taxExemptAmount()).isEqualByComparingTo("0.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("10000.00");
    }

    @Test
    @DisplayName("On death the whole amount is tax-free")
    void deathIsWhollyExempt() {
        ExemptionInput death = new ExemptionInput(new BigDecimal("30000"), 0, BigDecimal.ZERO, true);
        Result r = LeaveEncashmentCalculator.calculate(List.of(earned("10")), WAGES, LeaveDayRate.GROSS_30, death);

        assertThat(r.taxExemptAmount()).isEqualByComparingTo("20000.00");
        assertThat(r.taxableAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("No encashable leave gives a zero result")
    void nothingToEncash() {
        Result r = LeaveEncashmentCalculator.calculate(List.of(), WAGES, LeaveDayRate.BASIC_DA_30, plenty());

        assertThat(r.types()).isEmpty();
        assertThat(r.amount()).isEqualByComparingTo("0.00");
        assertThat(r.taxExemptAmount()).isEqualByComparingTo("0.00");
    }
}
