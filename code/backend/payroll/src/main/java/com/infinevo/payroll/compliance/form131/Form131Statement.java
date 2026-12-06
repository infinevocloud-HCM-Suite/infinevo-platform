package com.infinevo.payroll.compliance.form131;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.payroll.form16.DeductorDetails;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The Form 131 statement for one payee, one tax year and one quarter (W-125.11 §2), shaped as {@code Form16Statement}:
 * the deductor's own statement in the Form 131 layout, rendered on each request and never stored.
 *
 * <p>{@code final} is true only when the quarter's Form 140 is marked filed and every deduction is covered by a
 * challan; otherwise {@code draftReasons} names what is missing. A payee with no deduction in the quarter gets an empty
 * statement ({@code rows} empty, totals zero, a draft).
 *
 * @param titleNote the line under the title (§2 row 7)
 * @param dueDate when the certificate is due: 15 Aug, 15 Nov, 15 Feb or 15 Jun for Q1..Q4
 */
public record Form131Statement(
        String form,
        String title,
        String titleNote,
        String financialYear,
        String quarter,
        LocalDate periodFrom,
        LocalDate periodTo,
        LocalDate dueDate,
        @JsonProperty("final") boolean isFinal,
        List<String> draftReasons,
        DeductorDetails deductor,
        Deductee deductee,
        Summary summary,
        List<Row> rows,
        Instant generatedAt) {

    public Form131Statement {
        Objects.requireNonNull(financialYear, "financialYear must not be null");
        Objects.requireNonNull(quarter, "quarter must not be null");
        Objects.requireNonNull(deductor, "deductor must not be null");
        Objects.requireNonNull(deductee, "deductee must not be null");
        Objects.requireNonNull(summary, "summary must not be null");
        draftReasons = draftReasons == null ? List.of() : List.copyOf(draftReasons);
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    /**
     * The payee (§2 row 3).
     *
     * @param pan the PAN in force, or {@code "PAN not available"}
     * @param address null when W-125.6 holds none (a linked payee's often)
     * @param paymentKinds the payment kinds of the quarter's deductions, else the payee's default kind
     */
    public record Deductee(
            UUID payeeId, String name, String pan, PanStatus panStatus, String address, List<String> paymentKinds) {

        public Deductee {
            paymentKinds = paymentKinds == null ? List.of() : List.copyOf(paymentKinds);
        }
    }

    /**
     * The quarter's totals (§2 row 4). {@code amountPaid} never includes GST shown separately.
     *
     * @param tokenNumber the filed Form 140 statement's token; null until the quarter is marked filed
     * @param tdsDeposited the TDS covered by Form 140 challans
     * @param notCovered the TDS no challan covers yet
     */
    public record Summary(
            String quarter,
            String tokenNumber,
            LocalDate filedOn,
            BigDecimal amountPaid,
            BigDecimal tdsDeducted,
            BigDecimal tdsDeposited,
            BigDecimal notCovered) {}

    /**
     * One deduction (§2 row 5) and the challans covering it; a deduction split across two challans lists both.
     *
     * @param reason the rate's reason in words, as the Form 140 statement gives it
     * @param pan the PAN recorded on the deduction, or {@code "PAN not available"}
     * @param panStatus the PAN status as of the deduction, never the payee's current one
     */
    public record Row(
            UUID deductionId,
            LocalDate deductionDate,
            String invoiceNumber,
            String kindCode,
            String kindName,
            BigDecimal amount,
            BigDecimal ratePercent,
            BigDecimal tdsAmount,
            PayeeTdsRateReason rateReason,
            String reason,
            String certificateNumber,
            boolean catchUp,
            BigDecimal tdsDeposited,
            BigDecimal notCovered,
            List<Challan> challans,
            String pan,
            PanStatus panStatus) {

        public Row {
            challans = challans == null ? List.of() : List.copyOf(challans);
        }
    }

    /** A Form 140 challan's share of one deduction. */
    public record Challan(String bsrCode, LocalDate tenderDate, String challanSerialNo, BigDecimal amountCovered) {}
}
