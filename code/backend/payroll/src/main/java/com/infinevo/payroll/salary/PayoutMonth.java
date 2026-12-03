package com.infinevo.payroll.salary;

import java.math.BigDecimal;
import java.time.YearMonth;

/**
 * One payout of a variable earning line (W-124.1): the calendar month it is paid in, 1 to 12, every
 * year the version is in force, and the planned amount, which counts toward CTC.
 *
 * <p>W-124.2: HR may set the amount actually paid for one payout ({@code payAmount}) without a new
 * version. It applies only to {@code payPeriod} ("2027-01"); CTC keeps the planned {@code amount}, and
 * every other year pays the planned amount again.
 */
public record PayoutMonth(int month, BigDecimal amount, BigDecimal payAmount, String payPeriod) {

    public PayoutMonth(int month, BigDecimal amount) {
        this(month, amount, null, null);
    }

    /** What this payout pays in {@code period}: HR's amount for that period, else the planned one. */
    public BigDecimal amountFor(YearMonth period) {
        if (payAmount != null && payPeriod != null && period != null && payPeriod.equals(period.toString())) {
            return payAmount;
        }
        return amount;
    }

    /** Whether HR has set an amount for {@code period}. */
    public boolean changedFor(YearMonth period) {
        return payAmount != null && period != null && period.toString().equals(payPeriod);
    }
}
