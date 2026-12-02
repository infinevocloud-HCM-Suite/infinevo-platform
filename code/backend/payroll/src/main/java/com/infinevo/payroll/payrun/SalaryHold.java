package com.infinevo.payroll.payrun;

import java.time.YearMonth;
import java.util.UUID;

/**
 * Says whether an employee's salary for a month is held out of the regular pay run (W-90.3): the
 * full and final settlement pays it instead. The regular run asks every bean of this type when it
 * decides who is included, and again when it is locked; a held employee is
 * {@link InclusionStatus#SKIPPED} with {@link SkipReason#HELD_FOR_SETTLEMENT}. With no bean, nobody is
 * held.
 */
public interface SalaryHold {

    boolean isHeld(UUID tenantId, UUID employeeId, YearMonth period);
}
