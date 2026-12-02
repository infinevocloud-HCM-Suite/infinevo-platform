package com.infinevo.hrms.exit;

import java.time.LocalDate;

/** HR confirms the last day; with none the day on the exit stands. Notice days are for this exit only (W-103 §3). */
public record ExitConfirmRequest(LocalDate lastWorkingDay, Integer requiredNoticeDays, String note) {}
