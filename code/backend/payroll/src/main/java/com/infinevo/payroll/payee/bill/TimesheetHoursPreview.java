package com.infinevo.payroll.payee.bill;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.payroll.payee.PayeeFeeBasis;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What a bill from timesheet hours would come to (W-125.9 §2 row 3). Nothing is saved; TDS is not in it (the bill's
 * own preview has it). Hours and quantities at two decimals, amounts at two.
 *
 * @param alreadyBilledHours hours on non-cancelled timesheet bills of exactly this period, billed by the hour
 * @param alreadyBilledDays days on non-cancelled timesheet bills of exactly this period, billed by the day
 * @param newHours approved hours less those already billed for this period, not below zero
 * @param newDays days worked less those already billed for this period, not below zero
 * @param quantity what the bill takes: {@code newHours} for an hourly rate, {@code newDays} for a daily one
 * @param amount {@code quantity x rate}, rounded half up to the paisa once
 * @param lines the bill's lines, one per project, adding up to {@code quantity} and {@code amount}
 * @param canBill false when {@code blockedReason} says why the bill cannot be made
 */
public record TimesheetHoursPreview(
        @JsonProperty("payee_id") UUID payeeId,
        @JsonProperty("payee_name") String payeeName,
        @JsonProperty("from") LocalDate from,
        @JsonProperty("to") LocalDate to,
        @JsonProperty("fee_basis") PayeeFeeBasis feeBasis,
        @JsonProperty("unit") PayeeBillUnit unit,
        @JsonProperty("rate") BigDecimal rate,
        @JsonProperty("approved_hours") BigDecimal approvedHours,
        @JsonProperty("days_worked") int daysWorked,
        @JsonProperty("pending_hours") BigDecimal pendingHours,
        @JsonProperty("by_project") List<ProjectRow> byProject,
        @JsonProperty("already_billed_hours") BigDecimal alreadyBilledHours,
        @JsonProperty("already_billed_days") BigDecimal alreadyBilledDays,
        @JsonProperty("already_billed_amount") BigDecimal alreadyBilledAmount,
        @JsonProperty("new_hours") BigDecimal newHours,
        @JsonProperty("new_days") BigDecimal newDays,
        @JsonProperty("quantity") BigDecimal quantity,
        @JsonProperty("amount") BigDecimal amount,
        @JsonProperty("lines") List<PayeeBillLineRequest> lines,
        @JsonProperty("can_bill") boolean canBill,
        @JsonProperty("blocked_reason") String blockedReason,
        @JsonProperty("warnings") List<String> warnings) {

    /** Approved hours on one project in the period. */
    public record ProjectRow(
            @JsonProperty("project_id") UUID projectId,
            @JsonProperty("project_name") String projectName,
            @JsonProperty("hours") BigDecimal hours) {}
}
