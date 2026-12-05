package com.infinevo.core.org;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Core's read port for the nature of an employee's employment type (W-125.1, spec section 4) — what
 * other modules call, so payroll (W-125.3) can keep non-employees out of the pay run without
 * referencing {@code core.employment_type} itself.
 *
 * <p>Both methods return the <em>current</em> nature. A dated read ("the nature on a date") is
 * W-125.12's {@code EmploymentTypeHistoryQuery}, not this.
 *
 * <p><strong>An employee with no type reads as {@link EmploymentNature#EMPLOYEE}</strong>: before
 * W-125.1 everyone was paid, and a record written before the type was required must not drop out of
 * a pay run because of it.
 */
public interface EmploymentNatureQuery {

    /**
     * The nature of each employee asked for, in one query — one call per pay run. Every id asked for
     * is in the answer; one with no type, no employment record or not in this company is
     * {@link EmploymentNature#EMPLOYEE}.
     *
     * @throws IllegalStateException unless {@code tenantId} is the tenant bound to this thread: row-level
     *     security reads by the bound tenant, so any other binding would answer EMPLOYEE for everyone
     */
    Map<UUID, EmploymentNature> naturesOf(UUID tenantId, Collection<UUID> employeeIds);

    /** The nature of one employee; {@link EmploymentNature#EMPLOYEE} when they hold no type. */
    EmploymentNature natureOf(UUID tenantId, UUID employeeId);
}
