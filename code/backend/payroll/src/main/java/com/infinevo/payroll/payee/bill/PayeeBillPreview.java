package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.tdsrate.TdsThresholdRule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The TDS a bill would get if approved now (W-125.7 §2 row 2, §5 "live TDS preview"): the rate and why, the threshold
 * position, the catch-up lines and the net payable. Nothing is saved.
 *
 * @param yearToDate the payee's bases for the kind and tax year before this bill ("₹40,000 of ₹50,000 used")
 * @param taxed the bill crosses a threshold, or the kind has none
 * @param rows the ledger rows approval would write: this bill's (one {@code BELOW_THRESHOLD} row when untaxed) and
 *     the catch-up rows of earlier bills
 * @param billTds TDS on this bill's own amount
 * @param catchUpTds TDS on earlier bills caught up by this one
 * @param recoveryIn TDS carried from the payee's last bill
 */
public record PayeeBillPreview(
        @JsonProperty("payee_id") UUID payeeId,
        @JsonProperty("payee_name") String payeeName,
        @JsonProperty("kind_code") String kindCode,
        @JsonProperty("kind_name") String kindName,
        @JsonProperty("credit_date") LocalDate creditDate,
        @JsonProperty("financial_year") String financialYear,
        @JsonProperty("quarter") String quarter,
        @JsonProperty("base") BigDecimal base,
        @JsonProperty("total_amount") BigDecimal totalAmount,
        @JsonProperty("threshold_rule") TdsThresholdRule thresholdRule,
        @JsonProperty("single_bill_threshold") BigDecimal singleBillThreshold,
        @JsonProperty("annual_threshold") BigDecimal annualThreshold,
        @JsonProperty("year_to_date") BigDecimal yearToDate,
        @JsonProperty("year_to_date_after") BigDecimal yearToDateAfter,
        @JsonProperty("taxed") boolean taxed,
        @JsonProperty("single_crossed") boolean singleCrossed,
        @JsonProperty("annual_crossed") boolean annualCrossed,
        @JsonProperty("pan_status") PanStatus panStatus,
        @JsonProperty("company_rate_percent") BigDecimal companyRatePercent,
        @JsonProperty("own_rate_percent") BigDecimal ownRatePercent,
        @JsonProperty("no_pan_rate_percent") BigDecimal noPanRatePercent,
        @JsonProperty("certificate") CertificatePosition certificate,
        @JsonProperty("rows") List<Row> rows,
        @JsonProperty("bill_tds") BigDecimal billTds,
        @JsonProperty("catch_up_tds") BigDecimal catchUpTds,
        @JsonProperty("total_tds") BigDecimal totalTds,
        @JsonProperty("recovery_in") BigDecimal recoveryIn,
        @JsonProperty("recovery_applied") BigDecimal recoveryApplied,
        @JsonProperty("recovery_carried") BigDecimal recoveryCarried,
        @JsonProperty("net_payable") BigDecimal netPayable,
        @JsonProperty("warnings") List<String> warnings) {

    /**
     * One ledger row approval would write.
     *
     * @param taxedBillId null for this bill when it is not saved yet
     */
    public record Row(
            @JsonProperty("taxed_bill_id") UUID taxedBillId,
            @JsonProperty("taxed_bill_credit_date") LocalDate taxedBillCreditDate,
            @JsonProperty("taxed_bill_invoice_number") String taxedBillInvoiceNumber,
            @JsonProperty("catch_up") boolean catchUp,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("rate_percent") BigDecimal ratePercent,
            @JsonProperty("rate_reason") PayeeTdsRateReason rateReason,
            @JsonProperty("certificate_number") String certificateNumber,
            @JsonProperty("tds_amount") BigDecimal tdsAmount) {}

    /**
     * The certificate in force for the kind on the credit date.
     *
     * @param applies false when it is set aside for want of a valid PAN
     * @param usedBefore amounts taxed under it before this bill
     */
    public record CertificatePosition(
            @JsonProperty("certificate_number") String certificateNumber,
            @JsonProperty("rate_percent") BigDecimal ratePercent,
            @JsonProperty("valid_to") LocalDate validTo,
            @JsonProperty("amount_limit") BigDecimal amountLimit,
            @JsonProperty("used_before") BigDecimal usedBefore,
            @JsonProperty("used_by_this_bill") BigDecimal usedByThisBill,
            @JsonProperty("applies") boolean applies) {}
}
