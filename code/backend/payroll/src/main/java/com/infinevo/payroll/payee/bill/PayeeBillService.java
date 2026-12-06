package com.infinevo.payroll.payee.bill;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Payee bills with TDS (W-125.7 §2, §4). Every call reads the bound tenant ({@code TenantContext}). Every write locks
 * the payee row first ({@code PESSIMISTIC_WRITE}), so one payee's bills are written one at a time.
 */
public interface PayeeBillService extends PayeeBillDrafter {

    /** The tenant's bills, filtered, newest credit date first. */
    List<PayeeBillResponse> list(PayeeBillFilter filter);

    /** @throws com.infinevo.payroll.payee.PayeeNotFoundException for no such bill in the bound tenant */
    PayeeBillResponse get(UUID billId);

    /**
     * Replaces a draft's details and lines. Payee and source cannot change.
     *
     * @throws com.infinevo.payroll.payee.PayeeConflictException when the bill is not a draft
     */
    PayeeBillResponse update(UUID billId, PayeeBillRequest request);

    /**
     * The TDS a saved draft would get if approved now.
     *
     * @throws com.infinevo.payroll.payee.PayeeConflictException for a bill past draft: its {@code deductions} hold
     *     what its approval wrote
     */
    PayeeBillPreview preview(UUID billId);

    /**
     * Fixes the TDS (W-125.7 §3) and writes the deduction ledger: this bill's rows, a below-threshold row when untaxed,
     * and the catch-up rows of earlier untaxed bills, which are marked {@code caught_up_by_bill_id}.
     *
     * @throws com.infinevo.payroll.payee.PayeeConflictException when the bill is not a draft
     */
    PayeeBillResponse approve(UUID billId);

    /** @throws com.infinevo.payroll.payee.PayeeConflictException unless the bill is approved and not an opening entry */
    PayeeBillResponse markPaid(UUID billId, PayeeBillPaidRequest request);

    /**
     * Cancels a draft, or an approved unpaid bill when no later bill of the payee, kind and year is approved: voids its
     * ledger rows ({@code cancelled_at}), puts back the rows its catch-up superseded and un-marks the bills it caught up.
     *
     * @throws com.infinevo.payroll.payee.PayeeConflictException for a paid or cancelled bill, or a later approved bill
     */
    PayeeBillResponse cancel(UUID billId, String reason);

    /** Records an opening entry (W-125.7 §2 row 5): approved at once, with one {@code OPENING} ledger row. */
    PayeeBillResponse opening(PayeeBillOpeningRequest request);

    /**
     * W-125.9's overlap check: the payee's non-cancelled {@code TIMESHEET} bills whose period shares a day with
     * {@code [from, to]}, exact matches included. Call inside the transaction that creates the bill, after
     * {@link #lockPayee}.
     */
    List<PayeeBillResponse> overlappingTimesheetBills(UUID payeeId, LocalDate from, LocalDate to);

    /**
     * Row-locks the payee until the caller's transaction ends (W-125.9: before the overlap check, so two clicks cannot
     * both pass it). {@link #create} takes the same lock; taking it twice in one transaction is harmless.
     *
     * @throws com.infinevo.payroll.payee.PayeeNotFoundException for no such payee in the bound tenant
     */
    void lockPayee(UUID payeeId);
}
