package com.infinevo.payroll.payee.bill;

/** Where a bill's amount comes from (W-125.7 §2 row 1a, {@code ck_payee_bill_source}). */
public enum PayeeBillSource {
    /** A fixed fee, entered by hand (W-125.7). */
    FIXED_FEE,
    /** Approved timesheet hours or days times the payee's rate (W-125.9). */
    TIMESHEET,
    /** Paid and taxed this tax year before the company used the app: counts toward thresholds, not reported. */
    OPENING
}
