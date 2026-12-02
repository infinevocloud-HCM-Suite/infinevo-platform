package com.infinevo.hrms.exit;

import java.time.LocalDate;

/**
 * The employee resigns from {@code /me} (W-103 §3). With no last day the suggested one is used: today plus the
 * notice period on record. The note is optional.
 */
public record ResignRequest(LocalDate lastWorkingDay, String note) {}
