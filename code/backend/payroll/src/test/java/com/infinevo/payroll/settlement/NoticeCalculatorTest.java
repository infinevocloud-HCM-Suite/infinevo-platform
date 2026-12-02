package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.settlement.NoticeCalculator.Direction;
import com.infinevo.payroll.settlement.NoticeCalculator.Result;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NoticeCalculatorTest {

    // Basic 24,000; gross 60,000.
    private static final SettlementWages WAGES =
            new SettlementWages(new BigDecimal("24000"), new BigDecimal("6000"), new BigDecimal("60000"));

    private static Result calc(Integer required, LocalDate given, LocalDate lastDay, SettlementReason reason) {
        return NoticeCalculator.calculate(required, given, lastDay, reason, WAGES, NoticeDayRate.GROSS_30);
    }

    @Test
    @DisplayName("Resigned and left 20 days early: 20 days of gross are recovered")
    void resignationShortfallIsRecovered() {
        // Notice given 1 June, last day 10 June: 10 days served of 30.
        Result r = calc(30, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 10), SettlementReason.RESIGNATION);

        assertThat(r.direction()).isEqualTo(Direction.RECOVERY);
        assertThat(r.servedDays()).isEqualTo(10);
        assertThat(r.shortfallDays()).isEqualTo(20);
        assertThat(r.dayRate()).isEqualByComparingTo("2000.00");
        assertThat(r.amount()).isEqualByComparingTo("40000.00");
    }

    @Test
    @DisplayName("Company ended the employment 20 days early: 20 days are paid")
    void terminationShortfallIsPaid() {
        Result r = calc(30, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 10), SettlementReason.TERMINATION);

        assertThat(r.direction()).isEqualTo(Direction.PAYOUT);
        assertThat(r.amount()).isEqualByComparingTo("40000.00");
    }

    @Test
    @DisplayName("Both the notice day and the last working day count: 1 to 30 June is 30 days served")
    void fullNoticeServed() {
        Result r = calc(30, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), SettlementReason.RESIGNATION);

        assertThat(r.direction()).isEqualTo(Direction.NONE);
        assertThat(r.servedDays()).isEqualTo(30);
        assertThat(r.shortfallDays()).isZero();
        assertThat(r.amount()).isEqualByComparingTo("0.00");

        Result oneShort = calc(30, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 29), SettlementReason.RESIGNATION);
        assertThat(oneShort.shortfallDays()).isEqualTo(1);
        assertThat(oneShort.amount()).isEqualByComparingTo("2000.00");
    }

    @Test
    @DisplayName("Serving longer than required owes nothing either way")
    void longerThanRequired() {
        Result r = calc(30, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 30), SettlementReason.RESIGNATION);

        assertThat(r.direction()).isEqualTo(Direction.NONE);
        assertThat(r.shortfallDays()).isZero();
    }

    @Test
    @DisplayName("The Basic rule values a day at Basic / 30")
    void basicRule() {
        Result r = NoticeCalculator.calculate(
                30,
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2026, 6, 10),
                SettlementReason.RESIGNATION,
                WAGES,
                NoticeDayRate.BASIC_30);

        assertThat(r.dayRate()).isEqualByComparingTo("800.00");
        assertThat(r.amount()).isEqualByComparingTo("16000.00");
    }

    @Test
    @DisplayName("Retirement, death and disablement carry no notice")
    void reasonsWithoutNotice() {
        for (SettlementReason reason : new SettlementReason[] {
            SettlementReason.RETIREMENT, SettlementReason.DEATH, SettlementReason.DISABLEMENT
        }) {
            Result r = calc(30, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 10), reason);
            assertThat(r.direction()).isEqualTo(Direction.NONE);
            assertThat(r.amount()).isEqualByComparingTo("0.00");
            assertThat(r.note()).isNotBlank();
        }
    }

    @Test
    @DisplayName("No notice period, or no notice date, works nothing out and says why")
    void missingInputs() {
        Result noPeriod = calc(null, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 10), SettlementReason.RESIGNATION);
        assertThat(noPeriod.direction()).isEqualTo(Direction.NONE);
        assertThat(noPeriod.note()).contains("no notice period");

        Result noDate = calc(30, null, LocalDate.of(2026, 6, 10), SettlementReason.RESIGNATION);
        assertThat(noDate.direction()).isEqualTo(Direction.NONE);
        assertThat(noDate.requiredDays()).isEqualTo(30);
        assertThat(noDate.note()).contains("No notice date");
    }

    @Test
    @DisplayName("A notice date after the last working day is refused")
    void noticeAfterLastDay() {
        assertThatThrownBy(() ->
                        calc(30, LocalDate.of(2026, 6, 11), LocalDate.of(2026, 6, 10), SettlementReason.RESIGNATION))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
