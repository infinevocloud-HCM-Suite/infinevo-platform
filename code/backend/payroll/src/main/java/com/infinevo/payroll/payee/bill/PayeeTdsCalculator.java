package com.infinevo.payroll.payee.bill;

import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.tdsrate.TdsThresholdRule;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The TDS of one payee bill (W-125.7 §3), a pure function: no I/O, no clock. The caller reads the payee, the rates,
 * the certificate and the year's earlier bills; this works out the ledger rows and the net payable.
 *
 * <table>
 *   <caption>The rules, in order</caption>
 *   <tr><td>Base</td><td>Taxable amount when GST is shown separately, taxable + GST otherwise. Thresholds use the same
 *       base</td></tr>
 *   <tr><td>Year to date</td><td>The bases of the payee's approved bills of the kind and tax year, opening entries
 *       included</td></tr>
 *   <tr><td>Threshold</td><td>{@code NONE} always taxed; {@code ANNUAL} when year to date + base exceeds the yearly
 *       threshold; {@code SINGLE_OR_ANNUAL} also when the base exceeds the single-bill threshold. "Exceeds": equal is
 *       not taxed</td></tr>
 *   <tr><td>Catch-up</td><td>When the yearly test is crossed, each earlier untaxed bill is taxed now, at this bill's
 *       credit date, in its own ledger rows, superseding its below-threshold row</td></tr>
 *   <tr><td>Rate</td><td>A certificate in force on the credit date, on the part within its remaining limit; the rest at
 *       the payee's own rate, else the company's; with no valid PAN the higher of that and the no-PAN rate</td></tr>
 *   <tr><td>Amount</td><td>Base x rate / 100 per row, rounded to the whole rupee half up</td></tr>
 *   <tr><td>Net payable</td><td>Taxable + GST - TDS (catch-up included) - recovery carried in; never below 0, the rest
 *       carried as recovery to the next bill</td></tr>
 * </table>
 *
 * <p>No PAN (missing, invalid or inoperative) sets the certificate aside: the no-PAN rule applies notwithstanding any
 * other rate, and a lower-deduction certificate presupposes a PAN. Below the threshold nothing is deducted, PAN or not
 * ({@code tds_law_2026.md:72}).
 */
public final class PayeeTdsCalculator {

    /** Bills credited before this day belong to the 1961 Act (26Q) and are refused (W-125.7 §2 out of scope). */
    public static final LocalDate FIRST_CREDIT_DATE = LocalDate.of(2026, 4, 1);

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private PayeeTdsCalculator() {}

    /** The bill being worked out. {@code billId} is null for the preview of an unsaved bill. */
    public record Bill(
            UUID billId,
            LocalDate creditDate,
            BigDecimal taxableAmount,
            BigDecimal gstAmount,
            boolean gstShownSeparately) {

        public Bill {
            Objects.requireNonNull(creditDate, "creditDate must not be null");
            Objects.requireNonNull(taxableAmount, "taxableAmount must not be null");
            gstAmount = gstAmount == null ? BigDecimal.ZERO : gstAmount;
        }

        /** The TDS base and threshold base: taxable when GST is shown separately, taxable + GST otherwise. */
        public Money base() {
            Money taxable = Money.of(taxableAmount);
            return gstShownSeparately ? taxable : taxable.add(Money.of(gstAmount));
        }

        public Money total() {
            return Money.of(taxableAmount).add(Money.of(gstAmount));
        }
    }

    /**
     * An approved bill of the same payee, kind and year (opening entries included).
     *
     * @param taxed taxed on its own approval ({@code tds_applied}), or already caught up by a later bill
     * @param belowThresholdRowId its live below-threshold ledger row, superseded when a catch-up taxes it; may be null
     */
    public record PriorBill(
            UUID billId,
            LocalDate creditDate,
            String invoiceNumber,
            BigDecimal base,
            boolean taxed,
            UUID belowThresholdRowId) {

        public PriorBill {
            Objects.requireNonNull(billId, "billId must not be null");
            Objects.requireNonNull(base, "base must not be null");
        }
    }

    /**
     * The payee's lower-deduction certificate for the kind, if any.
     *
     * @param used the amounts already taxed under it (live ledger rows)
     */
    public record Certificate(
            UUID id,
            String number,
            BigDecimal ratePercent,
            LocalDate validFrom,
            LocalDate validTo,
            BigDecimal amountLimit,
            BigDecimal used) {

        public Certificate {
            Objects.requireNonNull(id, "id must not be null");
            Objects.requireNonNull(ratePercent, "ratePercent must not be null");
            used = used == null ? BigDecimal.ZERO : used;
        }

        /** In force on {@code day}: {@code valid_from <= day <= valid_to}. */
        public boolean inForceOn(LocalDate day) {
            return (validFrom == null || !day.isBefore(validFrom)) && (validTo == null || !day.isAfter(validTo));
        }

        public Money remaining() {
            Money left = Money.of(amountLimit).subtract(Money.of(used));
            return left.isNegative() ? Money.ZERO : left;
        }
    }

    /**
     * The rates in force for the kind on the credit date (W-125.5 {@code effective}) and the payee's own rate.
     *
     * @param singleBillThreshold null unless the rule is {@code SINGLE_OR_ANNUAL}
     * @param annualThreshold null for {@code NONE}
     * @param ownRatePercent the payee's own rate (W-125.6); null when none
     */
    public record Rates(
            TdsThresholdRule thresholdRule,
            BigDecimal companyRatePercent,
            BigDecimal singleBillThreshold,
            BigDecimal annualThreshold,
            BigDecimal noPanRatePercent,
            BigDecimal ownRatePercent) {

        public Rates {
            Objects.requireNonNull(thresholdRule, "thresholdRule must not be null");
            Objects.requireNonNull(companyRatePercent, "companyRatePercent must not be null");
        }
    }

    /**
     * Everything the calculation reads.
     *
     * @param priors the year's other approved bills of the payee and kind; the bill itself is skipped if present
     * @param certificate null when the payee has none for the kind
     * @param pan the PAN in force, snapshotted on each row; null when missing
     * @param recoveryIn TDS carried from the payee's last bill, recovered from this one
     */
    public record Input(
            Bill bill,
            List<PriorBill> priors,
            Rates rates,
            Certificate certificate,
            PanStatus panStatus,
            String pan,
            BigDecimal recoveryIn) {

        public Input {
            Objects.requireNonNull(bill, "bill must not be null");
            Objects.requireNonNull(rates, "rates must not be null");
            priors = priors == null ? List.of() : List.copyOf(priors);
            panStatus = panStatus == null ? PanStatus.MISSING : panStatus;
            recoveryIn = recoveryIn == null ? BigDecimal.ZERO : recoveryIn;
        }
    }

    /**
     * One ledger row to write.
     *
     * @param taxedBillId the bill whose amount is taxed: this bill (null in an unsaved preview) or, for a catch-up,
     *     the earlier one
     * @param supersedes the earlier bill's below-threshold row this catch-up row replaces; null otherwise
     */
    public record Row(
            UUID taxedBillId,
            LocalDate taxedBillCreditDate,
            String taxedBillInvoiceNumber,
            boolean catchUp,
            BigDecimal amount,
            BigDecimal ratePercent,
            BigDecimal tdsAmount,
            PayeeTdsRateReason reason,
            UUID certificateId,
            String certificateNumber,
            UUID supersedes) {}

    /**
     * The worked-out TDS.
     *
     * @param yearToDate the year's bases before this bill
     * @param taxed this bill crossed a threshold (or the kind has none)
     * @param annualCrossed the yearly test was crossed, so earlier untaxed bills were caught up
     * @param billTds TDS on this bill's own amount
     * @param catchUpTds TDS on earlier bills caught up now
     */
    public record Result(
            Money base,
            String financialYear,
            String quarter,
            Money yearToDate,
            boolean taxed,
            boolean singleCrossed,
            boolean annualCrossed,
            List<Row> rows,
            Money billTds,
            Money catchUpTds,
            Money totalTds,
            Money recoveryIn,
            Money recoveryApplied,
            Money recoveryCarried,
            Money netPayable,
            Money certificateUsed) {

        public Money yearToDateAfter() {
            return yearToDate.add(base);
        }

        public List<Row> catchUpRows() {
            return rows.stream().filter(Row::catchUp).toList();
        }
    }

    public static Result calculate(Input in) {
        Bill bill = in.bill();
        Rates rates = in.rates();
        Money base = bill.base();
        TdsQuarter quarter = TdsQuarter.of(bill.creditDate());

        List<PriorBill> priors = in.priors().stream()
                .filter(p -> bill.billId() == null || !bill.billId().equals(p.billId()))
                .sorted(Comparator.comparing(PriorBill::creditDate, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        Money yearToDate = Money.ZERO;
        for (PriorBill p : priors) {
            yearToDate = yearToDate.add(Money.of(p.base()));
        }
        Money after = yearToDate.add(base);

        boolean single = false;
        boolean annual = false;
        boolean taxed;
        switch (rates.thresholdRule()) {
            case NONE -> taxed = true;
            case ANNUAL -> {
                annual = exceeds(after, rates.annualThreshold());
                taxed = annual;
            }
            case SINGLE_OR_ANNUAL -> {
                single = exceeds(base, rates.singleBillThreshold());
                annual = exceeds(after, rates.annualThreshold());
                taxed = single || annual;
            }
            default -> throw new IllegalStateException("Unknown threshold rule " + rates.thresholdRule());
        }

        List<Row> rows = new ArrayList<>();
        CertificateLimit limit = new CertificateLimit(in, bill.creditDate());
        Money catchUpTds = Money.ZERO;
        if (annual) {
            for (PriorBill p : priors) {
                if (p.taxed()) {
                    continue;
                }
                List<Row> pieces =
                        pieces(in, limit, p.billId(), p.creditDate(), p.invoiceNumber(), Money.of(p.base()), true);
                for (int i = 0; i < pieces.size(); i++) {
                    Row r = pieces.get(i);
                    if (i == 0 && p.belowThresholdRowId() != null) {
                        r = withSupersedes(r, p.belowThresholdRowId());
                    }
                    rows.add(r);
                    catchUpTds = catchUpTds.add(Money.of(r.tdsAmount()));
                }
            }
        }
        Money billTds = Money.ZERO;
        if (taxed) {
            for (Row r : pieces(in, limit, bill.billId(), bill.creditDate(), null, base, false)) {
                rows.add(r);
                billTds = billTds.add(Money.of(r.tdsAmount()));
            }
        } else {
            rows.add(new Row(
                    bill.billId(),
                    bill.creditDate(),
                    null,
                    false,
                    base.toAmount(),
                    BigDecimal.ZERO.setScale(2),
                    BigDecimal.ZERO.setScale(2),
                    PayeeTdsRateReason.BELOW_THRESHOLD,
                    null,
                    null,
                    null));
        }

        Money totalTds = billTds.add(catchUpTds);
        Money total = bill.total();
        Money recoveryIn = Money.of(in.recoveryIn());
        Money left = total.subtract(totalTds);
        Money recoveryApplied = left.isPositive() ? min(recoveryIn, left) : Money.ZERO;
        Money net = left.subtract(recoveryApplied);
        Money carried = Money.ZERO;
        if (net.isNegative()) {
            carried = net.negate().add(recoveryIn.subtract(recoveryApplied));
            net = Money.ZERO;
        } else {
            carried = recoveryIn.subtract(recoveryApplied);
        }
        return new Result(
                base,
                quarter.financialYear().label(),
                quarter.quarter(),
                yearToDate,
                taxed,
                single,
                annual,
                List.copyOf(rows),
                billTds,
                catchUpTds,
                totalTds,
                recoveryIn,
                recoveryApplied,
                carried,
                net,
                limit.usedNow);
    }

    /** "Exceeds": strictly more than the threshold. A missing threshold is never exceeded. */
    static boolean exceeds(Money amount, BigDecimal threshold) {
        return threshold != null && amount.compareTo(Money.of(threshold)) > 0;
    }

    /** The certificate's remaining limit, used up piece by piece through one calculation. */
    private static final class CertificateLimit {
        private final Certificate certificate;
        private Money remaining;
        private Money usedNow = Money.ZERO;

        CertificateLimit(Input in, LocalDate creditDate) {
            Certificate c = in.certificate();
            boolean applies = c != null && !in.panStatus().noPanRate() && c.inForceOn(creditDate);
            this.certificate = applies ? c : null;
            this.remaining = applies ? c.remaining() : Money.ZERO;
        }

        /** Takes up to {@code amount} from the limit; returns what was taken. */
        Money take(Money amount) {
            if (certificate == null || !remaining.isPositive()) {
                return Money.ZERO;
            }
            Money taken = min(amount, remaining);
            remaining = remaining.subtract(taken);
            usedNow = usedNow.add(taken);
            return taken;
        }
    }

    /** The rows taxing {@code amount}: the certificate part first, then the rest at step 2 / 3. */
    private static List<Row> pieces(
            Input in,
            CertificateLimit limit,
            UUID taxedBillId,
            LocalDate taxedDate,
            String invoice,
            Money amount,
            boolean catchUp) {
        List<Row> rows = new ArrayList<>();
        Money certPart = limit.take(amount);
        if (certPart.isPositive()) {
            Certificate c = limit.certificate;
            rows.add(row(
                    taxedBillId,
                    taxedDate,
                    invoice,
                    catchUp,
                    certPart,
                    c.ratePercent(),
                    PayeeTdsRateReason.CERTIFICATE,
                    c.id(),
                    c.number()));
        }
        Money rest = amount.subtract(certPart);
        if (rest.isPositive() || rows.isEmpty()) {
            Rates r = in.rates();
            BigDecimal rate = r.ownRatePercent() != null ? r.ownRatePercent() : r.companyRatePercent();
            PayeeTdsRateReason reason =
                    r.ownRatePercent() != null ? PayeeTdsRateReason.PAYEE : PayeeTdsRateReason.COMPANY;
            if (in.panStatus().noPanRate()
                    && r.noPanRatePercent() != null
                    && r.noPanRatePercent().compareTo(rate) >= 0) {
                rate = r.noPanRatePercent();
                reason = PayeeTdsRateReason.NO_PAN;
            }
            rows.add(row(taxedBillId, taxedDate, invoice, catchUp, rest, rate, reason, null, null));
        }
        return rows;
    }

    private static Row row(
            UUID taxedBillId,
            LocalDate taxedDate,
            String invoice,
            boolean catchUp,
            Money amount,
            BigDecimal ratePercent,
            PayeeTdsRateReason reason,
            UUID certificateId,
            String certificateNumber) {
        BigDecimal rate = ratePercent.setScale(2, RoundingMode.HALF_UP);
        return new Row(
                taxedBillId,
                taxedDate,
                invoice,
                catchUp,
                amount.toAmount(),
                rate,
                tds(amount, rate),
                reason,
                certificateId,
                certificateNumber,
                null);
    }

    /** Amount x rate / 100, rounded once to the whole rupee, half up (W-125.7 §3 "Amount"). */
    static BigDecimal tds(Money amount, BigDecimal ratePercent) {
        return amount.raw()
                .multiply(ratePercent)
                .divide(HUNDRED)
                .setScale(0, RoundingMode.HALF_UP)
                .setScale(2);
    }

    private static Row withSupersedes(Row r, UUID rowId) {
        return new Row(
                r.taxedBillId(),
                r.taxedBillCreditDate(),
                r.taxedBillInvoiceNumber(),
                r.catchUp(),
                r.amount(),
                r.ratePercent(),
                r.tdsAmount(),
                r.reason(),
                r.certificateId(),
                r.certificateNumber(),
                rowId);
    }

    private static Money min(Money a, Money b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
