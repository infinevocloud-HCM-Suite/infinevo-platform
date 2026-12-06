package com.infinevo.payroll.compliance.form140;

import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The Form 140 statement of a quarter (W-125.10 §2 rows 6-8): the deductor block, the quarter's Form 140 challans, one
 * row per deduction and covering challan (a deduction split across two challans gives two rows, what no challan covers
 * its own row with {@code challanId} null), the totals and the problems that stop the portal file.
 */
public record Form140PreviewResponse(
        String form,
        String financialYear,
        String quarter,
        String tan,
        String pan,
        String companyName,
        List<Challan> challans,
        List<Row> rows,
        Totals totals,
        boolean filed,
        String tokenNumber,
        LocalDate filedOn,
        List<String> portalFileProblems) {

    /** A Form 140 challan of the quarter; {@code serial} is its number in this statement, by tender date. */
    public record Challan(
            UUID challanId,
            int serial,
            String bsrCode,
            String challanSerialNo,
            LocalDate tenderDate,
            String minorHead,
            BigDecimal tax,
            BigDecimal surcharge,
            BigDecimal cess,
            BigDecimal interest,
            BigDecimal fee,
            BigDecimal totalAmount,
            BigDecimal allocated,
            int deducteeCount) {}

    /**
     * One deductee row.
     *
     * @param pan the PAN at deduction, or {@code PANNOTAVBL}
     * @param oldSection the 1961-Act section, for reference only (194J(b), 194J(a), 194C, 194J(ba))
     * @param paymentCode the Form 140 payment code: empty until confirmed
     * @param amountPaid paid or credited, excluding GST; split in proportion when a deduction has several rows
     * @param tdsDeducted this row's part of the deduction's TDS
     * @param tdsDeposited what the covering challan pays of it; 0 on an uncovered row
     * @param reason the rate's reason in words
     * @param challanSerial the covering challan's {@link Challan#serial}; 0 when uncovered
     * @param challanMinorHead the covering challan's minor head as stored; null when uncovered
     */
    public record Row(
            UUID deductionId,
            UUID billId,
            String invoiceNumber,
            UUID payeeId,
            String payeeName,
            String pan,
            PanStatus panStatus,
            String kindCode,
            String kindName,
            String oldSection,
            String paymentCode,
            LocalDate deductionDate,
            BigDecimal amountPaid,
            BigDecimal ratePercent,
            BigDecimal tdsDeducted,
            BigDecimal tdsDeposited,
            PayeeTdsRateReason rateReason,
            String reason,
            String certificateNumber,
            boolean catchUp,
            UUID challanId,
            int challanSerial,
            String bsrCode,
            String challanSerialNo,
            LocalDate challanDate,
            String challanMinorHead) {}

    /** The quarter's totals; {@code bills} counts bills reported, {@code payeesWithoutPan} distinct payees. */
    public record Totals(
            int bills,
            BigDecimal amountPaid,
            BigDecimal tdsDeducted,
            BigDecimal covered,
            BigDecimal notCovered,
            int payeesWithoutPan,
            BigDecimal challanTotal) {}
}
