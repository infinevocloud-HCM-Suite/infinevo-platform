package com.infinevo.hrms.exit;

import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.exit.ExitReason;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** The exit's rules that need no database and no clock (W-103 §3), so a unit test can hold each one. */
final class ExitRules {

    /** Who may resign, or be recorded with a last day still ahead. */
    static final Set<EmploymentStatus> CAN_RESIGN = EnumSet.of(EmploymentStatus.ACTIVE, EmploymentStatus.SUSPENDED);

    static final int MAX_NOTICE_DAYS = 365;

    private ExitRules() {}

    /** Today plus the notice period on record; null when none is on record, and the employee picks a date. */
    static LocalDate suggestedLastDay(LocalDate today, Integer noticePeriodDays) {
        if (today == null || noticePeriodDays == null) {
            return null;
        }
        return today.plusDays(noticePeriodDays);
    }

    /**
     * Required notice days minus the days served from the notice date to the last day, both included, as W-90's
     * {@code NoticeCalculator} counts them. Only resignation and termination owe notice. Null when it does not apply
     * or cannot be worked out; never negative.
     */
    static Integer noticeShortfall(ExitReason reason, Integer required, LocalDate noticeDate, LocalDate lastDay) {
        if (reason != ExitReason.RESIGNATION && reason != ExitReason.TERMINATION) {
            return null;
        }
        if (required == null || required <= 0 || noticeDate == null || lastDay == null || noticeDate.isAfter(lastDay)) {
            return null;
        }
        long served = ChronoUnit.DAYS.between(noticeDate, lastDay) + 1;
        return (int) Math.max(0, required - served);
    }

    /** HR may mark the employee as left from the day after the last working day: they work on their last day. */
    static boolean canMarkAsLeft(ExitStatus status, LocalDate lastDay, LocalDate today) {
        return status == ExitStatus.CONFIRMED && lastDay != null && today != null && lastDay.isBefore(today);
    }

    /** Only the employee's own resignation, before HR confirms it (P1). */
    static boolean canWithdraw(ExitSource source, ExitStatus status) {
        return source == ExitSource.EMPLOYEE && (status == ExitStatus.SUBMITTED || status == ExitStatus.WAITING_HR);
    }

    /** Death and disablement have no notice date: it is not asked, and not kept. */
    static boolean noticeDateApplies(ExitReason reason) {
        return reason != ExitReason.DEATH && reason != ExitReason.DISABLEMENT;
    }

    /** Resignation and termination need a notice date; retirement may have one. */
    static boolean noticeDateRequired(ExitReason reason) {
        return reason == ExitReason.RESIGNATION || reason == ExitReason.TERMINATION;
    }

    /** Last day not before joining and not before the notice date (W-103 §3, "Dates"). */
    static void checkLastDay(Map<String, String> errors, LocalDate joined, LocalDate noticeDate, LocalDate lastDay) {
        if (lastDay == null) {
            errors.putIfAbsent("lastWorkingDay", "lastWorkingDay is required");
            return;
        }
        if (joined != null && lastDay.isBefore(joined)) {
            errors.putIfAbsent("lastWorkingDay", "lastWorkingDay cannot be before the joining date " + joined);
        }
        if (noticeDate != null && lastDay.isBefore(noticeDate)) {
            errors.putIfAbsent("lastWorkingDay", "lastWorkingDay cannot be before the notice date " + noticeDate);
        }
    }

    static void checkNoticeDays(Map<String, String> errors, Integer days) {
        if (days != null && (days < 0 || days > MAX_NOTICE_DAYS)) {
            errors.put("requiredNoticeDays", "requiredNoticeDays must be between 0 and " + MAX_NOTICE_DAYS);
        }
    }

    /** Trimmed, blank as null, and refused when longer than {@code max}. */
    static String text(Map<String, String> errors, String field, String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > max) {
            errors.put(field, field + " must be at most " + max + " characters");
        }
        return trimmed;
    }
}
