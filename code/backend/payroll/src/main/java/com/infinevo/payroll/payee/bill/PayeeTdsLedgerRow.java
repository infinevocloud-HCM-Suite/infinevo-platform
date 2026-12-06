package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.payroll.payee.PanStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One deduction ledger row as {@link PayeeTdsLedgerQuery} returns it (W-125.7 §4), for W-125.10's Form 140 and the
 * screen's TDS deductions tab.
 *
 * @param id stable: {@code payroll.tds_challan_payee_allocation.deduction_id} (V308) points at it
 * @param billId the bill whose approval wrote the row
 * @param taxedBillId the bill whose amount is taxed: {@code billId}, or an earlier one for a catch-up row
 * @param amount paid or credited, excluding GST shown separately
 * @param panStatus as of the row: {@code MISSING} with no PAN snapshot, {@code INOPERATIVE} when the no-PAN rate was
 *     used on a PAN, {@code VALID} otherwise
 * @param depositDueDate the 7th of the next month; 30 April for a March deduction
 * @param supersededBy a below-threshold row later taxed by a catch-up names the catch-up row
 * @param source {@code BILL} or {@code OPENING} (not reported in Form 140)
 * @param billSource the taxed bill's source
 * @param invoiceNumber the taxed bill's invoice number
 */
public record PayeeTdsLedgerRow(
        @JsonProperty("id") UUID id,
        @JsonProperty("bill_id") UUID billId,
        @JsonProperty("taxed_bill_id") UUID taxedBillId,
        @JsonProperty("payee_id") UUID payeeId,
        @JsonProperty("payee_name") String payeeName,
        @JsonProperty("kind_code") String kindCode,
        @JsonProperty("kind_name") String kindName,
        @JsonProperty("financial_year") String financialYear,
        @JsonProperty("quarter") String quarter,
        @JsonProperty("deduction_date") LocalDate deductionDate,
        @JsonProperty("deposit_due_date") LocalDate depositDueDate,
        @JsonProperty("amount") BigDecimal amount,
        @JsonProperty("rate_percent") BigDecimal ratePercent,
        @JsonProperty("tds_amount") BigDecimal tdsAmount,
        @JsonProperty("rate_reason") PayeeTdsRateReason rateReason,
        @JsonProperty("certificate_id") UUID certificateId,
        @JsonProperty("certificate_number") String certificateNumber,
        @JsonProperty("pan_snapshot") String panSnapshot,
        @JsonProperty("pan_status") PanStatus panStatus,
        @JsonProperty("catch_up") boolean catchUp,
        @JsonProperty("superseded_by") UUID supersededBy,
        @JsonProperty("source") PayeeTdsLedgerSource source,
        @JsonProperty("bill_source") PayeeBillSource billSource,
        @JsonProperty("invoice_number") String invoiceNumber) {

    /**
     * When TDS deducted on {@code deductionDate} must be paid to the government: the 7th of the next month, and
     * 30 April for March ({@code tds_law_2026.md:110}).
     */
    public static LocalDate depositDueDate(LocalDate deductionDate) {
        if (deductionDate.getMonthValue() == 3) {
            return LocalDate.of(deductionDate.getYear(), 4, 30);
        }
        return deductionDate.withDayOfMonth(1).plusMonths(1).withDayOfMonth(7);
    }

    static PanStatus panStatusOf(PayeeTdsDeduction d) {
        if (d.getPanSnapshot() == null || d.getPanSnapshot().isBlank()) {
            return PanStatus.MISSING;
        }
        return d.getRateReason() == PayeeTdsRateReason.NO_PAN ? PanStatus.INOPERATIVE : PanStatus.VALID;
    }
}
