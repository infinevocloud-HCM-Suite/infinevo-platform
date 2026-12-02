package com.infinevo.payroll.payrun;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * The last working day of every employee whose full and final settlement is approved or paid (W-90).
 * The regular run asks every bean of this type: it skips such an employee when its period starts after
 * that day ({@link SkipReason#SETTLED}) - unless the joining date on the record is after it, a rehire -
 * and pays the exit month to that day when the employee record has no termination date yet. With no
 * bean, nobody is settled.
 */
public interface SettledExit {

    /** Employee id to last working day, for the settlements whose last working day is on or before {@code onOrBefore}. */
    Map<UUID, LocalDate> lastWorkingDays(UUID tenantId, LocalDate onOrBefore);
}
