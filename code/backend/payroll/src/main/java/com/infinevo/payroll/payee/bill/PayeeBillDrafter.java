package com.infinevo.payroll.payee.bill;

/**
 * The two steps that make a draft bill and nothing else (W-125.7 "AI helper"): what the AI helper may do behind
 * Confirm. It cannot approve, cancel or mark a bill paid through this type (money leaves the company there).
 */
public interface PayeeBillDrafter {

    /**
     * The TDS the bill would get if approved now. Nothing is saved.
     *
     * @throws com.infinevo.payroll.payee.PayeeValidationException, com.infinevo.payroll.payee.PayeeNotFoundException
     *     as {@link #create}
     */
    PayeeBillPreview preview(PayeeBillRequest request);

    /**
     * Saves a {@code DRAFT} bill with its lines and the preview's figures. The one create path: the screen, the AI
     * helper and W-125.9's bill from timesheet all come through here. Locks the payee row first.
     *
     * @throws com.infinevo.payroll.payee.PayeeNotFoundException for no such payee in the bound tenant
     * @throws com.infinevo.payroll.payee.PayeeValidationException for a missing or malformed field, a credit date before
     *     2026-04-01 or after a closed payee's {@code closed_on}, lines that do not add up to the taxable amount, a
     *     {@code TIMESHEET} bill without period, quantity, unit or rate, a kind with no rule in force, or an invoice
     *     number another live bill of the payee holds
     */
    PayeeBillResponse create(PayeeBillRequest request);
}
