package com.infinevo.core.exit;

import java.util.Optional;
import java.util.UUID;

/**
 * Port: what {@code payroll} may know about a leaver's exit (W-103 §5). Declared in {@code core}, implemented by
 * {@code hrms} and read by {@code payroll} as an optional bean, so neither module references the other. With no
 * implementation (a tenant without HRMS, or a payroll-only build) every answer is empty.
 */
public interface ExitFacts {

    /** The employee's exit once HR has confirmed it ({@code CONFIRMED} or {@code LEFT}), or empty. */
    Optional<ExitSummary> confirmedExit(UUID tenantId, UUID employeeId);
}
