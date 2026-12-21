package com.infinevo.core.leave;

import com.infinevo.core.attendance.OpenAttendanceSession;
import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.leave.AccrualWorkedDaysService.WorkedDaysEvaluation;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production implementation of {@link LeaveAccrualService} (W-16.2).
 */
@Service
@Transactional
public class LeaveAccrualServiceImpl implements LeaveAccrualService {

    private static final LocalDate STREAK_EFFECTIVE_START = LocalDate.of(2027, 1, 1);
    private static final int YEAR_END_CATCHUP_DAYS = 7;

    private final LeaveAllocationRepository leaveAllocationRepository;
    private final LeavePolicyRepository leavePolicyRepository;
    private final EmployeeRepository employeeRepository;
    private final AccrualWorkedDaysService accrualWorkedDaysService;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovedTimesheetHours approvedTimesheetHours;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private OpenAttendanceSession openAttendanceSession;

    @org.springframework.beans.factory.annotation.Autowired
    public LeaveAccrualServiceImpl(
            LeaveAllocationRepository leaveAllocationRepository,
            LeavePolicyRepository leavePolicyRepository,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
                    EmployeeRepository employeeRepository,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
                    AccrualWorkedDaysService accrualWorkedDaysService) {
        this(
                leaveAllocationRepository,
                leavePolicyRepository,
                employeeRepository,
                accrualWorkedDaysService,
                Clock.systemUTC());
    }

    public LeaveAccrualServiceImpl(
            LeaveAllocationRepository leaveAllocationRepository,
            LeavePolicyRepository leavePolicyRepository,
            EmployeeRepository employeeRepository,
            AccrualWorkedDaysService accrualWorkedDaysService,
            Clock clock) {
        this.leaveAllocationRepository =
                Objects.requireNonNull(leaveAllocationRepository, "leaveAllocationRepository must not be null");
        this.leavePolicyRepository =
                Objects.requireNonNull(leavePolicyRepository, "leavePolicyRepository must not be null");
        this.employeeRepository = employeeRepository;
        this.accrualWorkedDaysService = accrualWorkedDaysService;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public LeaveAccrualServiceImpl(
            LeaveAllocationRepository leaveAllocationRepository,
            LeavePolicyRepository leavePolicyRepository,
            EmployeeRepository employeeRepository) {
        this(leaveAllocationRepository, leavePolicyRepository, employeeRepository, null, Clock.systemUTC());
    }

    public LeaveAccrualServiceImpl(
            LeaveAllocationRepository leaveAllocationRepository, LeavePolicyRepository leavePolicyRepository) {
        this(leaveAllocationRepository, leavePolicyRepository, null, null, Clock.systemUTC());
    }

    @Override
    public int accrueAll(UUID tenantId, LocalDate asOf) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        LocalDate evalDate = asOf != null ? asOf : LocalDate.now(clock);

        List<LeaveAllocation> allocations = new ArrayList<>(
                leaveAllocationRepository.findByTenantIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                        tenantId, evalDate, evalDate));

        List<LeaveAllocation> yearEndPending = leaveAllocationRepository.findPendingYearEndStreakAllocations(
                tenantId, evalDate, evalDate.minusDays(YEAR_END_CATCHUP_DAYS));
        if (yearEndPending != null && !yearEndPending.isEmpty()) {
            allocations.addAll(yearEndPending);
        }

        int count = 0;
        for (LeaveAllocation allocation : allocations) {
            if (accrueAllocation(tenantId, allocation, evalDate)) {
                count++;
            }
        }
        return count;
    }

    @Override
    public boolean accrueAllocation(UUID tenantId, LeaveAllocation allocation, LocalDate asOf) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(allocation, "allocation must not be null");
        Objects.requireNonNull(asOf, "asOf must not be null");

        LeavePolicy policy =
                leavePolicyRepository.findById(allocation.getPolicyId()).orElse(null);
        if (policy == null || !Boolean.TRUE.equals(policy.getAccrualEnabled())) {
            return false;
        }

        AccrualFrequency freq = policy.getAccrualFrequency();
        if (freq == null) {
            return false;
        }

        boolean isStreakPolicy = freq == AccrualFrequency.MONTHLY
                && policy.getMinDaysWorkedForAccrual() != null
                && !allocation.getYearStartDate().isBefore(STREAK_EFFECTIVE_START)
                && accrualWorkedDaysService != null;

        if (isStreakPolicy) {
            boolean yearEndPending = asOf.isAfter(allocation.getYearEndDate())
                    && (allocation.getStreakEvaluatedUntil() == null
                            || allocation.getStreakEvaluatedUntil().isBefore(allocation.getYearEndDate()));
            if (asOf.isBefore(allocation.getYearStartDate())
                    || (asOf.isAfter(allocation.getYearEndDate()) && !yearEndPending)) {
                return false;
            }
            return accrueByWorkedDaysStreak(tenantId, allocation, policy, asOf);
        }

        // Verify allocation dates cover asOf for standard monthly / yearly accrual
        if (asOf.isBefore(allocation.getYearStartDate()) || asOf.isAfter(allocation.getYearEndDate())) {
            return false;
        }

        LocalDate lastAccrued = allocation.getLastAccruedOn();

        if (freq == AccrualFrequency.MONTHLY) {
            LocalDate joinDate = null;
            LocalDate terminationDate = null;
            if (employeeRepository != null && allocation.getEmployeeId() != null) {
                Employee emp = employeeRepository
                        .findByIdAndTenantIdAndDeletedFalse(allocation.getEmployeeId(), tenantId)
                        .orElse(null);
                if (emp != null) {
                    joinDate = emp.getDateOfJoining();
                    terminationDate = emp.getTerminationDate();
                }
            }

            YearMonth targetMonth = YearMonth.from(asOf);
            if (terminationDate != null && YearMonth.from(terminationDate).isBefore(targetMonth)) {
                targetMonth = YearMonth.from(terminationDate);
            }

            YearMonth startMonth;
            if (lastAccrued == null) {
                startMonth = YearMonth.from(allocation.getYearStartDate());
                if (joinDate != null && YearMonth.from(joinDate).isAfter(startMonth)) {
                    startMonth = YearMonth.from(joinDate);
                }
            } else {
                startMonth = YearMonth.from(lastAccrued).plusMonths(1);
            }

            if (startMonth.isAfter(targetMonth)) {
                return false; // Already accrued up to current month or not yet eligible
            }

            BigDecimal units = policy.getAccrualUnits();
            if (units == null || units.compareTo(BigDecimal.ZERO) <= 0) {
                return false;
            }

            BigDecimal totalAccrual = BigDecimal.ZERO;
            YearMonth cur = startMonth;
            while (!cur.isAfter(targetMonth)) {
                BigDecimal monthUnits = units;
                if (Boolean.TRUE.equals(policy.getProRateEnabled())
                        && joinDate != null
                        && cur.equals(YearMonth.from(joinDate))) {
                    int totalDays = joinDate.lengthOfMonth();
                    int activeDays = totalDays - joinDate.getDayOfMonth() + 1;
                    if (activeDays < totalDays) {
                        BigDecimal factor = BigDecimal.valueOf(activeDays)
                                .divide(BigDecimal.valueOf(totalDays), 4, RoundingMode.HALF_UP);
                        monthUnits = units.multiply(factor).setScale(2, RoundingMode.HALF_UP);
                    }
                }
                totalAccrual = totalAccrual.add(monthUnits);
                cur = cur.plusMonths(1);
            }

            BigDecimal current = allocation.getAccruedDays() != null ? allocation.getAccruedDays() : BigDecimal.ZERO;
            allocation.setAccruedDays(current.add(totalAccrual));
            allocation.setLastAccruedOn(asOf);
            leaveAllocationRepository.save(allocation);
            return true;
        } else if (freq == AccrualFrequency.YEARLY) {
            if (lastAccrued != null
                    && !lastAccrued.isBefore(allocation.getYearStartDate())
                    && !lastAccrued.isAfter(allocation.getYearEndDate())) {
                return false; // Idempotent: already accrued for this allocation year
            }
            BigDecimal baseUnits = policy.getAccrualUnits() != null ? policy.getAccrualUnits() : policy.getAnnualDays();
            if (baseUnits == null || baseUnits.compareTo(BigDecimal.ZERO) <= 0) {
                return false;
            }
            BigDecimal factor = allocation.getProRateFactor() != null ? allocation.getProRateFactor() : BigDecimal.ONE;
            BigDecimal units = baseUnits.multiply(factor).setScale(2, RoundingMode.HALF_UP);

            BigDecimal current = allocation.getAccruedDays() != null ? allocation.getAccruedDays() : BigDecimal.ZERO;
            allocation.setAccruedDays(current.add(units));
            allocation.setLastAccruedOn(asOf);
            leaveAllocationRepository.save(allocation);
            return true;
        }

        return false;
    }

    private boolean accrueByWorkedDaysStreak(
            UUID tenantId, LeaveAllocation allocation, LeavePolicy policy, LocalDate asOf) {
        BigDecimal units = policy.getAccrualUnits();
        if (units == null || units.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        LocalDate joinDate = null;
        LocalDate terminationDate = null;
        UUID workLocationId = null;
        if (employeeRepository != null && allocation.getEmployeeId() != null) {
            Employee emp = employeeRepository
                    .findByIdAndTenantIdAndDeletedFalse(allocation.getEmployeeId(), tenantId)
                    .orElse(null);
            if (emp != null) {
                joinDate = emp.getDateOfJoining();
                terminationDate = emp.getTerminationDate();
                workLocationId =
                        emp.getWorkLocation() != null ? emp.getWorkLocation().getId() : null;
            }
        }

        LocalDate evalStart = allocation.getYearStartDate();
        if (joinDate != null && joinDate.isAfter(evalStart)) {
            evalStart = joinDate;
        }
        if (allocation.getStreakEvaluatedUntil() != null) {
            LocalDate nextDay = allocation.getStreakEvaluatedUntil().plusDays(1);
            if (nextDay.isAfter(evalStart)) {
                evalStart = nextDay;
            }
        } else {
            // Mid-year policy switch: do not re-count months already accrued under the prior policy.
            if (allocation.getLastAccruedOn() != null) {
                LocalDate afterLastAccrued = allocation.getLastAccruedOn().plusDays(1);
                if (afterLastAccrued.isAfter(evalStart)) {
                    evalStart = afterLastAccrued;
                }
            }
            if (policy.getEffectiveFrom() != null && policy.getEffectiveFrom().isAfter(evalStart)) {
                evalStart = policy.getEffectiveFrom();
            }
        }

        // Never evaluate today (01:00 UTC job runs before today's attendance/timesheets exist) or future dates.
        LocalDate maxCompletedDate = LocalDate.now(clock).minusDays(1);
        LocalDate evalEnd = asOf.isAfter(allocation.getYearEndDate()) ? allocation.getYearEndDate() : asOf;
        if (maxCompletedDate.isBefore(evalEnd)) {
            evalEnd = maxCompletedDate;
        }
        if (terminationDate != null && terminationDate.isBefore(evalEnd)) {
            evalEnd = terminationDate;
        }

        // Fix #7: Hold cursor before any SUBMITTED (pending approval) timesheet dates so late approval never resets
        // streaks.
        if (policy.getWorkedDaysSource() == WorkedDaysSource.TIMESHEET
                && approvedTimesheetHours != null
                && !evalStart.isAfter(evalEnd)) {
            Set<LocalDate> pending =
                    approvedTimesheetHours.pendingDates(tenantId, allocation.getEmployeeId(), evalStart, evalEnd);
            if (pending != null && !pending.isEmpty()) {
                LocalDate earliestPending =
                        pending.stream().min(LocalDate::compareTo).orElse(null);
                if (earliestPending != null && !earliestPending.isAfter(evalEnd)) {
                    evalEnd = earliestPending.minusDays(1);
                }
            }
        }

        // Fix #8: Hold cursor before any open (unclosed) night-shift attendance session so clock-out after 01:00 UTC is
        // not missed.
        if (policy.getWorkedDaysSource() == WorkedDaysSource.ATTENDANCE
                && openAttendanceSession != null
                && !evalStart.isAfter(evalEnd)) {
            LocalDate openDate = openAttendanceSession
                    .openAttendanceDate(tenantId, allocation.getEmployeeId())
                    .orElse(null);
            if (openDate != null && !openDate.isAfter(evalEnd)) {
                evalEnd = openDate.minusDays(1);
            }
        }

        if (evalStart.isAfter(evalEnd)) {
            return false;
        }

        WorkedDaysEvaluation eval = accrualWorkedDaysService.evaluate(
                tenantId, allocation.getEmployeeId(), workLocationId, policy, evalStart, evalEnd);

        BigDecimal target = BigDecimal.valueOf(policy.getMinDaysWorkedForAccrual());
        BigDecimal streak = allocation.getStreakDays() != null ? allocation.getStreakDays() : BigDecimal.ZERO;
        BigDecimal accrued = allocation.getAccruedDays() != null ? allocation.getAccruedDays() : BigDecimal.ZERO;
        boolean credited = false;

        LocalDate date = evalStart;
        while (!date.isAfter(evalEnd)) {
            BigDecimal worked = eval.workedByDate().getOrDefault(date, BigDecimal.ZERO);
            if (worked.compareTo(BigDecimal.ZERO) > 0) {
                streak = streak.add(worked);
                if (streak.compareTo(target) >= 0) {
                    accrued = accrued.add(units);
                    credited = true;
                    streak = BigDecimal.ZERO;
                }
            } else if (!eval.neutralDates().contains(date)) {
                streak = BigDecimal.ZERO;
            }
            date = date.plusDays(1);
        }

        allocation.setStreakDays(streak);
        allocation.setStreakEvaluatedUntil(evalEnd);
        if (credited) {
            allocation.setAccruedDays(accrued);
            allocation.setLastAccruedOn(evalEnd);
        }
        leaveAllocationRepository.save(allocation);
        return true;
    }

    void setApprovedTimesheetHours(ApprovedTimesheetHours approvedTimesheetHours) {
        this.approvedTimesheetHours = approvedTimesheetHours;
    }

    void setOpenAttendanceSession(OpenAttendanceSession openAttendanceSession) {
        this.openAttendanceSession = openAttendanceSession;
    }
}
