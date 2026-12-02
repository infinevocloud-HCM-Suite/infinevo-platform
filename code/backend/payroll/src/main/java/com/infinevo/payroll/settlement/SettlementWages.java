package com.infinevo.payroll.settlement;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The monthly pay a settlement calculation starts from (W-90): Basic, DA and the gross of the
 * earnings paid every month, from the salary in force on the last working day.
 */
public record SettlementWages(BigDecimal basic, BigDecimal da, BigDecimal gross) {

    public SettlementWages {
        basic = scale(basic);
        da = scale(da);
        gross = scale(gross);
    }

    public static SettlementWages zero() {
        return new SettlementWages(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    public BigDecimal basicAndDa() {
        return basic.add(da);
    }

    private static BigDecimal scale(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (value.signum() < 0) {
            throw new IllegalArgumentException("A wage must not be negative");
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
