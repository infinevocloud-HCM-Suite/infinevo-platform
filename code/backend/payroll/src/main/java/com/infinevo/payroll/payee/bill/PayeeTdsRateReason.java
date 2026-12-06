package com.infinevo.payroll.payee.bill;

/** Why a deduction ledger row has its rate (W-125.7 §4, {@code ck_payee_tds_deduction_reason}). */
public enum PayeeTdsRateReason {
    /** The company's rate for the kind (W-125.5). */
    COMPANY,
    /** The payee's own rate (W-125.6). */
    PAYEE,
    /** A lower-deduction certificate, on the part within its remaining limit. */
    CERTIFICATE,
    /** No PAN, or an invalid or inoperative one: the higher of the rate and the company's no-PAN rate. */
    NO_PAN,
    /** Left untaxed: the bill did not cross the threshold. TDS 0. */
    BELOW_THRESHOLD
}
