package com.infinevo.payroll.payee.bill;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The sums of a bill from timesheet hours (W-125.9 §2 row 4): hours or days times the payee's rate, rounded half up to
 * the paisa once, on the total; then that total shared over the project lines so they add up to it exactly.
 */
final class TimesheetBillAmount {

    private static final int PAISA = 2;

    private TimesheetBillAmount() {}

    /** {@code quantity x rate}, rounded half up to the paisa: the one rounding of the bill. */
    static BigDecimal amount(BigDecimal quantity, BigDecimal rate) {
        Objects.requireNonNull(quantity, "quantity must not be null");
        Objects.requireNonNull(rate, "rate must not be null");
        return quantity.multiply(rate).setScale(PAISA, RoundingMode.HALF_UP);
    }

    /** One line's share of the bill. */
    record Share(String description, BigDecimal quantity, BigDecimal amount) {}

    /**
     * Shares {@code quantity} and {@code amount} over the lines in proportion to their weights (hours per project).
     * Each share but the heaviest is rounded to two decimals; the heaviest takes what is left, so the lines add up to
     * the bill's quantity and amount exactly and no line goes below zero. Weights of zero or less are left out; with
     * none left, one line named {@code fallback} carries everything.
     */
    static List<Share> allocate(
            Map<String, BigDecimal> weights, BigDecimal quantity, BigDecimal amount, String fallback) {
        List<Map.Entry<String, BigDecimal>> kept = weights.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue().signum() > 0)
                .toList();
        if (kept.isEmpty()) {
            return List.of(new Share(fallback, quantity.setScale(PAISA), amount.setScale(PAISA)));
        }
        BigDecimal total = kept.stream().map(Map.Entry::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        int heaviest = 0;
        for (int i = 1; i < kept.size(); i++) {
            if (kept.get(i).getValue().compareTo(kept.get(heaviest).getValue()) > 0) {
                heaviest = i;
            }
        }
        List<Share> out = new ArrayList<>();
        BigDecimal quantityLeft = quantity.setScale(PAISA);
        BigDecimal amountLeft = amount.setScale(PAISA);
        for (int i = 0; i < kept.size(); i++) {
            if (i == heaviest) {
                out.add(null);
                continue;
            }
            BigDecimal w = kept.get(i).getValue();
            BigDecimal q = quantity.multiply(w).divide(total, PAISA, RoundingMode.HALF_UP);
            BigDecimal a = amount.multiply(w).divide(total, PAISA, RoundingMode.HALF_UP);
            quantityLeft = quantityLeft.subtract(q);
            amountLeft = amountLeft.subtract(a);
            out.add(new Share(kept.get(i).getKey(), q, a));
        }
        out.set(heaviest, new Share(kept.get(heaviest).getKey(), quantityLeft, amountLeft));
        return out;
    }
}
