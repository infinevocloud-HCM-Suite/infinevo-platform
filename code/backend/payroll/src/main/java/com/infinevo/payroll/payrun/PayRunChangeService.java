package com.infinevo.payroll.payrun;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputResponse;
import com.infinevo.core.payinput.PayInputService;
import com.infinevo.payroll.salary.CtcStructure;
import com.infinevo.payroll.salary.CtcStructureRepository;
import com.infinevo.shared.money.Money;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lists what changed for a pay run since it was computed (or inclusion changes for a never-computed
 * run): inclusion shifts, salary revisions, and pay entries (W-114.34).
 */
@Service
@Transactional(readOnly = true)
public class PayRunChangeService {

    static final int MAX_ITEMS = 50;
    private static final Set<PayRunStatus> CHANGE_STATUSES =
            EnumSet.of(PayRunStatus.DRAFT, PayRunStatus.COMPUTED, PayRunStatus.FAILED);

    private final PayRunRepository payRuns;
    private final EmployeePayRunRepository employeePayRuns;
    private final EmployeeService employeeService;
    private final PayRunInclusionService inclusionService;
    private final CtcStructureRepository ctcStructures;
    private final PayInputService payInputService;

    public PayRunChangeService(
            PayRunRepository payRuns,
            EmployeePayRunRepository employeePayRuns,
            EmployeeService employeeService,
            PayRunInclusionService inclusionService,
            CtcStructureRepository ctcStructures,
            PayInputService payInputService) {
        this.payRuns = payRuns;
        this.employeePayRuns = employeePayRuns;
        this.employeeService = employeeService;
        this.inclusionService = inclusionService;
        this.ctcStructures = ctcStructures;
        this.payInputService = payInputService;
    }

    public PayRunChangesResponse changes(UUID payRunId) {
        return changes(payRunId, true);
    }

    /**
     * The changes; without {@code showAmounts} (no {@code payroll.run.view_amounts}) no detail carries
     * a CTC or pay entry amount.
     */
    public PayRunChangesResponse changes(UUID payRunId, boolean showAmounts) {
        Objects.requireNonNull(payRunId, "payRunId must not be null");
        UUID tenantId = TenantContext.require();
        PayRun run = payRuns.findByIdAndTenantId(payRunId, tenantId)
                .orElseThrow(() -> new PayRunNotFoundException(payRunId));
        return computeChanges(tenantId, run, showAmounts);
    }

    /** Counts changes for the AI helper summary (W-114.34, W-114.21). */
    public int countChanges(UUID tenantId, PayRun run) {
        return computeChanges(tenantId, run, false).totalCount();
    }

    private PayRunChangesResponse computeChanges(UUID tenantId, PayRun run, boolean showAmounts) {
        if (!CHANGE_STATUSES.contains(run.getStatus())) {
            return new PayRunChangesResponse(List.of(), 0, run.getComputedAt());
        }

        List<EmployeePayRun> existingRows = employeePayRuns.findByTenantIdAndPayrunId(tenantId, run.getId());
        Map<UUID, EmployeePayRun> byEmployeeId = new LinkedHashMap<>();
        for (EmployeePayRun row : existingRows) {
            byEmployeeId.put(row.getEmployeeId(), row);
        }

        List<EmployeeResponse> employees =
                employeeService.listEmployedBetween(run.getPeriodStart(), run.getPeriodEnd());
        Map<UUID, EmployeeResponse> employeeInfo = new LinkedHashMap<>();
        for (EmployeeResponse emp : employees) {
            employeeInfo.put(emp.id(), emp);
        }

        List<ChangeItem> allChanges = new ArrayList<>();

        // 1. Inclusion changes (always checked, even when never computed)
        if (run.getRunType() == PayRunType.REGULAR) {
            List<InclusionDecision> decisions = inclusionService.decide(
                    tenantId, run.getPeriod(), employees, run.getPeriodStart(), run.getPeriodEnd());
            for (InclusionDecision decision : decisions) {
                EmployeeResponse emp = employeeInfo.get(decision.employeeId());
                String empNo = emp != null ? emp.employeeNumber() : "";
                String empName = fullName(emp);
                EmployeePayRun existing = byEmployeeId.get(decision.employeeId());

                if (existing == null) {
                    if (decision.inclusionStatus() == InclusionStatus.INCLUDED) {
                        allChanges.add(new ChangeItem(ChangeKind.NOW_INCLUDED, empNo, empName, "Added to run", null));
                    } else {
                        allChanges.add(new ChangeItem(
                                ChangeKind.NOW_SKIPPED, empNo, empName, skipDetail(decision.skipReason()), null));
                    }
                    continue;
                }

                if (existing.getInclusionStatus() != decision.inclusionStatus()) {
                    if (decision.inclusionStatus() == InclusionStatus.INCLUDED) {
                        allChanges.add(
                                new ChangeItem(ChangeKind.NOW_INCLUDED, empNo, empName, "Now eligible for run", null));
                    } else {
                        allChanges.add(new ChangeItem(
                                ChangeKind.NOW_SKIPPED, empNo, empName, skipDetail(decision.skipReason()), null));
                    }
                } else if (decision.inclusionStatus() == InclusionStatus.SKIPPED
                        && existing.getSkipReason() != decision.skipReason()) {
                    allChanges.add(new ChangeItem(
                            ChangeKind.NOW_SKIPPED, empNo, empName, skipDetail(decision.skipReason()), null));
                }
            }
        }

        Instant computedAt = run.getComputedAt();
        if (computedAt != null) {
            // 2. Salary revisions since compute
            for (EmployeePayRun row : existingRows) {
                if (row.getInclusionStatus() != InclusionStatus.INCLUDED) {
                    continue;
                }
                Optional<CtcStructure> active = ctcStructures
                        .findFirstByTenantIdAndEmployeeIdAndCancelledFalseAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                                tenantId, row.getEmployeeId(), run.getPeriodEnd());
                if (active.isEmpty()) {
                    continue;
                }
                CtcStructure latest = active.get();
                boolean versionChanged = !Objects.equals(latest.getId(), row.getSalaryVersionId());
                boolean modifiedAfterCompute =
                        latest.getCreatedAt() != null && latest.getCreatedAt().isAfter(computedAt);
                if (versionChanged || modifiedAfterCompute) {
                    EmployeeResponse emp = employeeInfo.get(row.getEmployeeId());
                    allChanges.add(new ChangeItem(
                            ChangeKind.SALARY_REVISED,
                            emp != null ? emp.employeeNumber() : "",
                            fullName(emp),
                            showAmounts
                                    ? "Salary updated (CTC " + formatMoney(latest.getAnnualCtc()) + ")"
                                    : "Salary updated",
                            latest.getCreatedAt()));
                }
            }

            // 3. Pay entries created after compute
            List<PayInputResponse> inputs =
                    payInputService.forPeriod(run.getPeriod()).rows();
            for (PayInputResponse input : inputs) {
                if (input.createdAt() == null || !input.createdAt().isAfter(computedAt)) {
                    continue;
                }
                EmployeeResponse emp = employeeInfo.get(input.employeeId());
                boolean reversal = input.reversesId() != null;
                allChanges.add(new ChangeItem(
                        reversal ? ChangeKind.PAY_ENTRY_REVERSED : ChangeKind.PAY_ENTRY_ADDED,
                        emp != null ? emp.employeeNumber() : "",
                        fullName(emp),
                        payInputDetail(input, showAmounts),
                        input.createdAt()));
            }
        }

        int totalCount = allChanges.size();
        List<ChangeItem> capped =
                totalCount <= MAX_ITEMS ? List.copyOf(allChanges) : List.copyOf(allChanges.subList(0, MAX_ITEMS));
        return new PayRunChangesResponse(capped, totalCount, computedAt);
    }

    private static String skipDetail(SkipReason reason) {
        if (reason == null) {
            return "Skipped";
        }
        return switch (reason) {
            case HELD_FOR_SETTLEMENT -> "Held for final settlement";
            case SETTLED -> "Already settled";
            case NO_SALARY -> "No active salary";
            case NO_BANK_DETAILS -> "Missing bank details";
            case NOT_AN_EMPLOYEE -> "Not an employee";
        };
    }

    private static String payInputDetail(PayInputResponse input, boolean showAmounts) {
        String label =
                switch (input.kind()) {
                    case REIMBURSEMENT -> "Reimbursement";
                    case AD_HOC_DEDUCTION -> "Deduction";
                    case ONE_TIME_PAYOUT -> "One-time payout";
                    case OVERTIME -> "Overtime";
                    case LOP_DAYS -> "LOP days";
                    case EXEMPT_PAYOUT -> "Exempt payout";
                    case TAX_DEDUCTION -> "Tax deduction";
                };
        if (input.kind() == PayInputKind.LOP_DAYS && input.quantity() != null) {
            return label + " " + input.quantity().stripTrailingZeros().toPlainString();
        }
        if (showAmounts && input.amount() != null) {
            return label + " " + formatMoney(input.amount());
        }
        return label;
    }

    private static String fullName(EmployeeResponse emp) {
        if (emp == null) {
            return "";
        }
        String first = emp.firstName() != null ? emp.firstName().trim() : "";
        String last = emp.lastName() != null ? emp.lastName().trim() : "";
        return (first + " " + last).trim();
    }

    private static String formatMoney(BigDecimal amount) {
        if (amount == null) {
            return "0";
        }
        Money money = Money.of(amount);
        NumberFormat nf = NumberFormat.getNumberInstance(Locale.US);
        nf.setMaximumFractionDigits(0);
        return nf.format(money.toAmount());
    }

    public enum ChangeKind {
        NOW_INCLUDED,
        NOW_SKIPPED,
        SALARY_REVISED,
        PAY_ENTRY_ADDED,
        PAY_ENTRY_REVERSED
    }

    public record ChangeItem(
            @JsonProperty("kind") ChangeKind kind,
            @JsonProperty("employee_number") String employeeNumber,
            @JsonProperty("employee_name") String employeeName,
            @JsonProperty("detail") String detail,
            @JsonProperty("changed_at") Instant changedAt) {}

    public record PayRunChangesResponse(
            @JsonProperty("items") List<ChangeItem> items,
            @JsonProperty("total_count") int totalCount,
            @JsonProperty("computed_at") Instant computedAt) {}
}
