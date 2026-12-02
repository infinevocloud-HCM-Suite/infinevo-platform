package com.infinevo.payroll.payrun;

import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputResponse;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The {@code PAY_INPUT} contributor (W-29.3 §3): the employee's slice of W-19's ledger for the
 * period, read once per run by the computation, as one line per kind with money in it.
 *
 * <table>
 *   <tr><th>Kind</th><th>Line</th></tr>
 *   <tr><td>OVERTIME</td><td>EARNING, taxable — rows with no amount pay nothing and are counted as unpriced</td></tr>
 *   <tr><td>ONE_TIME_PAYOUT</td><td>EARNING, taxable</td></tr>
 *   <tr><td>EXEMPT_PAYOUT</td><td>EARNING, not taxable (W-90.3)</td></tr>
 *   <tr><td>REIMBURSEMENT</td><td>REIMBURSEMENT, not taxable</td></tr>
 *   <tr><td>AD_HOC_DEDUCTION</td><td>DEDUCTION</td></tr>
 *   <tr><td>TAX_DEDUCTION</td><td>DEDUCTION with source {@code TAX} and code {@code TDS} — the line
 *       {@code TaxLineContributor} writes, so year-to-date TDS and Form 16 count it (W-90.3)</td></tr>
 *   <tr><td>LOP_DAYS</td><td>no money line — a day count {@link PayRunDays} reads</td></tr>
 * </table>
 *
 * <p>A reversal row carries the same positive quantity and amount as the row it reverses and a
 * {@code reverses_id} (W-19), so it is subtracted: a pair in one period nets to nothing. A kind whose
 * net is negative — a reversal posted to a later period than its original — is written on the
 * opposite side under {@code <KIND>_REVERSAL}, so every line amount stays non-negative.
 *
 * <p>W-90.3: on a {@code FINAL_SETTLEMENT} run this contributor writes only the month-level
 * (untagged) inputs the run picked up with the held salary; the inputs tagged with the run are
 * {@link SettlementInputLineContributor}'s, one line per label, after the statutory lines.
 *
 * <p>This contributor reads the ledger and nothing else: no source module's tables, no HTTP (BUG-005).
 */
@Component
@Order(300)
public class PayInputLineContributor implements PayLineContributor {

    static final String REVERSAL_SUFFIX = "_REVERSAL";

    /** The code of a TDS line, whoever writes it: {@code TaxLineContributor} or a {@code TAX_DEDUCTION} input. */
    public static final String TDS_CODE = "TDS";

    /** The name of a TDS line, as {@link #TDS_CODE}. */
    public static final String TDS_NAME = "Tax deducted at source";

    /**
     * How one kind is written when its net is positive. {@code code} is the kind's name except for
     * {@code TAX_DEDUCTION}, which is the TDS line.
     */
    record Mapping(LineKind lineKind, LineSource source, String code, String name, boolean taxable) {}

    /** {@code null} for {@code LOP_DAYS}, which is days and never a money line. */
    static Mapping mappingOf(PayInputKind kind) {
        return switch (kind) {
            case OVERTIME -> new Mapping(LineKind.EARNING, LineSource.PAY_INPUT, kind.name(), "Overtime", true);
            case ONE_TIME_PAYOUT ->
                new Mapping(LineKind.EARNING, LineSource.PAY_INPUT, kind.name(), "One-time payout", true);
            case EXEMPT_PAYOUT ->
                new Mapping(LineKind.EARNING, LineSource.PAY_INPUT, kind.name(), "Tax-exempt payout", false);
            case REIMBURSEMENT ->
                new Mapping(LineKind.REIMBURSEMENT, LineSource.PAY_INPUT, kind.name(), "Reimbursement", false);
            case AD_HOC_DEDUCTION ->
                new Mapping(LineKind.DEDUCTION, LineSource.PAY_INPUT, kind.name(), "Ad-hoc deduction", false);
            case TAX_DEDUCTION -> new Mapping(LineKind.DEDUCTION, LineSource.TAX, TDS_CODE, TDS_NAME, false);
            case LOP_DAYS -> null;
        };
    }

    /** The order lines are written in. */
    private static final List<PayInputKind> LINE_ORDER = List.of(
            PayInputKind.OVERTIME,
            PayInputKind.ONE_TIME_PAYOUT,
            PayInputKind.EXEMPT_PAYOUT,
            PayInputKind.REIMBURSEMENT,
            PayInputKind.AD_HOC_DEDUCTION,
            PayInputKind.TAX_DEDUCTION);

    @Override
    public List<PayLine> contribute(PayRunEmployeeContext ctx) {
        Objects.requireNonNull(ctx, "ctx must not be null");
        List<PayInputResponse> inputs = ctx.payInputs();
        if (ctx.runType() == PayRunType.FINAL_SETTLEMENT) {
            // W-90.3: the run's own tagged inputs are SettlementInputLineContributor's.
            inputs = inputs.stream().filter(row -> row.runRef() == null).toList();
        }
        Map<PayInputKind, Money> net = netAmountByKind(inputs);
        List<PayLine> lines = new ArrayList<>(4);
        for (PayInputKind kind : LINE_ORDER) {
            Mapping mapping = mappingOf(kind);
            PayLine line =
                    lineOf(mapping, net.getOrDefault(kind, Money.ZERO), mapping.code(), mapping.name(), kind.name());
            if (line != null) {
                lines.add(line);
            }
        }
        return lines;
    }

    /**
     * One net amount as a line, or {@code null} when it is zero. Positive: the mapping's side, under
     * {@code code} and {@code name}. Negative: the opposite side, never taxable, always source
     * {@code PAY_INPUT}, under {@code reversalCode + _REVERSAL} and {@code name + " reversal"}.
     */
    static PayLine lineOf(Mapping mapping, Money amount, String code, String name, String reversalCode) {
        if (mapping == null || amount.isZero()) {
            return null;
        }
        if (amount.isPositive()) {
            return new PayLine(mapping.lineKind(), mapping.source(), null, code, name, amount, mapping.taxable());
        }
        LineKind opposite = mapping.lineKind() == LineKind.DEDUCTION ? LineKind.EARNING : LineKind.DEDUCTION;
        return new PayLine(
                opposite,
                LineSource.PAY_INPUT,
                null,
                reversalCode + REVERSAL_SUFFIX,
                name + " reversal",
                amount.negate(),
                false);
    }

    /** Σ amount per kind, reversals subtracted; rows with no amount contribute nothing. */
    static Map<PayInputKind, Money> netAmountByKind(List<PayInputResponse> inputs) {
        Map<PayInputKind, Money> net = new EnumMap<>(PayInputKind.class);
        for (PayInputResponse row : nullSafe(inputs)) {
            if (row.amount() == null) {
                continue;
            }
            Money amount = Money.of(row.amount());
            net.merge(row.kind(), row.reversesId() == null ? amount : amount.negate(), Money::add);
        }
        return net;
    }

    /** Σ quantity of {@code LOP_DAYS}, reversals subtracted — the raw request {@link PayRunDays} caps. */
    static BigDecimal netLopDays(List<PayInputResponse> inputs) {
        BigDecimal days = BigDecimal.ZERO;
        for (PayInputResponse row : nullSafe(inputs)) {
            if (row.kind() == PayInputKind.LOP_DAYS && row.quantity() != null) {
                days = row.reversesId() == null ? days.add(row.quantity()) : days.subtract(row.quantity());
            }
        }
        return days;
    }

    /** Overtime rows with hours and no amount, net of reversals of such rows — paid nothing, counted (§13 decision 5). */
    static int unpricedCount(List<PayInputResponse> inputs) {
        int count = 0;
        for (PayInputResponse row : nullSafe(inputs)) {
            if (row.kind() == PayInputKind.OVERTIME && row.amount() == null) {
                count += row.reversesId() == null ? 1 : -1;
            }
        }
        return Math.max(count, 0);
    }

    private static List<PayInputResponse> nullSafe(List<PayInputResponse> inputs) {
        return inputs == null ? List.of() : inputs;
    }
}
