package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Body of {@code POST /api/v1/payroll/payee-bills/from-timesheet} and its {@code /preview} (W-125.9 §4). Hours, days,
 * rate and lines are not in it: they come from the approved timesheets and the payee when the bill is made.
 *
 * @param from first day of the period; with {@code to} left out too, the last calendar month
 * @param creditDate the day the expense is booked; left out, today
 * @param gstShownSeparately default true: TDS on the amount before GST
 */
public record TimesheetBillRequest(
        @JsonProperty("payee_id") @JsonAlias("payeeId") UUID payeeId,
        @JsonProperty("from") LocalDate from,
        @JsonProperty("to") LocalDate to,
        @JsonProperty("credit_date") @JsonAlias("creditDate") LocalDate creditDate,
        @JsonProperty("invoice_number") @JsonAlias("invoiceNumber") String invoiceNumber,
        @JsonProperty("gst_amount") @JsonAlias("gstAmount") BigDecimal gstAmount,
        @JsonProperty("gst_shown_separately") @JsonAlias("gstShownSeparately") Boolean gstShownSeparately,
        @JsonProperty("description") String description) {

    /** Just the payee and the period: the rest left to its defaults. */
    public static TimesheetBillRequest of(UUID payeeId, LocalDate from, LocalDate to) {
        return new TimesheetBillRequest(payeeId, from, to, null, null, null, null, null);
    }
}
