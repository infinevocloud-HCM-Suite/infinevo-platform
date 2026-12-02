package com.infinevo.hrms.exit;

import com.infinevo.core.exit.ExitReason;
import java.time.LocalDate;

/** HR changes an exit before the employee has left (W-103 §9). A field left out keeps its value. */
public record ExitUpdateRequest(
        ExitReason reason, LocalDate noticeDate, LocalDate lastWorkingDay, Integer requiredNoticeDays, String note) {}
