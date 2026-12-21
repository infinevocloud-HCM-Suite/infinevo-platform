package com.infinevo.core.timesheet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Port: the approved timesheet hours of one person in a period (W-125.8 §2), so {@code payroll} can bill a consultant
 * from them (W-125.9) without referencing {@code hrms}. Declared in {@code core}, implemented by {@code hrms}, read by
 * {@code payroll} as an optional bean, as {@link com.infinevo.core.exit.ExitFacts} is. With no implementation (a tenant
 * without HRMS, or a payroll-only build) callers treat timesheets as absent.
 */
public interface ApprovedTimesheetHours {

    /**
     * Hours on approved project lines, by work date, between {@code from} and {@code to} inclusive, on timesheets that
     * are not cancelled. Never throws for bad input: null arguments, {@code from} after {@code to}, or no timesheets
     * give {@link ApprovedHours#empty()}.
     */
    ApprovedHours approvedHours(UUID tenantId, UUID employeeId, LocalDate from, LocalDate to);

    /**
     * Total approved hours keyed by work date between {@code from} and {@code to} inclusive (W-130).
     */
    default Map<LocalDate, BigDecimal> approvedHoursByDate(
            UUID tenantId, UUID employeeId, LocalDate from, LocalDate to) {
        return Map.of();
    }

    /**
     * Dates between {@code from} and {@code to} inclusive that have {@code SUBMITTED} (pending approval) project
     * lines on non-cancelled timesheets (W-130).
     */
    default Set<LocalDate> pendingDates(UUID tenantId, UUID employeeId, LocalDate from, LocalDate to) {
        return Set.of();
    }
}
