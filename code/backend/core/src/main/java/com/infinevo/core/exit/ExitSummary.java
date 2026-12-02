package com.infinevo.core.exit;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A confirmed exit as payroll's start form needs it (W-103 §5).
 *
 * @param noticeDate the resignation date, or the day the company gave notice; null when none applies
 * @param requiredNoticeDays the notice HR counts for this exit; null means the notice period on record
 * @param clearancePending clearance items not yet done or waived
 * @param confirmedOn the day HR confirmed the exit, in the tenant's date
 */
public record ExitSummary(
        UUID exitId,
        ExitReason reason,
        LocalDate noticeDate,
        LocalDate lastWorkingDay,
        Integer requiredNoticeDays,
        int clearancePending,
        LocalDate confirmedOn) {}
