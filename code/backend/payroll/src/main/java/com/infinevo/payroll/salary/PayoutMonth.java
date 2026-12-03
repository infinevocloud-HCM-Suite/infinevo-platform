package com.infinevo.payroll.salary;

import java.math.BigDecimal;

/**
 * One payout of a variable earning line (W-124.1): the calendar month it is paid in, 1 to 12, every
 * year the version is in force, and the amount paid that month.
 */
public record PayoutMonth(int month, BigDecimal amount) {}
