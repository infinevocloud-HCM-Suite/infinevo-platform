package com.infinevo.core.leave;

import com.infinevo.core.attendance.Attendance;
import com.infinevo.core.attendance.AttendanceRepository;
import com.infinevo.core.holiday.HolidayQueryService;
import com.infinevo.core.holiday.HolidayResponse;
import com.infinevo.core.lop.WorkingWeekSource;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Evaluates per-date worked-day credits (capped at 1.0) and neutral weekend/holiday dates for EL streak accrual
 * (W-130).
 */
@Service
@Transactional(readOnly = true)
public class AccrualWorkedDaysService {

    static final BigDecimal ONE_DAY = BigDecimal.ONE;
    static final BigDecimal HALF_DAY = new BigDecimal("0.5");

    private static final Set<DayOfWeek> DEFAULT_WORKING_DAYS =
            EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);

    private final AttendanceRepository attendanceRepository;
    private final ApprovedTimesheetHours approvedTimesheetHours;
    private final HolidayQueryService holidayQueryService;
    private final LeaveRequestRepository leaveRequestRepository;
    private final LeaveTypeRepository leaveTypeRepository;
    private final LeaveMonthlyLopRepository leaveMonthlyLopRepository;
    private final WorkingWeekSource workingWeekSource;

    @Autowired
    public AccrualWorkedDaysService(
            @Autowired(required = false) AttendanceRepository attendanceRepository,
            @Autowired(required = false) ApprovedTimesheetHours approvedTimesheetHours,
            @Autowired(required = false) HolidayQueryService holidayQueryService,
            @Autowired(required = false) LeaveRequestRepository leaveRequestRepository,
            @Autowired(required = false) LeaveTypeRepository leaveTypeRepository,
            @Autowired(required = false) LeaveMonthlyLopRepository leaveMonthlyLopRepository,
            @Autowired(required = false) WorkingWeekSource workingWeekSource) {
        this.attendanceRepository = attendanceRepository;
        this.approvedTimesheetHours = approvedTimesheetHours;
        this.holidayQueryService = holidayQueryService;
        this.leaveRequestRepository = leaveRequestRepository;
        this.leaveTypeRepository = leaveTypeRepository;
        this.leaveMonthlyLopRepository = leaveMonthlyLopRepository;
        this.workingWeekSource = workingWeekSource;
    }

    public AccrualWorkedDaysService(
            AttendanceRepository attendanceRepository,
            ApprovedTimesheetHours approvedTimesheetHours,
            HolidayQueryService holidayQueryService,
            LeaveRequestRepository leaveRequestRepository,
            LeaveTypeRepository leaveTypeRepository) {
        this(
                attendanceRepository,
                approvedTimesheetHours,
                holidayQueryService,
                leaveRequestRepository,
                leaveTypeRepository,
                null,
                null);
    }

    public record WorkedDaysEvaluation(Map<LocalDate, BigDecimal> workedByDate, Set<LocalDate> neutralDates) {}

    public WorkedDaysEvaluation evaluate(
            UUID tenantId, UUID employeeId, UUID workLocationId, LeavePolicy policy, LocalDate from, LocalDate to) {
        if (tenantId == null
                || employeeId == null
                || policy == null
                || from == null
                || to == null
                || from.isAfter(to)) {
            return new WorkedDaysEvaluation(Map.of(), Set.of());
        }

        Set<LocalDate> nonWorkingDates = resolveWeekendsAndHolidays(tenantId, employeeId, workLocationId, from, to);
        Map<LocalDate, BigDecimal> workedByDate =
                evaluateSource(tenantId, employeeId, policy, from, to, nonWorkingDates);

        // Enforce per-date 1.0 cap on raw source values
        workedByDate.replaceAll((date, val) -> capAtOne(val));

        Set<LocalDate> neutralDates = new HashSet<>();
        if (policy.isAccrualCountHolidaysWeekends()) {
            for (LocalDate d : nonWorkingDates) {
                workedByDate.merge(d, ONE_DAY, (existing, one) -> existing.compareTo(one) >= 0 ? existing : one);
            }
        } else {
            neutralDates.addAll(nonWorkingDates);
        }

        return new WorkedDaysEvaluation(workedByDate, neutralDates);
    }

    private Map<LocalDate, BigDecimal> evaluateSource(
            UUID tenantId,
            UUID employeeId,
            LeavePolicy policy,
            LocalDate from,
            LocalDate to,
            Set<LocalDate> nonWorkingDates) {
        WorkedDaysSource source = policy.getWorkedDaysSource();
        if (source == null) {
            return new HashMap<>();
        }
        return switch (source) {
            case ATTENDANCE -> evaluateAttendance(tenantId, employeeId, from, to);
            case TIMESHEET -> evaluateTimesheet(tenantId, employeeId, policy, from, to);
            case LEAVE_CALENDAR -> evaluateLeaveCalendar(tenantId, employeeId, from, to, nonWorkingDates);
        };
    }

    private Map<LocalDate, BigDecimal> evaluateAttendance(
            UUID tenantId, UUID employeeId, LocalDate from, LocalDate to) {
        Map<LocalDate, BigDecimal> result = new HashMap<>();
        if (attendanceRepository == null) {
            return result;
        }
        List<Attendance> records =
                attendanceRepository.findByTenantIdAndEmployeeIdAndDateRangeAsc(tenantId, employeeId, from, to);
        for (Attendance a : records) {
            if (a.getAttendanceDate() == null || a.getStatus() == null) {
                continue;
            }
            BigDecimal credit =
                    switch (a.getStatus()) {
                        case PRESENT -> ONE_DAY;
                        case HALF_DAY -> HALF_DAY;
                        case ABSENT -> BigDecimal.ZERO;
                    };
            result.merge(a.getAttendanceDate(), credit, BigDecimal::max);
        }
        return result;
    }

    private Map<LocalDate, BigDecimal> evaluateTimesheet(
            UUID tenantId, UUID employeeId, LeavePolicy policy, LocalDate from, LocalDate to) {
        Map<LocalDate, BigDecimal> result = new HashMap<>();
        if (approvedTimesheetHours == null) {
            return result;
        }
        BigDecimal fullHours = policy.getTimesheetFullDayHours();
        BigDecimal halfHours = policy.getTimesheetHalfDayHours();
        if (fullHours == null || halfHours == null) {
            return result;
        }
        Map<LocalDate, BigDecimal> hoursByDate =
                approvedTimesheetHours.approvedHoursByDate(tenantId, employeeId, from, to);
        for (Map.Entry<LocalDate, BigDecimal> entry : hoursByDate.entrySet()) {
            BigDecimal hrs = entry.getValue() != null ? entry.getValue() : BigDecimal.ZERO;
            BigDecimal credit;
            if (hrs.compareTo(fullHours) >= 0) {
                credit = ONE_DAY;
            } else if (hrs.compareTo(halfHours) >= 0) {
                credit = HALF_DAY;
            } else {
                credit = BigDecimal.ZERO;
            }
            result.put(entry.getKey(), credit);
        }
        return result;
    }

    private Map<LocalDate, BigDecimal> evaluateLeaveCalendar(
            UUID tenantId, UUID employeeId, LocalDate from, LocalDate to, Set<LocalDate> nonWorkingDates) {
        Map<LocalDate, BigDecimal> result = new HashMap<>();
        LocalDate cursor = from;
        while (!cursor.isAfter(to)) {
            if (!nonWorkingDates.contains(cursor)) {
                result.put(cursor, ONE_DAY);
            }
            cursor = cursor.plusDays(1);
        }

        if (leaveRequestRepository == null || leaveTypeRepository == null) {
            return result;
        }

        List<LeaveRequest> approvedLeaves = leaveRequestRepository.findOverlapping(
                tenantId, employeeId, from, to, List.of(LeaveRequestStatus.APPROVED), null);
        if (approvedLeaves.isEmpty()) {
            return result;
        }

        Set<UUID> unpaidLeaveTypeIds = new HashSet<>();
        for (LeaveType lt : leaveTypeRepository.findByTenantIdOrderByCodeAsc(tenantId)) {
            if (!lt.isPaid()) {
                unpaidLeaveTypeIds.add(lt.getId());
            }
        }
        if (unpaidLeaveTypeIds.isEmpty() && leaveMonthlyLopRepository == null) {
            return result;
        }

        for (LeaveRequest req : approvedLeaves) {
            boolean unpaidType = unpaidLeaveTypeIds.contains(req.getLeaveTypeId());
            if (unpaidType) {
                LocalDate reqStart = req.getFromDate().isBefore(from) ? from : req.getFromDate();
                LocalDate reqEnd = req.getToDate().isAfter(to) ? to : req.getToDate();
                BigDecimal deduction = req.isHalfDay() ? HALF_DAY : ONE_DAY;
                LocalDate d = reqStart;
                while (!d.isAfter(reqEnd)) {
                    deductWorked(result, d, deduction);
                    d = d.plusDays(1);
                }
            } else if (leaveMonthlyLopRepository != null && req.getId() != null) {
                // Paid leave that exceeded balance (MARK_AS_LOP): deduct trailing LOP days from working days.
                BigDecimal netLopDays = netLopDaysForRequest(tenantId, req.getId());
                if (netLopDays.compareTo(BigDecimal.ZERO) > 0) {
                    deductTrailingLopDays(result, req, from, to, netLopDays);
                }
            }
        }
        return result;
    }

    private BigDecimal netLopDaysForRequest(UUID tenantId, UUID leaveRequestId) {
        List<LeaveMonthlyLop> rows =
                leaveMonthlyLopRepository.findByTenantIdAndLeaveRequestId(tenantId, leaveRequestId);
        BigDecimal total = BigDecimal.ZERO;
        if (rows != null) {
            for (LeaveMonthlyLop row : rows) {
                if (row.getLopDays() != null) {
                    total = total.add(row.getLopDays());
                }
            }
        }
        return total;
    }

    private void deductTrailingLopDays(
            Map<LocalDate, BigDecimal> result, LeaveRequest req, LocalDate from, LocalDate to, BigDecimal netLopDays) {
        BigDecimal remainingLop = netLopDays;
        LocalDate d = req.getToDate();
        while (!d.isBefore(req.getFromDate()) && remainingLop.compareTo(BigDecimal.ZERO) > 0) {
            if (!d.isBefore(from) && !d.isAfter(to) && result.containsKey(d)) {
                BigDecimal current = result.get(d);
                if (current.compareTo(BigDecimal.ZERO) > 0) {
                    BigDecimal deduction = remainingLop.compareTo(current) >= 0 ? current : remainingLop;
                    deductWorked(result, d, deduction);
                    remainingLop = remainingLop.subtract(deduction);
                }
            }
            d = d.minusDays(1);
        }
    }

    private static void deductWorked(Map<LocalDate, BigDecimal> result, LocalDate date, BigDecimal deduction) {
        if (result.containsKey(date)) {
            BigDecimal remaining = result.get(date).subtract(deduction);
            result.put(date, remaining.compareTo(BigDecimal.ZERO) > 0 ? remaining : BigDecimal.ZERO);
        }
    }

    private Set<LocalDate> resolveWeekendsAndHolidays(
            UUID tenantId, UUID employeeId, UUID workLocationId, LocalDate from, LocalDate to) {
        Set<DayOfWeek> workingDays =
                workingWeekSource != null ? workingWeekSource.weekdaysFor(tenantId, employeeId) : null;
        if (workingDays == null || workingDays.isEmpty()) {
            workingDays = DEFAULT_WORKING_DAYS;
        }
        Set<LocalDate> dates = new HashSet<>();
        LocalDate cursor = from;
        while (!cursor.isAfter(to)) {
            if (!workingDays.contains(cursor.getDayOfWeek())) {
                dates.add(cursor);
            }
            cursor = cursor.plusDays(1);
        }
        if (holidayQueryService != null) {
            List<HolidayResponse> holidays = holidayQueryService.holidaysBetween(workLocationId, from, to);
            for (HolidayResponse h : holidays) {
                if (h.restricted() || h.from() == null) {
                    continue;
                }
                LocalDate hStart = h.from().isBefore(from) ? from : h.from();
                LocalDate hEnd = h.to() != null ? (h.to().isAfter(to) ? to : h.to()) : hStart;
                LocalDate d = hStart;
                while (!d.isAfter(hEnd)) {
                    dates.add(d);
                    d = d.plusDays(1);
                }
            }
        }
        return dates;
    }

    private static BigDecimal capAtOne(BigDecimal value) {
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        return value.compareTo(ONE_DAY) > 0 ? ONE_DAY : value;
    }
}
