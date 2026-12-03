package com.infinevo.payroll.salary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.payrun.EarningFrequency;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-124.1: default months, the default split and the checks on a sent plan. */
class PayoutPlansTest {

    @Test
    @DisplayName("only a variable earning paid less often than monthly takes payout months")
    void periodic() {
        assertThat(PayoutPlans.periodic(true, "Half-Yearly")).contains(EarningFrequency.HALF_YEARLY);
        assertThat(PayoutPlans.periodic(true, "QUARTERLY")).contains(EarningFrequency.QUARTERLY);
        assertThat(PayoutPlans.periodic(true, "MONTHLY")).isEmpty();
        assertThat(PayoutPlans.periodic(false, "HALF_YEARLY")).isEmpty();
    }

    @Test
    @DisplayName("default plan splits the annual over the frequency's months and adds up exactly")
    void defaultPlan() {
        List<PayoutMonth> plan = PayoutPlans.defaultPlan(EarningFrequency.QUARTERLY, new BigDecimal("100000"));

        assertThat(plan).extracting(PayoutMonth::month).containsExactly(1, 4, 7, 10);
        assertThat(plan.get(0).amount()).isEqualByComparingTo("25000");
        assertThat(PayoutPlans.total(plan)).isEqualByComparingTo("100000");

        List<PayoutMonth> odd = PayoutPlans.defaultPlan(EarningFrequency.QUARTERLY, new BigDecimal("100"));
        assertThat(PayoutPlans.total(odd)).isEqualByComparingTo("100");
        assertThat(PayoutPlans.defaultPlan(EarningFrequency.HALF_YEARLY, new BigDecimal("1")))
                .extracting(PayoutMonth::month)
                .containsExactly(1, 7);
    }

    @Test
    @DisplayName("a sent plan is sorted by month; bad months, repeats and negative amounts are refused")
    void validated() {
        List<PayoutMonth> plan = PayoutPlans.validated(
                List.of(new PayoutMonth(9, new BigDecimal("2")), new PayoutMonth(3, new BigDecimal("1"))), "f");
        assertThat(plan).extracting(PayoutMonth::month).containsExactly(3, 9);

        assertThatThrownBy(() -> PayoutPlans.validated(List.of(), "f")).isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() -> PayoutPlans.validated(List.of(new PayoutMonth(13, BigDecimal.ONE)), "f"))
                .isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() -> PayoutPlans.validated(
                        List.of(new PayoutMonth(1, BigDecimal.ONE), new PayoutMonth(1, BigDecimal.TEN)), "f"))
                .isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() -> PayoutPlans.validated(List.of(new PayoutMonth(1, new BigDecimal("-1"))), "f"))
                .isInstanceOf(SalaryValidationException.class);
    }

    @Test
    @DisplayName("amountIn finds the month's amount or nothing")
    void amountIn() {
        List<PayoutMonth> plan = List.of(new PayoutMonth(7, new BigDecimal("5")));
        assertThat(PayoutPlans.amountIn(plan, YearMonth.of(2026, 7))).contains(new BigDecimal("5"));
        assertThat(PayoutPlans.amountIn(plan, YearMonth.of(2027, 1))).isEmpty();
    }

    @Test
    @DisplayName("W-124.2: HR's amount for January 2027 pays only in January 2027; other years pay the plan")
    void payAmountOnlyForItsPeriod() {
        List<PayoutMonth> plan = PayoutPlans.validated(
                List.of(new PayoutMonth(1, new BigDecimal("25000"), new BigDecimal("20000"), "2027-01")), "f");

        assertThat(PayoutPlans.amountIn(plan, YearMonth.of(2027, 1))).contains(new BigDecimal("20000.0000"));
        assertThat(PayoutPlans.amountIn(plan, YearMonth.of(2028, 1))).contains(new BigDecimal("25000.0000"));
        assertThat(PayoutPlans.total(plan)).isEqualByComparingTo("25000");
    }

    @Test
    @DisplayName("W-124.2: an amount to pay needs a YYYY-MM of the same month and cannot be negative")
    void payAmountChecks() {
        assertThatThrownBy(() -> PayoutPlans.validated(
                        List.of(new PayoutMonth(1, BigDecimal.TEN, BigDecimal.ONE, "2027-07")), "f"))
                .isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() ->
                        PayoutPlans.validated(List.of(new PayoutMonth(1, BigDecimal.TEN, BigDecimal.ONE, null)), "f"))
                .isInstanceOf(SalaryValidationException.class);
        assertThatThrownBy(() -> PayoutPlans.validated(
                        List.of(new PayoutMonth(1, BigDecimal.TEN, new BigDecimal("-1"), "2027-01")), "f"))
                .isInstanceOf(SalaryValidationException.class);
    }
}
