package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One bill as the screen shows it (W-125.7 §5). Amounts at two decimals; TDS in whole rupees.
 *
 * @param totalAmount taxable + GST
 * @param tdsAmount this bill's TDS, catch-up of earlier bills included; on a draft, the preview when last saved
 * @param tdsApplied taxed on its own approval
 * @param caughtUpByBillId set when a later bill's catch-up taxed this one
 * @param deductions the live ledger rows this bill's approval (or opening entry) wrote, catch-up rows included
 */
public record PayeeBillResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("payee_id") UUID payeeId,
        @JsonProperty("payee_name") String payeeName,
        @JsonProperty("kind_code") String kindCode,
        @JsonProperty("kind_name") String kindName,
        @JsonProperty("source") PayeeBillSource source,
        @JsonProperty("invoice_number") String invoiceNumber,
        @JsonProperty("credit_date") LocalDate creditDate,
        @JsonProperty("financial_year") String financialYear,
        @JsonProperty("quarter") String quarter,
        @JsonProperty("description") String description,
        @JsonProperty("taxable_amount") BigDecimal taxableAmount,
        @JsonProperty("gst_amount") BigDecimal gstAmount,
        @JsonProperty("gst_shown_separately") boolean gstShownSeparately,
        @JsonProperty("total_amount") BigDecimal totalAmount,
        @JsonProperty("tds_base") BigDecimal tdsBase,
        @JsonProperty("tds_amount") BigDecimal tdsAmount,
        @JsonProperty("tds_applied") boolean tdsApplied,
        @JsonProperty("caught_up_by_bill_id") UUID caughtUpByBillId,
        @JsonProperty("recovery_applied") BigDecimal recoveryApplied,
        @JsonProperty("recovery_carried") BigDecimal recoveryCarried,
        @JsonProperty("net_payable") BigDecimal netPayable,
        @JsonProperty("status") PayeeBillStatus status,
        @JsonProperty("approved_by") String approvedBy,
        @JsonProperty("approved_at") Instant approvedAt,
        @JsonProperty("paid_on") LocalDate paidOn,
        @JsonProperty("payment_mode") PayeeBillPaymentMode paymentMode,
        @JsonProperty("payment_reference") String paymentReference,
        @JsonProperty("cancelled_by") String cancelledBy,
        @JsonProperty("cancelled_at") Instant cancelledAt,
        @JsonProperty("cancelled_reason") String cancelledReason,
        @JsonProperty("period_from") LocalDate periodFrom,
        @JsonProperty("period_to") LocalDate periodTo,
        @JsonProperty("quantity") BigDecimal quantity,
        @JsonProperty("unit") PayeeBillUnit unit,
        @JsonProperty("rate") BigDecimal rate,
        @JsonProperty("lines") List<PayeeBillLineResponse> lines,
        @JsonProperty("deductions") List<PayeeTdsLedgerRow> deductions,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt) {}
