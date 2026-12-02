package com.infinevo.payroll.settlement;

/**
 * How one day of notice is valued, for notice pay and for notice recovery alike (W-90.2, founder
 * 2026-12-01: a company setting).
 */
public enum NoticeDayRate {
    /** Monthly gross / 30. The default. */
    GROSS_30,
    /** Basic / 30. */
    BASIC_30
}
