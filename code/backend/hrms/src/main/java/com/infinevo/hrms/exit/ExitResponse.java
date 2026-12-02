package com.infinevo.hrms.exit;

import com.infinevo.core.exit.ExitReason;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One exit as the exit page shows it (W-103 §11): the leaver, the dates, the notice shortfall, every step and who
 * took it (named, never a subject), the clearance, and what may be done next. The employee's own view leaves out the
 * manager's and HR's notes and the approval id.
 *
 * @param noticeShortfallDays required notice days minus the days from the notice date to the last day, both
 *     included; shown, never charged here (W-90 charges it). Null when it does not apply
 * @param canMarkAsLeft a {@code CONFIRMED} exit whose last working day is before today in the tenant's date
 * @param markAsLeftFrom the first day "Mark as left" works: the day after the last working day
 * @param settlementWarning set when a final settlement uses another last working day (W-103.4)
 * @param settlement the leaver's final settlement as payroll reports it (W-103.4); null when none, or on the
 *     employee's own view
 * @param payrollModule whether the company holds Payroll: without it the relieving letter waits for the clearance
 * @param letters the experience and the relieving letter, each with whether it can be opened (W-103.5)
 * @param canAgree whether the caller may press Agree now: {@code hrms.exit.approve}, the exit waits for the manager,
 *     and the caller is its approver (the reporting manager on the day, or whoever the approval engine lets decide
 *     the open step: an escalated approver, a reassignee or a delegate). The rule the server applies on Agree
 * @param canConfirm whether the caller may confirm: {@code hrms.exit.manage} and waiting for the manager or HR
 * @param canChange whether the caller may change the last day of a confirmed exit ({@code hrms.exit.manage})
 * @param canCancel whether the caller may cancel: {@code hrms.exit.manage} and the exit is open
 */
public record ExitResponse(
        UUID id,
        UUID employeeId,
        String employeeName,
        String employeeNumber,
        LocalDate dateOfJoining,
        ExitReason reason,
        ExitSource source,
        ExitStatus status,
        LocalDate noticeDate,
        LocalDate requestedLastWorkingDay,
        LocalDate lastWorkingDay,
        Integer requiredNoticeDays,
        Integer noticeShortfallDays,
        String employeeNote,
        UUID managerEmployeeId,
        String managerName,
        ManagerDecision managerDecision,
        String managerNote,
        Instant managerDecidedAt,
        UUID approvalInstanceId,
        Instant confirmedAt,
        String confirmedByName,
        String hrNote,
        String cancelReason,
        Instant cancelledAt,
        String cancelledByName,
        Instant withdrawnAt,
        Instant leftAt,
        String leftByName,
        Instant clearanceCompletedAt,
        int clearanceTotal,
        int clearancePending,
        List<ClearanceResponse> clearance,
        boolean canMarkAsLeft,
        LocalDate markAsLeftFrom,
        boolean canWithdraw,
        String settlementWarning,
        long version,
        Instant createdAt,
        com.infinevo.core.exit.FinalSettlementFacts.FinalSettlement settlement,
        boolean payrollModule,
        List<ExitLetterState> letters,
        boolean canAgree,
        boolean canConfirm,
        boolean canChange,
        boolean canCancel) {}
