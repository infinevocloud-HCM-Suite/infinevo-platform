package com.infinevo.payroll.payee.bill;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A payee bill from approved timesheet hours (W-125.9). Reads the payee's linked person and hourly or daily rate
 * (W-125.6), the approved hours through core's {@code ApprovedTimesheetHours} port (W-125.8), and makes the bill through
 * {@link PayeeBillDrafter#create} (W-125.7), which works out TDS and GST. It makes a draft and nothing else: approving,
 * paying and cancelling stay with {@link PayeeBillService}.
 *
 * <p>Errors: {@link com.infinevo.payroll.payee.PayeeConflictException} (409) for "Timesheets are not available" (no
 * HRMS in the build), a period that partly overlaps another timesheet bill, and "Nothing new to bill";
 * {@link com.infinevo.payroll.payee.PayeeValidationException} (400) for a payee with no linked person or no hourly or
 * daily rate, and a bad period; {@link com.infinevo.payroll.payee.PayeeNotFoundException} (404) for no such payee.
 */
public interface TimesheetBillService {

    /**
     * The approved hours of the payee's linked person in {@code [from, to]} and what a bill would come to. Both dates
     * left out: the last calendar month. A partial overlap or nothing new does not throw here: {@code can_bill} is
     * false and {@code blocked_reason} says why.
     */
    TimesheetHoursPreview preview(UUID payeeId, LocalDate from, LocalDate to);

    /**
     * The TDS the bill would get if made and approved now (W-125.7's preview of the same bill request).
     *
     * @throws com.infinevo.payroll.payee.PayeeConflictException when the bill cannot be made, as {@link #create}
     */
    PayeeBillPreview previewBill(TimesheetBillRequest request);

    /**
     * Makes a {@code DRAFT} bill with source {@code TIMESHEET}: the period, quantity (hours or days), unit, the rate
     * copied from the payee now, and one line per project. Locks the payee row before the overlap check, so two clicks
     * make one bill.
     */
    PayeeBillResponse create(TimesheetBillRequest request);
}
