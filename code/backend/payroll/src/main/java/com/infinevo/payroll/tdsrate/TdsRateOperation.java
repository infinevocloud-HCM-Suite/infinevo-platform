package com.infinevo.payroll.tdsrate;

/** What a history row records (W-125.5, {@code payroll.tds_payee_rate_history.operation}). */
public enum TdsRateOperation {
    /** The company saved its own values for a kind. */
    SET,
    /** The company's row was removed; the kind uses the suggestion again. */
    RESET
}
