package com.infinevo.payroll.settlement;

import com.fasterxml.jackson.databind.JsonNode;
import com.infinevo.payroll.payrun.PayRunStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A settlement as the API returns it (W-90.3): header, lines, totals and what the statement should say
 * about tax and about lines that were not drafted. A preview has no id. {@code exitMonthSalary} is read
 * when the response is built and is stored nowhere.
 *
 * <p>{@code approvedBy}, {@code cancelledBy}, {@code createdBy} and a line's {@code changedBy} hold the
 * account id the audit column stores; the {@code *ByName} beside each is the person's display name, read
 * when the response is built (D-79, as a pay run does). A name is null when the account is not known,
 * and all of them are null on the leaver's own statement. {@code company} heads the printed statement.
 *
 * <p>{@code unpaidSalaryMonth} (YYYY-MM) is set on a cancelled settlement that held the last salary when
 * the monthly run of that month was already locked without the employee: nobody pays that month until HR
 * runs an off-cycle run or starts a new settlement. Null otherwise.
 */
public record SettlementResponse(
        UUID id,
        Employee employee,
        LocalDate lastWorkingDay,
        LocalDate noticeGivenOn,
        SettlementReason reason,
        Integer requiredNoticeDays,
        boolean salaryHeld,
        SettlementStatus status,
        List<Line> lines,
        Totals totals,
        String taxNote,
        List<String> notes,
        UUID payRunId,
        UUID gratuitySettlementId,
        String approvedBy,
        Instant approvedAt,
        Instant paidAt,
        String cancelledBy,
        Instant cancelledAt,
        String cancelReason,
        Instant createdAt,
        String createdBy,
        ExitMonthSalary exitMonthSalary,
        Company company,
        String approvedByName,
        String cancelledByName,
        String createdByName,
        String unpaidSalaryMonth) {

    /** The company the statement is from: its name, as on the payslip. Null when no name is on record. */
    public record Company(String name) {}

    /**
     * The monthly run that pays the exit month when the last salary is not held: a reference beside the
     * settlement, not one of its lines and not in its totals. {@code netPay} is null until that run is
     * computed. The whole object is null when the salary is held, or no monthly run has the employee yet.
     */
    public record ExitMonthSalary(String period, UUID payRunId, PayRunStatus status, BigDecimal netPay) {}

    public record Employee(UUID id, String number, String name, LocalDate dateOfJoining) {}

    /** {@code workings} is the stored JSON as an object, not as text. */
    public record Line(
            UUID id,
            SettlementLineCode code,
            SettlementLineKind kind,
            SettlementLineOrigin origin,
            String label,
            SettlementDeductionType deductionType,
            BigDecimal draftedAmount,
            BigDecimal amount,
            BigDecimal taxExemptAmount,
            boolean taxable,
            boolean included,
            boolean amountChanged,
            String changeReason,
            String changedBy,
            Instant changedAt,
            JsonNode workings,
            String changedByName) {}

    /** From the included lines. Only one of the last two is above zero. */
    public record Totals(
            BigDecimal totalEarnings,
            BigDecimal totalDeductions,
            BigDecimal netPayable,
            BigDecimal recoverableFromEmployee) {}
}
