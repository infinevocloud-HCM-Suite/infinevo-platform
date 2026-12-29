package com.infinevo.payroll.taxcalc.model;

/** Where a month's taxable salary in the annual projection came from (W-128.1). */
public enum MonthSource {
    /** What the month's computed, approved or paid pay runs actually paid. */
    PAID,
    /** The salary structure, with the payouts and one-time pay planned for the month. */
    PROJECTED
}
