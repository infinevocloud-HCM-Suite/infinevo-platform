package com.infinevo.payroll.payrun;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.employee.detail.EmployeeBankService;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.SalaryNotFoundException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * W-29.1 §3. Salary first, then bank: an employee with neither is {@code NO_SALARY}. The personal
 * section test of the legacy filter ({@code EmployeePayRunServiceImpl.java:190}) is not ported —
 * nothing in the pay calculation reads it.
 *
 * <p>Deliberately not {@code @Transactional}: {@code versionInForce} signals "no salary" by throwing,
 * and a throw through a participating transaction would mark the caller's transaction
 * rollback-only. Each seam call runs in its own read-only transaction instead.
 */
@Service
public class PayRunInclusionServiceImpl implements PayRunInclusionService {

    private final EmployeeSalaryService salaryService;
    private final EmployeeBankService bankService;
    /** W-90.3: zero beans is the normal case until the settlement module provides one. */
    private final ObjectProvider<SalaryHold> salaryHolds;

    /** No {@link SalaryHold}: nobody's salary is held. */
    public PayRunInclusionServiceImpl(EmployeeSalaryService salaryService, EmployeeBankService bankService) {
        this(salaryService, bankService, null);
    }

    @Autowired
    public PayRunInclusionServiceImpl(
            EmployeeSalaryService salaryService,
            EmployeeBankService bankService,
            ObjectProvider<SalaryHold> salaryHolds) {
        this.salaryService = Objects.requireNonNull(salaryService, "salaryService must not be null");
        this.bankService = Objects.requireNonNull(bankService, "bankService must not be null");
        this.salaryHolds = salaryHolds;
    }

    /** W-90: zero beans is the normal case in a unit test; the settlement module provides one. */
    private List<SettledExit> settledExits = List.of();

    @Autowired(required = false)
    void setSettledExits(List<SettledExit> settledExits) {
        this.settledExits = settledExits == null ? List.of() : List.copyOf(settledExits);
    }

    @Override
    public List<InclusionDecision> decide(
            UUID tenantId,
            YearMonth period,
            List<EmployeeResponse> employees,
            LocalDate periodStart,
            LocalDate periodEnd) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        Objects.requireNonNull(employees, "employees must not be null");
        List<InclusionDecision> decisions = new ArrayList<>(employees.size());
        // W-90: one read for the run, not one per employee.
        Map<UUID, LocalDate> settled = settledBefore(tenantId, periodStart);
        for (EmployeeResponse employee : employees) {
            if (!isConsidered(employee, periodStart, periodEnd)) {
                continue;
            }
            // W-90: the final settlement is approved or paid and the last working day is behind us. Someone
            // who joined again after that day is not the leaver any more.
            LocalDate settledLastDay = settled.get(employee.id());
            if (settledLastDay != null && !employee.dateOfJoining().isAfter(settledLastDay)) {
                decisions.add(InclusionDecision.skipped(employee.id(), SkipReason.SETTLED));
                continue;
            }
            // W-90.3: a held salary is the settlement's to pay, whatever else is missing.
            if (isHeld(tenantId, employee.id(), period)) {
                decisions.add(InclusionDecision.skipped(employee.id(), SkipReason.HELD_FOR_SETTLEMENT));
                continue;
            }
            decisions.add(decideOne(tenantId, employee.id(), periodEnd));
        }
        return decisions;
    }

    @Override
    public InclusionDecision decideReleased(UUID tenantId, UUID employeeId, LocalDate periodEnd) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(periodEnd, "periodEnd must not be null");
        return decideOne(tenantId, employeeId, periodEnd);
    }

    @Override
    public Map<UUID, LocalDate> settledBefore(UUID tenantId, LocalDate periodStart) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(periodStart, "periodStart must not be null");
        Map<UUID, LocalDate> settled = new HashMap<>();
        for (SettledExit exits : settledExits) {
            Map<UUID, LocalDate> found = exits.lastWorkingDays(tenantId, periodStart.minusDays(1));
            if (found != null) {
                settled.putAll(found);
            }
        }
        return settled;
    }

    @Override
    public boolean isHeld(UUID tenantId, UUID employeeId, YearMonth period) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(employeeId, "employeeId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        return salaryHolds != null
                && salaryHolds.orderedStream().anyMatch(hold -> hold.isHeld(tenantId, employeeId, period));
    }

    @Override
    public OffCycleInclusion forSettlement(
            UUID tenantId, EmployeeResponse employee, LocalDate lastWorkingDay, boolean includesSalary) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(employee, "employee must not be null");
        Objects.requireNonNull(lastWorkingDay, "lastWorkingDay must not be null");
        if (employee.dateOfJoining() == null || employee.dateOfJoining().isAfter(lastWorkingDay)) {
            throw new EmployeeNotInRunException(
                    "Not employed on the last working day " + lastWorkingDay + ", so no settlement run is possible",
                    List.of(employee.id()));
        }
        UUID salaryVersionId;
        try {
            salaryVersionId = salaryService
                    .versionInForce(tenantId, employee.id(), lastWorkingDay)
                    .id();
        } catch (SalaryNotFoundException e) {
            if (includesSalary) {
                return OffCycleInclusion.skipped(employee.id(), SkipReason.NO_SALARY);
            }
            salaryVersionId = null;
        }
        if (bankService.find(employee.id()).isEmpty()) {
            return OffCycleInclusion.skipped(employee.id(), SkipReason.NO_BANK_DETAILS);
        }
        return OffCycleInclusion.included(employee.id(), salaryVersionId);
    }

    @Override
    public List<OffCycleInclusion> forNamed(
            UUID tenantId, List<EmployeeResponse> employees, LocalDate periodStart, LocalDate periodEnd) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(employees, "employees must not be null");
        List<UUID> outside = employees.stream()
                .filter(employee -> !isConsidered(employee, periodStart, periodEnd))
                .map(EmployeeResponse::id)
                .toList();
        if (!outside.isEmpty()) {
            throw new EmployeeNotInRunException(
                    "Not employed between " + periodStart + " and " + periodEnd + ", so not payable on this run",
                    outside);
        }
        List<OffCycleInclusion> inclusions = new ArrayList<>(employees.size());
        for (EmployeeResponse employee : employees) {
            if (bankService.find(employee.id()).isEmpty()) {
                inclusions.add(OffCycleInclusion.skipped(employee.id(), SkipReason.NO_BANK_DETAILS));
                continue;
            }
            UUID salaryVersionId;
            try {
                salaryVersionId = salaryService
                        .versionInForce(tenantId, employee.id(), periodEnd)
                        .id();
            } catch (SalaryNotFoundException e) {
                salaryVersionId = null;
            }
            inclusions.add(OffCycleInclusion.included(employee.id(), salaryVersionId));
        }
        return inclusions;
    }

    private InclusionDecision decideOne(UUID tenantId, UUID employeeId, LocalDate periodEnd) {
        UUID salaryVersionId;
        try {
            salaryVersionId = salaryService
                    .versionInForce(tenantId, employeeId, periodEnd)
                    .id();
        } catch (SalaryNotFoundException e) {
            return InclusionDecision.skipped(employeeId, SkipReason.NO_SALARY);
        }
        if (bankService.find(employeeId).isEmpty()) {
            return InclusionDecision.skipped(employeeId, SkipReason.NO_BANK_DETAILS);
        }
        return InclusionDecision.included(employeeId, salaryVersionId);
    }

    /**
     * Employed on any day of the period: joined on or before its end, and either {@code ACTIVE} or
     * {@code TERMINATED} on or after its start. {@code SUSPENDED} is out. The same rule as
     * {@code EmployeeRepository.findEmployedBetween}, held here too so the decision never depends on
     * the caller having filtered.
     */
    static boolean isConsidered(EmployeeResponse employee, LocalDate periodStart, LocalDate periodEnd) {
        Objects.requireNonNull(employee, "employee must not be null");
        Objects.requireNonNull(periodStart, "periodStart must not be null");
        Objects.requireNonNull(periodEnd, "periodEnd must not be null");
        if (employee.dateOfJoining() == null || employee.dateOfJoining().isAfter(periodEnd)) {
            return false;
        }
        if (employee.status() == EmploymentStatus.ACTIVE) {
            return true;
        }
        return employee.status() == EmploymentStatus.TERMINATED
                && employee.terminationDate() != null
                && !employee.terminationDate().isBefore(periodStart);
    }
}
