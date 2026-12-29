package com.infinevo.payroll.taxcalc.recalc;

/**
 * Triggers that cause an annual income tax recalculation and generate an audit record (W-33.3).
 */
public enum TaxTrigger {
    DECLARATION_SUBMITTED,
    SALARY_REVISION,
    SALARY_DEFAULT,
    PROOF_VERIFIED,
    OFFICER,
    /** A bonus month, a scheduled earning or a pay run changed taxable pay (W-128.2). */
    TAXABLE_PAY_CHANGED
}
