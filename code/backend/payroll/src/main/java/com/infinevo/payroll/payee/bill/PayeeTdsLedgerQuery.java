package com.infinevo.payroll.payee.bill;

import java.util.List;

/**
 * The deduction ledger, read only (W-125.7 §4): what W-125.10 reads for Form 140 and the screen's TDS deductions tab
 * lists. Live rows only (a cancelled bill's rows are left out); superseded below-threshold rows and {@code OPENING}
 * rows are included and say so ({@code superseded_by}, {@code source}). Reads the bound tenant.
 */
public interface PayeeTdsLedgerQuery {

    /**
     * A quarter's rows by deduction date, or the whole tax year's with {@code quarter} null.
     *
     * @param financialYear "2026-2027"
     * @param quarter {@code Q1}..{@code Q4}, or null
     * @throws IllegalArgumentException for a malformed year or quarter
     */
    List<PayeeTdsLedgerRow> rows(String financialYear, String quarter);
}
