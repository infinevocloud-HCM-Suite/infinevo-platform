package com.infinevo.payroll.settlement;

/**
 * How one day of encashed leave is valued (W-90.1, founder 2026-12-01: a company setting).
 */
public enum LeaveDayRate {
    /** (Basic + DA) / 30. The default. */
    BASIC_DA_30,
    /** (Basic + DA) / 26. */
    BASIC_DA_26,
    /** Monthly gross / 30. */
    GROSS_30
}
