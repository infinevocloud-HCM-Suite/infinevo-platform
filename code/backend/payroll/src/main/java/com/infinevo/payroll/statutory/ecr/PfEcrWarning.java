package com.infinevo.payroll.statutory.ecr;

import java.util.UUID;

/**
 * A pre-filing warning (W-87). {@code employeeId} is null for a warning about the whole run, such as a missing
 * establishment code.
 */
public record PfEcrWarning(
        UUID employeeId, String employeeNumber, String employeeName, String warningCode, String message) {}
