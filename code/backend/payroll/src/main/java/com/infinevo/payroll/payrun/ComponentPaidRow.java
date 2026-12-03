package com.infinevo.payroll.payrun;

import java.math.BigDecimal;

/** W-124.2: what one component paid an employee in one month's runs of one status ("2026-07"). */
public record ComponentPaidRow(String period, PayRunStatus status, BigDecimal amount) {}
