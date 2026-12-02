package com.infinevo.payroll.settlement;

import java.time.LocalDate;
import java.util.UUID;

/**
 * What a settlement is about (W-90.3): the body of preview, start and the header update. It carries no
 * status and no approver; the server sets both.
 *
 * @param employeeId the leaver; ignored on a header update, where the settlement already names them
 * @param noticeGivenOn the resignation date, or the day the company gave notice; optional
 * @param requiredNoticeDays the notice HR counts for this settlement; null means the notice period on
 *     the employee record
 * @param salaryHeld true when the last salary is paid inside the settlement and not by the monthly run
 */
public record SettlementRequest(
        UUID employeeId,
        LocalDate lastWorkingDay,
        LocalDate noticeGivenOn,
        SettlementReason reason,
        Integer requiredNoticeDays,
        Boolean salaryHeld) {}
