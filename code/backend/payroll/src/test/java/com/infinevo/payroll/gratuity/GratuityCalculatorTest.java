package com.infinevo.payroll.gratuity;

import static com.infinevo.payroll.gratuity.GratuityWageBase.BASIC_DA;
import static com.infinevo.payroll.gratuity.GratuityWageBase.BASIC_DA_MIN_HALF_GROSS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GratuityCalculatorTest {

    private static GratuityCalculator.Result basicDa(
            LocalDate joined, LocalDate lastDay, GratuityReason reason, String basic, String da) {
        return GratuityCalculator.calculate(
                joined, lastDay, reason, BASIC_DA, new BigDecimal(basic), new BigDecimal(da), BigDecimal.ZERO);
    }

    @Test
    @DisplayName("Service under 4 years 240 days pays nothing on resignation")
    void tenureBelowFiveYearsReturnsZeroForResignation() {
        // 4 years 5 months
        GratuityCalculator.Result result = basicDa(
                LocalDate.of(2022, 1, 1),
                LocalDate.of(2026, 5, 31),
                GratuityReason.RESIGNATION,
                "50000.00",
                "10000.00");

        assertThat(result.eligible()).isFalse();
        assertThat(result.exemptFrom5YrRule()).isFalse();
        assertThat(result.calculatedAmount()).isEqualByComparingTo("0.00");
        assertThat(result.grossGratuityPayable()).isEqualByComparingTo("0.00");
        assertThat(result.taxExemptAmount()).isEqualByComparingTo("0.00");
        assertThat(result.taxableAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("The last working day counts: joined 1 Jan 2020, last day 31 Dec 2024 is five full years")
    void lastWorkingDayIsCounted() {
        GratuityCalculator.Result result = basicDa(
                LocalDate.of(2020, 1, 1), LocalDate.of(2024, 12, 31), GratuityReason.RESIGNATION, "26000.00", "0.00");

        assertThat(result.eligible()).isTrue();
        assertThat(result.completedYears()).isEqualTo(5);
        // 15 * 26000 * 5 / 26 = 75000.00
        assertThat(result.calculatedAmount()).isEqualByComparingTo("75000.00");
    }

    @Test
    @DisplayName("4 years plus 240 days of the fifth year qualifies and counts as 5 years; 239 days does not")
    void fourYearsTwoHundredFortyDaysQualifies() {
        LocalDate joined = LocalDate.of(2020, 1, 1);
        // The fifth year starts 1 Jan 2024; its 240th day is 27 Aug 2024.
        GratuityCalculator.Result day240 =
                basicDa(joined, LocalDate.of(2024, 8, 27), GratuityReason.RESIGNATION, "26000.00", "0.00");
        assertThat(day240.eligible()).isTrue();
        assertThat(day240.completedYears()).isEqualTo(5);
        assertThat(day240.calculatedAmount()).isEqualByComparingTo("75000.00");

        GratuityCalculator.Result day239 =
                basicDa(joined, LocalDate.of(2024, 8, 26), GratuityReason.RESIGNATION, "26000.00", "0.00");
        assertThat(day239.eligible()).isFalse();
        assertThat(day239.grossGratuityPayable()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("Employer termination follows the same 5-year rule as resignation")
    void terminationFollowsFiveYearRule() {
        GratuityCalculator.Result result = basicDa(
                LocalDate.of(2020, 1, 1), LocalDate.of(2025, 12, 31), GratuityReason.TERMINATION, "26000.00", "0.00");

        assertThat(result.eligible()).isTrue();
        assertThat(result.exemptFrom5YrRule()).isFalse();
        assertThat(result.completedYears()).isEqualTo(6);
    }

    @Test
    @DisplayName("Death or disablement waives 5-year rule")
    void deathWaivesFiveYearRule() {
        // 3 years 7 months -> 4 years
        GratuityCalculator.Result result =
                basicDa(LocalDate.of(2023, 1, 1), LocalDate.of(2026, 7, 31), GratuityReason.DEATH, "52000.00", "0.00");

        assertThat(result.eligible()).isTrue();
        assertThat(result.exemptFrom5YrRule()).isTrue();
        assertThat(result.completedYears()).isEqualTo(4);
        // 15 * 52000 * 4 / 26 = 120000.00
        assertThat(result.calculatedAmount()).isEqualByComparingTo("120000.00");
        assertThat(result.grossGratuityPayable()).isEqualByComparingTo("120000.00");
        assertThat(result.taxExemptAmount()).isEqualByComparingTo("120000.00");
        assertThat(result.taxableAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("Over six months rounds up; exactly six months is dropped")
    void sixMonthRoundingRule() {
        // 5 years 6 months 1 day -> 6 years
        GratuityCalculator.Result roundedUp = basicDa(
                LocalDate.of(2020, 1, 1), LocalDate.of(2025, 7, 1), GratuityReason.RESIGNATION, "26000.00", "0.00");
        assertThat(roundedUp.eligible()).isTrue();
        assertThat(roundedUp.completedYears()).isEqualTo(6);
        // 15 * 26000 * 6 / 26 = 90000.00
        assertThat(roundedUp.calculatedAmount()).isEqualByComparingTo("90000.00");

        // 5 years 6 months exactly -> 5 years
        GratuityCalculator.Result roundedDown = basicDa(
                LocalDate.of(2020, 1, 1), LocalDate.of(2025, 6, 30), GratuityReason.RESIGNATION, "26000.00", "0.00");
        assertThat(roundedDown.eligible()).isTrue();
        assertThat(roundedDown.completedYears()).isEqualTo(5);
        // 15 * 26000 * 5 / 26 = 75000.00
        assertThat(roundedDown.calculatedAmount()).isEqualByComparingTo("75000.00");
    }

    @Test
    @DisplayName("Wage base with the half-gross floor lifts a low Basic; BASIC_DA ignores the gross")
    void halfGrossFloor() {
        LocalDate joined = LocalDate.of(2020, 1, 1);
        LocalDate lastDay = LocalDate.of(2024, 12, 31);
        BigDecimal basic = new BigDecimal("20000.00");
        BigDecimal da = new BigDecimal("6000.00");
        BigDecimal gross = new BigDecimal("78000.00");

        GratuityCalculator.Result floored = GratuityCalculator.calculate(
                joined, lastDay, GratuityReason.RESIGNATION, BASIC_DA_MIN_HALF_GROSS, basic, da, gross);
        // Basic + DA 26000 is under half the gross 39000, so 39000 is used: 15 * 39000 * 5 / 26 = 112500.00
        assertThat(floored.gratuityWage()).isEqualByComparingTo("39000.00");
        assertThat(floored.calculatedAmount()).isEqualByComparingTo("112500.00");

        GratuityCalculator.Result plain =
                GratuityCalculator.calculate(joined, lastDay, GratuityReason.RESIGNATION, BASIC_DA, basic, da, gross);
        assertThat(plain.gratuityWage()).isEqualByComparingTo("26000.00");
        assertThat(plain.calculatedAmount()).isEqualByComparingTo("75000.00");

        // Basic + DA already over half the gross: the floor changes nothing.
        GratuityCalculator.Result highBasic = GratuityCalculator.calculate(
                joined,
                lastDay,
                GratuityReason.RESIGNATION,
                BASIC_DA_MIN_HALF_GROSS,
                new BigDecimal("50000.00"),
                BigDecimal.ZERO,
                gross);
        assertThat(highBasic.gratuityWage()).isEqualByComparingTo("50000.00");
    }

    @Test
    @DisplayName("Caps the payable amount at the 20 lakh ceiling and splits exempt from taxable")
    void capsAtStatutoryCeilingAndSplitsTax() {
        // 15 * 260000 * 20 / 26 = 30,00,000.00 -> capped at 20,00,000.00
        GratuityCalculator.Result capped = basicDa(
                LocalDate.of(2006, 1, 1),
                LocalDate.of(2025, 12, 31),
                GratuityReason.RETIREMENT,
                "200000.00",
                "60000.00");

        assertThat(capped.completedYears()).isEqualTo(20);
        assertThat(capped.calculatedAmount()).isEqualByComparingTo("3000000.00");
        assertThat(capped.grossGratuityPayable()).isEqualByComparingTo("2000000.00");
        assertThat(capped.taxExemptAmount()).isEqualByComparingTo("2000000.00");
        assertThat(capped.taxableAmount()).isEqualByComparingTo("0.00");

        // When actual gratuity paid is 25,00,000.00 -> 20,00,000.00 exempt, 5,00,000.00 taxable
        GratuityCalculator.Result excessPaid = GratuityCalculator.calculate(
                LocalDate.of(2006, 1, 1),
                LocalDate.of(2025, 12, 31),
                GratuityReason.RETIREMENT,
                BASIC_DA,
                new BigDecimal("200000.00"),
                new BigDecimal("60000.00"),
                BigDecimal.ZERO,
                new BigDecimal("2500000.00"));

        assertThat(excessPaid.grossGratuityPayable()).isEqualByComparingTo("2500000.00");
        assertThat(excessPaid.taxExemptAmount()).isEqualByComparingTo("2000000.00");
        assertThat(excessPaid.taxableAmount()).isEqualByComparingTo("500000.00");
    }

    @Test
    @DisplayName("Rejects exitDate earlier than joiningDate")
    void rejectsExitBeforeJoining() {
        assertThatThrownBy(() -> basicDa(
                        LocalDate.of(2025, 1, 1),
                        LocalDate.of(2024, 12, 31),
                        GratuityReason.RESIGNATION,
                        "30000.00",
                        "0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exitDate");
    }
}
