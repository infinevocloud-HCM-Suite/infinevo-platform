package com.infinevo.payroll.payee;

/** What a payee's fee rate is per (W-125.6 §2 row 5, {@code ck_payee_fee_basis}); read by the bill-from-hours part. */
public enum PayeeFeeBasis {
    FIXED,
    HOURLY,
    DAILY,
    MONTHLY
}
