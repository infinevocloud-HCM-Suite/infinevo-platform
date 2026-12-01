package com.infinevo.payroll.gratuity;

/**
 * Which pay the 15-days-per-year formula is applied to (W-91, founder 2026-12-01: a company setting).
 */
public enum GratuityWageBase {
    /** Last drawn Basic + DA only: the Payment of Gratuity Act, 1972 reading. */
    BASIC_DA,
    /** Basic + DA, but never under half the monthly gross: the labour-code wage floor. The default. */
    BASIC_DA_MIN_HALF_GROSS
}
