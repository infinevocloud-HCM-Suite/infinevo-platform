package com.infinevo.hrms.exit;

import java.time.LocalDate;

/** The reporting manager agrees, optionally with another last day, and a note (W-103 §3). */
public record ExitAgreeRequest(LocalDate lastWorkingDay, String note) {}
