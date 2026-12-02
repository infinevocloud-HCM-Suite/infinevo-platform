package com.infinevo.payroll.settlement;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One row of the settlement list (W-90.3). {@code unpaidSalaryMonth} as on {@link SettlementResponse}.
 */
public record SettlementListItem(
        UUID id,
        SettlementResponse.Employee employee,
        LocalDate lastWorkingDay,
        SettlementReason reason,
        boolean salaryHeld,
        SettlementStatus status,
        SettlementResponse.Totals totals,
        UUID payRunId,
        Instant approvedAt,
        Instant paidAt,
        Instant createdAt,
        String unpaidSalaryMonth) {}
