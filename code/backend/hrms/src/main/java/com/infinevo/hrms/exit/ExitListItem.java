package com.infinevo.hrms.exit;

import com.infinevo.core.exit.ExitReason;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One row of the exits list (W-103 §11): the clearance as "3 of 6", and whether the exit is due to be marked as
 * left (W-103.3). {@code settlementStatus} is the final settlement's state as payroll reports it (W-103.4), null
 * when there is none.
 */
public record ExitListItem(
        UUID id,
        UUID employeeId,
        String employeeName,
        String employeeNumber,
        ExitReason reason,
        ExitSource source,
        ExitStatus status,
        LocalDate lastWorkingDay,
        int clearanceDone,
        int clearanceTotal,
        boolean dueToBeMarkedAsLeft,
        com.infinevo.core.exit.FinalSettlementFacts.Status settlementStatus) {}
