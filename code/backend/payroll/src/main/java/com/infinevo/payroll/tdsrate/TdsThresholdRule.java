package com.infinevo.payroll.tdsrate;

/**
 * When TDS starts on a payment kind (W-125.5, {@code reference.tds_payment_kind_rule.threshold_rule}).
 */
public enum TdsThresholdRule {
    /** Every payment, from the first rupee (director sitting fees). */
    NONE,
    /** Once the year's payments to the payee pass the yearly threshold. */
    ANNUAL,
    /** When one bill passes the single-bill threshold, or the year's bills pass the yearly threshold. */
    SINGLE_OR_ANNUAL
}
