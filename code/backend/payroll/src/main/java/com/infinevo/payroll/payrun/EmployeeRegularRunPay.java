package com.infinevo.payroll.payrun;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The regular run that carries an employee for a month, and what it pays them (W-90.3): the reference
 * line a settlement shows for the exit month when the last salary is not held.
 *
 * @param netPay null until the run is computed
 */
public record EmployeeRegularRunPay(String period, UUID payRunId, PayRunStatus status, BigDecimal netPay) {}
