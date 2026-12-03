package com.infinevo.payroll.salary;

import com.infinevo.payroll.payrun.EarningFrequency;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The payout months of a variable earning line (W-124.1). A variable earning paid quarterly,
 * half-yearly or yearly pays in the months its line names, the amount each; its annual amount is
 * their sum. A line saved without months gets the frequency's default months at annual / n.
 *
 * <table>
 *   <tr><th>Frequency</th><th>Default months</th></tr>
 *   <tr><td>QUARTERLY</td><td>Jan, Apr, Jul, Oct</td></tr>
 *   <tr><td>HALF_YEARLY</td><td>Jan, Jul</td></tr>
 *   <tr><td>YEARLY</td><td>Jan</td></tr>
 * </table>
 */
public final class PayoutPlans {

    private PayoutPlans() {}

    /** The frequency of a line that takes payout months: variable and not monthly; else empty. */
    public static Optional<EarningFrequency> periodic(boolean variable, String earningFrequency) {
        if (!variable) {
            return Optional.empty();
        }
        return EarningFrequency.parse(earningFrequency).filter(f -> f != EarningFrequency.MONTHLY);
    }

    /** The months a frequency pays in by default. */
    public static List<Integer> defaultMonths(EarningFrequency frequency) {
        return switch (frequency) {
            case QUARTERLY -> List.of(1, 4, 7, 10);
            case HALF_YEARLY -> List.of(1, 7);
            case YEARLY -> List.of(1);
            case MONTHLY -> List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        };
    }

    /**
     * The default months at an equal share of {@code annual}, at scale 4; the last month takes what
     * rounding leaves, so the amounts add up to {@code annual} exactly.
     */
    public static List<PayoutMonth> defaultPlan(EarningFrequency frequency, BigDecimal annual) {
        List<Integer> months = defaultMonths(frequency);
        BigDecimal total = annual == null ? BigDecimal.ZERO : annual.setScale(4, RoundingMode.HALF_UP);
        BigDecimal each = total.divide(BigDecimal.valueOf(months.size()), 4, RoundingMode.HALF_UP);
        List<PayoutMonth> plan = new ArrayList<>();
        BigDecimal given = BigDecimal.ZERO;
        for (int i = 0; i < months.size(); i++) {
            BigDecimal amount = i == months.size() - 1 ? total.subtract(given) : each;
            plan.add(new PayoutMonth(months.get(i), amount));
            given = given.add(amount);
        }
        return plan;
    }

    /**
     * Checks a sent plan: at least one month, months 1 to 12 without repeats, amounts present and not
     * negative. Returns it sorted by month, amounts at scale 4.
     */
    public static List<PayoutMonth> validated(List<PayoutMonth> payouts, String field) {
        if (payouts == null || payouts.isEmpty()) {
            throw new SalaryValidationException(field, "Choose at least one payout month");
        }
        Set<Integer> seen = new HashSet<>();
        List<PayoutMonth> clean = new ArrayList<>();
        for (PayoutMonth p : payouts) {
            if (p == null || p.month() < 1 || p.month() > 12) {
                throw new SalaryValidationException(field, "A payout month must be between 1 and 12");
            }
            if (!seen.add(p.month())) {
                throw new SalaryValidationException(field, "Month " + p.month() + " is listed twice");
            }
            if (p.amount() == null || p.amount().signum() < 0) {
                throw new SalaryValidationException(field, "Each payout month needs an amount of 0 or more");
            }
            clean.add(new PayoutMonth(p.month(), p.amount().setScale(4, RoundingMode.HALF_UP)));
        }
        clean.sort(Comparator.comparingInt(PayoutMonth::month));
        return clean;
    }

    /** The sum of a plan's amounts. */
    public static BigDecimal total(List<PayoutMonth> payouts) {
        BigDecimal sum = BigDecimal.ZERO;
        for (PayoutMonth p : payouts) {
            sum = sum.add(p.amount());
        }
        return sum;
    }

    /** The amount a plan pays in {@code month}, or empty when the month is not in it. */
    public static Optional<BigDecimal> amountIn(List<PayoutMonth> payouts, int month) {
        if (payouts == null) {
            return Optional.empty();
        }
        return payouts.stream()
                .filter(p -> p.month() == month)
                .map(PayoutMonth::amount)
                .findFirst();
    }
}
