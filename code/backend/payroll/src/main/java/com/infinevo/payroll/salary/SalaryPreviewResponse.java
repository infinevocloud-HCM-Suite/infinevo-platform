package com.infinevo.payroll.salary;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.payroll.statutory.lines.SalaryStatutoryItemResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Response payload for a salary preview: the split a save would store, its statutory lines and a monthly
 * take-home estimate (W-75.1). Nothing behind it is saved.
 *
 * <p>{@code takeHomeMonthlyEstimate} = gross − employee EPF − employee ESI − PT. It is an estimate: no TDS and no
 * loss of pay. {@code ptEstimated} is {@code false} when PT applies but the employee has no work location to
 * resolve it from; PT is then left out of the estimate.
 *
 * <p>W-124: gross and take-home are for an ordinary month. A variable earning paid in set months (a bonus paid in
 * January and July) is left out of them and listed in {@code variableMonths}, one row per payout month with that
 * month's gross and take-home (before TDS; statutory deductions as in a regular month).
 */
public record SalaryPreviewResponse(
        UUID employeeId,
        LocalDate effectiveFrom,
        BigDecimal annualCtc,
        BigDecimal monthlyCtc,
        List<SalaryComponentItemResponse> earnings,
        List<SalaryComponentItemResponse> benefits,
        List<SalaryComponentItemResponse> reimbursements,
        List<SalaryStatutoryItemResponse> statutory,
        BigDecimal grossMonthly,
        List<MonthlyLine> employeeDeductionsMonthly,
        List<MonthlyLine> employerContributionsMonthly,
        BigDecimal takeHomeMonthlyEstimate,
        boolean ptEstimated,
        UUID balancingComponentId,
        List<VariableMonth> variableMonths,
        @JsonProperty("pay_run_impact") SalaryPayRunImpact.PayRunImpact payRunImpact) {

    public SalaryPreviewResponse {
        variableMonths = variableMonths == null ? List.of() : List.copyOf(variableMonths);
    }

    public SalaryPreviewResponse(
            UUID employeeId,
            LocalDate effectiveFrom,
            BigDecimal annualCtc,
            BigDecimal monthlyCtc,
            List<SalaryComponentItemResponse> earnings,
            List<SalaryComponentItemResponse> benefits,
            List<SalaryComponentItemResponse> reimbursements,
            List<SalaryStatutoryItemResponse> statutory,
            BigDecimal grossMonthly,
            List<MonthlyLine> employeeDeductionsMonthly,
            List<MonthlyLine> employerContributionsMonthly,
            BigDecimal takeHomeMonthlyEstimate,
            boolean ptEstimated,
            UUID balancingComponentId,
            List<VariableMonth> variableMonths) {
        this(
                employeeId,
                effectiveFrom,
                annualCtc,
                monthlyCtc,
                earnings,
                benefits,
                reimbursements,
                statutory,
                grossMonthly,
                employeeDeductionsMonthly,
                employerContributionsMonthly,
                takeHomeMonthlyEstimate,
                ptEstimated,
                balancingComponentId,
                variableMonths,
                null);
    }

    /** A month (1-12) with variable pay: the components paid, their total, and that month's gross and take-home. */
    public record VariableMonth(
            int month,
            List<String> componentNames,
            BigDecimal amount,
            BigDecimal grossInMonth,
            BigDecimal takeHomeInMonth) {

        public VariableMonth {
            componentNames = componentNames == null ? List.of() : List.copyOf(componentNames);
        }
    }

    /** One monthly statutory amount, by component code ({@code EPF_EMPLOYEE}, {@code ESI_EMPLOYEE}, {@code PT}, …). */
    public record MonthlyLine(String componentCode, BigDecimal monthlyAmount, boolean includedInCtc) {}
}
