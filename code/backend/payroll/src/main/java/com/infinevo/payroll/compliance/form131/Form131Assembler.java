package com.infinevo.payroll.compliance.form131;

import com.infinevo.payroll.challan.PayeeAllocationService;
import com.infinevo.payroll.challan.PayeeDeductionChallan;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.challan.TdsReturnResponse;
import com.infinevo.payroll.compliance.form140.Form140StatementServiceImpl;
import com.infinevo.payroll.form16.DeductorDetails;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the Form 131 statement (W-125.11 §4) from the payee's deduction ledger rows (W-125.7), the Form 140 challans
 * covering them and the quarter's filed Form 140 return (W-125.10). Pure: no I/O. Amounts are {@code BigDecimal} at
 * scale 2, half-up, as {@code form16/QuarterTax}. The amount is the ledger's, which never includes GST shown
 * separately.
 *
 * <p>The rows are those Form 140 reports ({@link PayeeAllocationService#reportable}): a bill's row no catch-up has
 * replaced; {@code OPENING} rows never. Final, as Form 16's {@code final} flag ({@code Form16Assembler.java:231-232}),
 * only when the quarter's Form 140 is marked filed and every deduction is covered by a challan.
 */
public final class Form131Assembler {

    static final String FORM = "131";
    static final String TITLE = "Form 131";
    static final String TITLE_NOTE = "Statement by the deductor in the Form 131 layout. The certificate issued from"
            + " TRACES is the one to file with";
    static final String PAN_NOT_AVAILABLE = "PAN not available";
    static final String NO_TDS = "No TDS was deducted from this payee in this quarter, so there is nothing to certify";

    private Form131Assembler() {}

    /** The payee as W-125.6 holds it. {@code address} and {@code defaultKindName} may be null. */
    public record PayeeFacts(
            UUID payeeId, String name, String pan, PanStatus panStatus, String address, String defaultKindName) {}

    /** One payee's quarter in figures: what both the statement and the payee list show. */
    public record Totals(
            int deductions,
            BigDecimal amountPaid,
            BigDecimal tdsDeducted,
            BigDecimal tdsDeposited,
            BigDecimal notCovered,
            boolean isFinal,
            List<String> draftReasons) {}

    /** The rows of {@code payeeId} Form 140 reports, by deduction date. */
    public static List<PayeeTdsLedgerRow> payeeRows(List<PayeeTdsLedgerRow> ledgerRows, UUID payeeId) {
        if (ledgerRows == null) {
            return List.of();
        }
        return ledgerRows.stream()
                .filter(Objects::nonNull)
                .filter(PayeeAllocationService::reportable)
                .filter(r -> payeeId.equals(r.payeeId()))
                .sorted(Comparator.comparing(PayeeTdsLedgerRow::deductionDate)
                        .thenComparing(PayeeTdsLedgerRow::invoiceNumber, Comparator.nullsLast(String::compareTo)))
                .toList();
    }

    /** Due dates of Form 131 (rule 215): 15 Aug, 15 Nov, 15 Feb, 15 Jun for Q1..Q4. */
    public static LocalDate dueDate(TdsQuarter quarter) {
        int start = quarter.financialYear().startYear();
        return switch (quarter.quarter()) {
            case "Q1" -> LocalDate.of(start, 8, 15);
            case "Q2" -> LocalDate.of(start, 11, 15);
            case "Q3" -> LocalDate.of(start + 1, 2, 15);
            default -> LocalDate.of(start + 1, 6, 15);
        };
    }

    /**
     * The totals, final flag and draft reasons of one payee's rows.
     *
     * @param rows the payee's reportable rows ({@link #payeeRows})
     * @param challans by deduction id; a deduction no challan covers is absent
     */
    public static Totals totals(
            TdsQuarter quarter,
            List<PayeeTdsLedgerRow> rows,
            Map<UUID, List<PayeeDeductionChallan>> challans,
            Optional<TdsReturnResponse> filed) {
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal deducted = BigDecimal.ZERO;
        BigDecimal deposited = BigDecimal.ZERO;
        BigDecimal notCovered = BigDecimal.ZERO;
        for (PayeeTdsLedgerRow r : rows) {
            BigDecimal tds = money(r.tdsAmount());
            BigDecimal covered = covered(challans.get(r.id()));
            paid = paid.add(money(r.amount()));
            deducted = deducted.add(tds);
            deposited = deposited.add(covered);
            notCovered = notCovered.add(tds.subtract(covered).max(BigDecimal.ZERO));
        }
        List<String> reasons = new ArrayList<>();
        if (deducted.signum() == 0) {
            reasons.add(NO_TDS);
        }
        if (filed == null || filed.isEmpty()) {
            reasons.add("Form 140 for " + quarter.quarter() + " "
                    + quarter.financialYear().label()
                    + " is not marked filed with its token number (Payroll › Tax › Quarterly TDS return)");
        }
        if (notCovered.signum() > 0) {
            reasons.add(notCovered.toPlainString() + " of the TDS is not yet covered by a Form 140 challan; allocate"
                    + " it on the Quarterly TDS return screen");
        }
        return new Totals(
                rows.size(),
                money(paid),
                money(deducted),
                money(deposited),
                money(notCovered),
                reasons.isEmpty(),
                List.copyOf(reasons));
    }

    /**
     * The statement. {@code rows} are the payee's reportable rows ({@link #payeeRows}); empty gives an empty draft.
     *
     * <p>The PAN is as recorded on the quarter's deductions ({@code panSnapshot}, {@code panStatus}), as Form 140
     * reports it, never the payee's current PAN: a PAN added after the quarter does not rewrite it. When the rows
     * disagree (a PAN added mid-quarter) the deductee block shows the latest row's PAN and each row keeps its own
     * status. With no rows the payee's PAN today is shown.
     */
    public static Form131Statement statement(
            TdsQuarter quarter,
            DeductorDetails deductor,
            PayeeFacts payee,
            List<PayeeTdsLedgerRow> rows,
            Map<UUID, List<PayeeDeductionChallan>> challans,
            Optional<TdsReturnResponse> filed,
            Instant generatedAt) {
        Objects.requireNonNull(quarter, "quarter must not be null");
        Objects.requireNonNull(payee, "payee must not be null");
        List<PayeeTdsLedgerRow> mine = rows == null ? List.of() : rows;
        Map<UUID, List<PayeeDeductionChallan>> byDeduction = challans == null ? Map.of() : challans;
        Optional<TdsReturnResponse> filedReturn = filed == null ? Optional.empty() : filed;
        Totals t = totals(quarter, mine, byDeduction, filedReturn);

        Set<String> kinds = new LinkedHashSet<>();
        mine.stream().map(PayeeTdsLedgerRow::kindName).filter(Objects::nonNull).forEach(kinds::add);
        if (kinds.isEmpty() && payee.defaultKindName() != null) {
            kinds.add(payee.defaultKindName());
        }
        String pan;
        PanStatus panStatus;
        if (mine.isEmpty()) {
            pan = payee.pan() == null || payee.pan().isBlank() ? PAN_NOT_AVAILABLE : payee.pan();
            panStatus = payee.panStatus();
        } else {
            PayeeTdsLedgerRow latest = latest(mine);
            pan = pan(latest);
            panStatus = latest.panStatus();
        }
        String address = payee.address() == null || payee.address().isBlank()
                ? null
                : payee.address().trim();

        List<Form131Statement.Row> out = new ArrayList<>();
        for (PayeeTdsLedgerRow r : mine) {
            List<PayeeDeductionChallan> shares = byDeduction.getOrDefault(r.id(), List.of());
            BigDecimal tds = money(r.tdsAmount());
            BigDecimal covered = covered(shares);
            out.add(new Form131Statement.Row(
                    r.id(),
                    r.deductionDate(),
                    r.invoiceNumber(),
                    r.kindCode(),
                    r.kindName(),
                    money(r.amount()),
                    r.ratePercent(),
                    tds,
                    r.rateReason(),
                    Form140StatementServiceImpl.reason(r),
                    r.certificateNumber(),
                    r.catchUp(),
                    covered,
                    money(tds.subtract(covered).max(BigDecimal.ZERO)),
                    shares.stream()
                            .map(c -> new Form131Statement.Challan(
                                    c.bsrCode(), c.tenderDate(), c.challanSerialNo(), money(c.amountCovered())))
                            .toList(),
                    pan(r),
                    r.panStatus()));
        }

        return new Form131Statement(
                FORM,
                TITLE,
                TITLE_NOTE,
                quarter.financialYear().label(),
                quarter.quarter(),
                quarter.start(),
                quarter.end(),
                dueDate(quarter),
                t.isFinal(),
                t.draftReasons(),
                deductor,
                new Form131Statement.Deductee(
                        payee.payeeId(), payee.name(), pan, panStatus, address, List.copyOf(kinds)),
                new Form131Statement.Summary(
                        quarter.quarter(),
                        filedReturn.map(TdsReturnResponse::tokenNumber).orElse(null),
                        filedReturn.map(TdsReturnResponse::filedOn).orElse(null),
                        t.amountPaid(),
                        t.tdsDeducted(),
                        t.tdsDeposited(),
                        t.notCovered()),
                out,
                generatedAt == null ? Instant.now() : generatedAt);
    }

    /** The latest of the payee's rows by deduction date: whose PAN and status the deductee block and payee list show. */
    static PayeeTdsLedgerRow latest(List<PayeeTdsLedgerRow> rows) {
        return rows.stream()
                .max(Comparator.comparing(PayeeTdsLedgerRow::deductionDate))
                .orElseThrow();
    }

    /** The row's PAN as recorded, as Form 140 prints it ({@code Form140StatementServiceImpl.row}). */
    static String pan(PayeeTdsLedgerRow r) {
        return r.panStatus() == PanStatus.MISSING
                        || r.panSnapshot() == null
                        || r.panSnapshot().isBlank()
                ? PAN_NOT_AVAILABLE
                : r.panSnapshot();
    }

    private static BigDecimal covered(List<PayeeDeductionChallan> shares) {
        if (shares == null) {
            return money(BigDecimal.ZERO);
        }
        return money(shares.stream()
                .map(PayeeDeductionChallan::amountCovered)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }
}
