package com.infinevo.payroll.payee;

/**
 * A payee's PAN as TDS sees it (W-125.6 §2 row 6). {@link #MISSING} and {@link #INOPERATIVE} both mean the no-PAN
 * rate applies (W-125.7).
 */
public enum PanStatus {
    /** A well-formed PAN, not marked "not linked with Aadhaar". */
    VALID,
    /** No PAN, or one that is not well formed (for a linked payee, on the employee record). */
    MISSING,
    /** A well-formed PAN marked "not linked with Aadhaar". */
    INOPERATIVE;

    /** True when the no-PAN rate applies. */
    public boolean noPanRate() {
        return this != VALID;
    }
}
