package com.infinevo.hrms.exit;

import com.infinevo.core.exit.ExitReason;
import java.time.LocalDate;
import java.util.UUID;

/**
 * HR records an exit (W-103 §3). The notice date is required for resignation and termination, optional for
 * retirement and not kept for death or disablement. With no notice days the employment terms' notice period is used.
 */
public record ExitRecordRequest(
        UUID employeeId,
        ExitReason reason,
        LocalDate noticeDate,
        LocalDate lastWorkingDay,
        Integer requiredNoticeDays,
        String note) {}
