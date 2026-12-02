package com.infinevo.payroll.payrun;

/**
 * Why a considered employee is {@link InclusionStatus#SKIPPED} (W-29.1 §3). The column has no
 * {@code CHECK} on its values, so W-29.2 may add {@code NO_STATUTORY_PROFILE} without a schema change.
 */
public enum SkipReason {
    /** No salary version in force at the period's end (W-26.2). */
    NO_SALARY,
    /** No bank section on the employee record (W-13.2). */
    NO_BANK_DETAILS,
    /** The exit month's salary is held to be paid inside the full and final settlement (W-90.3, {@link SalaryHold}). */
    HELD_FOR_SETTLEMENT,
    /**
     * The full and final settlement of the employee is approved or paid and the period starts after its
     * last working day (W-90, {@link SettledExit}): there is no salary left to pay.
     */
    SETTLED
}
