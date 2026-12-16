package com.infinevo.payroll.payrun;

import java.math.BigDecimal;

/**
 * Rule defining a large net-pay move between two monthly runs (W-114.21, shared with W-114.35):
 * {@code |this - last| >= max(MIN_CHANGE, |last| * CHANGE_SHARE)}.
 */
public final class LargeChangeRule {

    /** A net pay move this large, as a share of last month's net, is a large change - with {@link #MIN_CHANGE}. */
    public static final BigDecimal CHANGE_SHARE = new BigDecimal("0.20");

    /** ... and at least this many rupees, so a small salary does not flood the list. */
    public static final BigDecimal MIN_CHANGE = new BigDecimal("1000");

    private LargeChangeRule() {}

    public static boolean isLargeChange(BigDecimal lastNet, BigDecimal thisNet) {
        if (lastNet == null || thisNet == null) {
            return false;
        }
        BigDecimal move = thisNet.subtract(lastNet).abs();
        if (move.compareTo(MIN_CHANGE) < 0) {
            return false;
        }
        return move.compareTo(lastNet.abs().multiply(CHANGE_SHARE)) >= 0;
    }

    public static BigDecimal difference(BigDecimal before, BigDecimal after) {
        return orZero(after).subtract(orZero(before));
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
