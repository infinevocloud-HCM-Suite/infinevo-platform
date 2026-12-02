package com.infinevo.hrms.exit;

import java.time.LocalDate;

/**
 * The employee's own exit, or none, with the last day the resignation form suggests (W-103 §9 {@code GET /me/exit}).
 *
 * @param exit the live exit, or null when there is none (a withdrawn or cancelled one is not shown)
 * @param suggestedLastWorkingDay today plus the notice period on record; null when none is on record
 * @param canResign no live exit, and the employee is active or suspended
 */
public record MyExitResponse(
        ExitResponse exit, LocalDate suggestedLastWorkingDay, Integer noticePeriodDays, boolean canResign) {}
