package com.infinevo.payroll.compliance.form131;

import java.util.UUID;

/**
 * Form 131, the quarterly TDS statement per payee (W-125.11), rendered on request for the bound tenant. Tax year
 * 2026-27 on.
 */
public interface Form131Service {

    /**
     * The payees with TDS deducted in the quarter.
     *
     * @throws Form131ValidationException for a malformed year or quarter, or a year before 2026-27
     */
    Form131PayeeList payees(String financialYear, String quarter);

    /** {@link #payees} for the quarter today falls in (the menu's landing list). */
    Form131PayeeList currentQuarterPayees();

    /**
     * One payee's statement. A payee with no TDS in the quarter gets an empty statement, not an error.
     *
     * @throws Form131ValidationException for a malformed year or quarter, or a year before 2026-27
     * @throws com.infinevo.payroll.form16.exception.DeductorNotSetException when no TDS deductor is set, as Form 16
     * @throws com.infinevo.payroll.payee.PayeeNotFoundException for no such payee in the bound tenant
     */
    Form131Statement statement(String financialYear, String quarter, UUID payeeId);
}
