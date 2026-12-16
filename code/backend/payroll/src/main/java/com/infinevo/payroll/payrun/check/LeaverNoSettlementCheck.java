package com.infinevo.payroll.payrun.check;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.payroll.settlement.FnfSettlement;
import com.infinevo.payroll.settlement.FnfSettlementRepository;
import com.infinevo.payroll.settlement.SettlementStatus;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Employees terminated in the period without a DRAFT, APPROVED, or PAID settlement (W-114.35). */
@Component
@Order(3)
public class LeaverNoSettlementCheck implements PayRunCheckRule {

    public static final String CODE = "LEAVER_NO_SETTLEMENT";
    public static final String LINK = "/payroll/settlements/new";

    private static final Set<SettlementStatus> ACTIVE_STATUSES =
            Set.of(SettlementStatus.DRAFT, SettlementStatus.APPROVED, SettlementStatus.PAID);

    private final EmployeeService employeeService;
    private final FnfSettlementRepository settlementRepository;

    public LeaverNoSettlementCheck(EmployeeService employeeService, FnfSettlementRepository settlementRepository) {
        this.employeeService = employeeService;
        this.settlementRepository = settlementRepository;
    }

    @Override
    public Optional<PayRunCheck> evaluate(PayRunCheckContext context) {
        return evaluatePeriod(context.tenantId(), context.payRun().getPeriod());
    }

    public Optional<PayRunCheck> evaluatePeriod(UUID tenantId, YearMonth period) {
        LocalDate start = period.atDay(1);
        LocalDate end = period.atEndOfMonth();

        List<EmployeeResponse> leavers = employeeService.listEmployedBetween(start, end).stream()
                .filter(e -> e.status() == EmploymentStatus.TERMINATED
                        && e.terminationDate() != null
                        && !e.terminationDate().isBefore(start)
                        && !e.terminationDate().isAfter(end))
                .toList();
        if (leavers.isEmpty()) {
            return Optional.empty();
        }

        List<UUID> leaverIds = leavers.stream().map(EmployeeResponse::id).toList();
        Set<UUID> settledIds =
                settlementRepository
                        .findByTenantIdAndEmployeeIdInAndStatusNot(tenantId, leaverIds, SettlementStatus.CANCELLED)
                        .stream()
                        .filter(s -> ACTIVE_STATUSES.contains(s.getStatus()))
                        .map(FnfSettlement::getEmployeeId)
                        .collect(Collectors.toSet());

        List<EmployeeResponse> missing =
                leavers.stream().filter(e -> !settledIds.contains(e.id())).toList();
        if (missing.isEmpty()) {
            return Optional.empty();
        }

        List<PayRunCheckItem> items = new ArrayList<>();
        for (EmployeeResponse emp : missing) {
            if (items.size() >= PayRunCheck.MAX_ITEMS) {
                break;
            }
            String first = emp.firstName() != null ? emp.firstName().trim() : "";
            String last = emp.lastName() != null ? emp.lastName().trim() : "";
            items.add(new PayRunCheckItem(
                    emp.employeeNumber() != null ? emp.employeeNumber() : "",
                    (first + " " + last).trim(),
                    "Left " + emp.terminationDate()));
        }
        return Optional.of(
                new PayRunCheck(CODE, PayRunCheck.BEFORE_COMPUTE, missing.size(), null, PayRunCheck.cap(items), LINK));
    }
}
