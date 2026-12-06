package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Body of {@code POST /api/v1/payroll/payee-bills}, {@code PUT /api/v1/payroll/payee-bills/{id}} and
 * {@code POST /api/v1/payroll/payee-bills/preview} (W-125.7 §4), and what W-125.9 passes to
 * {@link PayeeBillService#create}. Enum values travel as text so a wrong one is named in {@code fieldErrors}.
 *
 * <p>Amounts: give {@code lines}, and the taxable amount is their sum ({@code taxable_amount}, if also given, must
 * match); or give only {@code taxable_amount}, and the bill gets one {@code LUMP_SUM} line of that amount.
 *
 * @param kindCode the payment kind; left out, the payee's default
 * @param source {@code FIXED_FEE} (default) or {@code TIMESHEET}; opening entries have their own request
 * @param creditDate the day the expense is booked, on or after 2026-04-01
 * @param gstShownSeparately default true: TDS on the taxable amount only
 * @param periodFrom required with {@code TIMESHEET}, as {@code periodTo}, {@code quantity}, {@code unit},
 *     {@code rate}; a fixed-fee bill may set the period
 */
public record PayeeBillRequest(
        @JsonProperty("payee_id") @JsonAlias("payeeId") UUID payeeId,
        @JsonProperty("kind_code") @JsonAlias("kindCode") String kindCode,
        @JsonProperty("source") String source,
        @JsonProperty("invoice_number") @JsonAlias("invoiceNumber") String invoiceNumber,
        @JsonProperty("credit_date") @JsonAlias("creditDate") LocalDate creditDate,
        @JsonProperty("description") String description,
        @JsonProperty("taxable_amount") @JsonAlias("taxableAmount") BigDecimal taxableAmount,
        @JsonProperty("gst_amount") @JsonAlias("gstAmount") BigDecimal gstAmount,
        @JsonProperty("gst_shown_separately") @JsonAlias("gstShownSeparately") Boolean gstShownSeparately,
        @JsonProperty("period_from") @JsonAlias("periodFrom") LocalDate periodFrom,
        @JsonProperty("period_to") @JsonAlias("periodTo") LocalDate periodTo,
        @JsonProperty("quantity") BigDecimal quantity,
        @JsonProperty("unit") String unit,
        @JsonProperty("rate") BigDecimal rate,
        @JsonProperty("lines") List<PayeeBillLineRequest> lines) {

    /** A fixed-fee bill of one amount: what the screen's simple form and the AI helper send. */
    public static PayeeBillRequest fixedFee(
            UUID payeeId,
            String kindCode,
            String invoiceNumber,
            LocalDate creditDate,
            String description,
            BigDecimal taxableAmount,
            BigDecimal gstAmount,
            Boolean gstShownSeparately) {
        return new PayeeBillRequest(
                payeeId,
                kindCode,
                PayeeBillSource.FIXED_FEE.name(),
                invoiceNumber,
                creditDate,
                description,
                taxableAmount,
                gstAmount,
                gstShownSeparately,
                null,
                null,
                null,
                null,
                null,
                null);
    }
}
