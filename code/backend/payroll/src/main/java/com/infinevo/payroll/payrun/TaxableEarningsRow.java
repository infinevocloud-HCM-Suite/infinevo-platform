package com.infinevo.payroll.payrun;

import java.math.BigDecimal;

/**
 * W-128.1: the taxable earnings one employee was paid in one month's runs of one type ("2026-07"). The
 * run type is kept apart because only a regular run stands for the month's salary: an off-cycle run is
 * paid on top of it.
 */
public record TaxableEarningsRow(String period, PayRunType runType, BigDecimal amount) {}
