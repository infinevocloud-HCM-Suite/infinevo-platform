package com.infinevo.payroll.taxcalc.recalc.event;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Event published when an employee's taxable pay changes other than by a new salary version: a bonus month, a
 * scheduled earning, or a pay run (W-128.2).
 *
 * @param effectiveFrom the first day of the first month the change affects
 * @param reason what changed, in words; it is written on the TDS record's note
 */
public record TaxablePayChangedEvent(UUID tenantId, UUID employeeId, LocalDate effectiveFrom, String reason) {}
