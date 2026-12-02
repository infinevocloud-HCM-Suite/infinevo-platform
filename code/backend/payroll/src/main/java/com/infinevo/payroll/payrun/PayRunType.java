package com.infinevo.payroll.payrun;

/**
 * The kind of run; the column has a {@code CHECK}. {@code OFF_CYCLE} (W-30.2) is created for named
 * employees, pays only the pay inputs tagged with its id, and has no structure and no loss of pay.
 * {@code FINAL_SETTLEMENT} (W-90.3) is one leaver's full and final settlement: the inputs tagged with
 * its id, plus - when the run carries the held last salary - the structure, loss of pay and
 * statutory lines a regular run would have computed, priced to the last working day. It never
 * computes monthly TDS; the settlement's tax arrives as a {@code TAX_DEDUCTION} input.
 */
public enum PayRunType {
    REGULAR,
    OFF_CYCLE,
    FINAL_SETTLEMENT
}
