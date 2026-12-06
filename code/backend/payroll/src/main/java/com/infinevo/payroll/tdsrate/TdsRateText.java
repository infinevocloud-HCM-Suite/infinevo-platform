package com.infinevo.payroll.tdsrate;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** How the TDS rates screen, its errors and the AI helper write a rate and an amount (W-125.5). */
public final class TdsRateText {

    private TdsRateText() {}

    /** "10.00%"; {@code null} for {@code null}. */
    public static String percent(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    /** "₹50,000", "₹1,00,000" or "₹50,000.50", Indian grouping; {@code null} for {@code null}. */
    public static String rupees(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal v = value.setScale(2, RoundingMode.HALF_UP);
        String sign = v.signum() < 0 ? "-" : "";
        v = v.abs();
        String whole = v.toBigInteger().toString();
        String grouped;
        if (whole.length() <= 3) {
            grouped = whole;
        } else {
            StringBuilder head = new StringBuilder(whole.substring(0, whole.length() - 3));
            for (int i = head.length() - 2; i > 0; i -= 2) {
                head.insert(i, ',');
            }
            grouped = head + "," + whole.substring(whole.length() - 3);
        }
        int paise = v.remainder(BigDecimal.ONE).movePointRight(2).intValue();
        return sign + "₹" + grouped + (paise == 0 ? "" : String.format(".%02d", paise));
    }
}
