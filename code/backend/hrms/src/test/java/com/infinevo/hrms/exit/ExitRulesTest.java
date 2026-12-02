package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.exit.ExitReason;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-103 §3: the date rules, the suggested last day, the notice shortfall and who may withdraw or leave. */
class ExitRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 10);

    @Test
    @DisplayName("The suggested last day is today plus the notice period; none on record suggests nothing")
    void suggestedLastDay() {
        assertThat(ExitRules.suggestedLastDay(TODAY, 30)).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(ExitRules.suggestedLastDay(TODAY, 0)).isEqualTo(TODAY);
        assertThat(ExitRules.suggestedLastDay(TODAY, null)).isNull();
    }

    @Test
    @DisplayName("Shortfall counts both ends, as W-90 does, only for resignation and termination, never below zero")
    void noticeShortfall() {
        // 10 Nov to 19 Nov is 10 days served of 30.
        assertThat(ExitRules.noticeShortfall(ExitReason.RESIGNATION, 30, TODAY, TODAY.plusDays(9)))
                .isEqualTo(20);
        assertThat(ExitRules.noticeShortfall(ExitReason.TERMINATION, 30, TODAY, TODAY.plusDays(29)))
                .isZero();
        assertThat(ExitRules.noticeShortfall(ExitReason.RESIGNATION, 30, TODAY, TODAY.plusDays(60)))
                .isZero();
        assertThat(ExitRules.noticeShortfall(ExitReason.RETIREMENT, 30, TODAY, TODAY))
                .isNull();
        assertThat(ExitRules.noticeShortfall(ExitReason.DEATH, 30, TODAY, TODAY))
                .isNull();
        assertThat(ExitRules.noticeShortfall(ExitReason.RESIGNATION, null, TODAY, TODAY))
                .isNull();
        assertThat(ExitRules.noticeShortfall(ExitReason.RESIGNATION, 30, null, TODAY))
                .isNull();
    }

    @Test
    @DisplayName("Mark as left opens the day after the last working day, for a confirmed exit only")
    void canMarkAsLeft() {
        assertThat(ExitRules.canMarkAsLeft(ExitStatus.CONFIRMED, TODAY.minusDays(1), TODAY))
                .isTrue();
        assertThat(ExitRules.canMarkAsLeft(ExitStatus.CONFIRMED, TODAY, TODAY)).isFalse();
        assertThat(ExitRules.canMarkAsLeft(ExitStatus.CONFIRMED, TODAY.plusDays(1), TODAY))
                .isFalse();
        for (ExitStatus status : ExitStatus.values()) {
            if (status != ExitStatus.CONFIRMED) {
                assertThat(ExitRules.canMarkAsLeft(status, TODAY.minusDays(5), TODAY))
                        .as(status.name())
                        .isFalse();
            }
        }
    }

    @Test
    @DisplayName("Only the employee's own resignation can be withdrawn, and only before HR confirms (P1)")
    void canWithdraw() {
        assertThat(ExitRules.canWithdraw(ExitSource.EMPLOYEE, ExitStatus.SUBMITTED))
                .isTrue();
        assertThat(ExitRules.canWithdraw(ExitSource.EMPLOYEE, ExitStatus.WAITING_HR))
                .isTrue();
        assertThat(ExitRules.canWithdraw(ExitSource.EMPLOYEE, ExitStatus.CONFIRMED))
                .isFalse();
        assertThat(ExitRules.canWithdraw(ExitSource.EMPLOYEE, ExitStatus.LEFT)).isFalse();
        assertThat(ExitRules.canWithdraw(ExitSource.HR, ExitStatus.WAITING_HR)).isFalse();
        assertThat(ExitRules.canWithdraw(ExitSource.AI, ExitStatus.WAITING_HR)).isFalse();
    }

    @Test
    @DisplayName("The last day is required and may not fall before joining or before the notice date")
    void lastDayChecks() {
        LocalDate joined = LocalDate.of(2022, 4, 1);
        Map<String, String> errors = new HashMap<>();
        ExitRules.checkLastDay(errors, joined, TODAY, TODAY);
        assertThat(errors).isEmpty();

        ExitRules.checkLastDay(errors, joined, TODAY, null);
        assertThat(errors).containsKey("lastWorkingDay");

        errors.clear();
        ExitRules.checkLastDay(errors, joined, null, joined.minusDays(1));
        assertThat(errors.get("lastWorkingDay")).contains("joining");

        errors.clear();
        ExitRules.checkLastDay(errors, joined, TODAY, TODAY.minusDays(1));
        assertThat(errors.get("lastWorkingDay")).contains("notice date");
    }

    @Test
    @DisplayName("Notice dates: required for resignation and termination, not kept for death or disablement")
    void noticeDateByReason() {
        assertThat(ExitRules.noticeDateRequired(ExitReason.RESIGNATION)).isTrue();
        assertThat(ExitRules.noticeDateRequired(ExitReason.TERMINATION)).isTrue();
        assertThat(ExitRules.noticeDateRequired(ExitReason.RETIREMENT)).isFalse();
        assertThat(ExitRules.noticeDateApplies(ExitReason.RETIREMENT)).isTrue();
        assertThat(ExitRules.noticeDateApplies(ExitReason.DEATH)).isFalse();
        assertThat(ExitRules.noticeDateApplies(ExitReason.DISABLEMENT)).isFalse();
    }

    @Test
    @DisplayName("Text is trimmed, blank is null, and an over-long value is refused by name")
    void text() {
        Map<String, String> errors = new HashMap<>();
        assertThat(ExitRules.text(errors, "note", "  hi  ", 10)).isEqualTo("hi");
        assertThat(ExitRules.text(errors, "note", "   ", 10)).isNull();
        assertThat(errors).isEmpty();
        ExitRules.text(errors, "note", "x".repeat(11), 10);
        assertThat(errors).containsKey("note");
        ExitRules.checkNoticeDays(errors, 366);
        assertThat(errors).containsKey("requiredNoticeDays");
    }

    @Test
    @DisplayName("Live and open statuses: withdrawn and cancelled are neither; left is live but not open")
    void statusSets() {
        assertThat(ExitStatus.LEFT.isLive()).isTrue();
        assertThat(ExitStatus.LEFT.isOpen()).isFalse();
        assertThat(ExitStatus.WITHDRAWN.isLive()).isFalse();
        assertThat(ExitStatus.CANCELLED.isLive()).isFalse();
        assertThat(ExitStatus.SUBMITTED.isOpen()).isTrue();
    }
}
