package com.infinevo.payroll.tdsrate;

/** Where the values in force for a kind come from (W-125.5 §2 item 2). */
public enum TdsRateSource {
    /** The company saved its own row for the kind. */
    COMPANY,
    /** No company row: the suggestion of the reference rule in force. */
    SUGGESTED
}
