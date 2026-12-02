package com.infinevo.payroll.payrun;

/**
 * What became of an employee the regular run had left out as {@link SkipReason#HELD_FOR_SETTLEMENT},
 * when the settlement let the salary go (W-90): {@link PayRunService#releaseSalaryHold}.
 */
public enum SalaryHoldRelease {
    /** No regular run for the month had left the employee out: nothing to do. */
    NOT_LEFT_OUT,
    /** The run is still {@code DRAFT}: the employee is back under the normal inclusion rule. */
    RESTORED,
    /** The run is locked or further: it will not pay this employee, and the row stays as it is. */
    LEFT_OUT
}
