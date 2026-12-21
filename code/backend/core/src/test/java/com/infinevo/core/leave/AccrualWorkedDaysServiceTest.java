package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.attendance.Attendance;
import com.infinevo.core.attendance.AttendanceRepository;
import com.infinevo.core.attendance.AttendanceStatus;
import com.infinevo.core.holiday.HolidayQueryService;
import com.infinevo.core.holiday.HolidayResponse;
import com.infinevo.core.leave.AccrualWorkedDaysService.WorkedDaysEvaluation;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link AccrualWorkedDaysService} (W-130). */
class AccrualWorkedDaysServiceTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final UUID LOCATION = UUID.randomUUID();

    private final AttendanceRepository attendanceRepo = mock(AttendanceRepository.class);
    private final ApprovedTimesheetHours timesheetHours = mock(ApprovedTimesheetHours.class);
    private final HolidayQueryService holidayService = mock(HolidayQueryService.class);
    private final LeaveRequestRepository leaveRequestRepo = mock(LeaveRequestRepository.class);
    private final LeaveTypeRepository leaveTypeRepo = mock(LeaveTypeRepository.class);

    private final AccrualWorkedDaysService service = new AccrualWorkedDaysService(
            attendanceRepo, timesheetHours, holidayService, leaveRequestRepo, leaveTypeRepo);

    @Test
    @DisplayName("ATTENDANCE: PRESENT=1.0, HALF_DAY=0.5, ABSENT=0; weekends neutral when OFF")
    void attendanceEvaluation() {
        LocalDate mon = LocalDate.of(2027, 1, 4);
        LocalDate tue = LocalDate.of(2027, 1, 5);
        LocalDate wed = LocalDate.of(2027, 1, 6);
        LocalDate sat = LocalDate.of(2027, 1, 9);

        Attendance a1 = mock(Attendance.class);
        when(a1.getAttendanceDate()).thenReturn(mon);
        when(a1.getStatus()).thenReturn(AttendanceStatus.PRESENT);

        Attendance a2 = mock(Attendance.class);
        when(a2.getAttendanceDate()).thenReturn(tue);
        when(a2.getStatus()).thenReturn(AttendanceStatus.HALF_DAY);

        Attendance a3 = mock(Attendance.class);
        when(a3.getAttendanceDate()).thenReturn(wed);
        when(a3.getStatus()).thenReturn(AttendanceStatus.ABSENT);

        when(attendanceRepo.findByTenantIdAndEmployeeIdAndDateRangeAsc(TENANT, EMPLOYEE, mon, sat))
                .thenReturn(List.of(a1, a2, a3));
        when(holidayService.holidaysBetween(LOCATION, mon, sat)).thenReturn(List.of());

        LeavePolicy policy = new LeavePolicy();
        policy.setWorkedDaysSource(WorkedDaysSource.ATTENDANCE);
        policy.setAccrualCountHolidaysWeekends(false);

        WorkedDaysEvaluation eval = service.evaluate(TENANT, EMPLOYEE, LOCATION, policy, mon, sat);

        assertThat(eval.workedByDate().get(mon)).isEqualByComparingTo("1");
        assertThat(eval.workedByDate().get(tue)).isEqualByComparingTo("0.5");
        assertThat(eval.workedByDate().get(wed)).isEqualByComparingTo("0");
        assertThat(eval.neutralDates()).contains(sat);
    }

    @Test
    @DisplayName("TIMESHEET: 18h single-day cap=1.0, half-day=0.5, short=0; holidays ON merges at 1.0")
    void timesheetAndHolidaysOn() {
        LocalDate mon = LocalDate.of(2027, 1, 4);
        LocalDate tue = LocalDate.of(2027, 1, 5);
        LocalDate wed = LocalDate.of(2027, 1, 6);
        LocalDate thuHoliday = LocalDate.of(2027, 1, 7);

        when(timesheetHours.approvedHoursByDate(TENANT, EMPLOYEE, mon, thuHoliday))
                .thenReturn(Map.of(
                        mon, new BigDecimal("18.00"),
                        tue, new BigDecimal("4.50"),
                        wed, new BigDecimal("2.00"),
                        thuHoliday, new BigDecimal("8.00")));
        when(holidayService.holidaysBetween(LOCATION, mon, thuHoliday))
                .thenReturn(List.of(new HolidayResponse(
                        UUID.randomUUID(), UUID.randomUUID(), "Holiday", thuHoliday, thuHoliday, false, null)));

        LeavePolicy policy = new LeavePolicy();
        policy.setWorkedDaysSource(WorkedDaysSource.TIMESHEET);
        policy.setTimesheetFullDayHours(new BigDecimal("8.00"));
        policy.setTimesheetHalfDayHours(new BigDecimal("4.00"));
        policy.setAccrualCountHolidaysWeekends(true);

        WorkedDaysEvaluation eval = service.evaluate(TENANT, EMPLOYEE, LOCATION, policy, mon, thuHoliday);

        assertThat(eval.workedByDate().get(mon)).isEqualByComparingTo("1");
        assertThat(eval.workedByDate().get(tue)).isEqualByComparingTo("0.5");
        assertThat(eval.workedByDate().get(wed)).isEqualByComparingTo("0");
        assertThat(eval.workedByDate().get(thuHoliday)).isEqualByComparingTo("1");
        assertThat(eval.neutralDates()).isEmpty();
    }

    @Test
    @DisplayName("LEAVE_CALENDAR: weekdays start at 1.0 and subtract approved unpaid LOP")
    void leaveCalendarMinusLop() {
        LocalDate mon = LocalDate.of(2027, 1, 4);
        LocalDate tue = LocalDate.of(2027, 1, 5);
        LocalDate wed = LocalDate.of(2027, 1, 6);

        UUID lopTypeId = UUID.randomUUID();
        LeaveType lopType = new LeaveType();
        lopType.setId(lopTypeId);
        lopType.setPaid(false);

        LeaveRequest lopReq = mock(LeaveRequest.class);
        when(lopReq.getLeaveTypeId()).thenReturn(lopTypeId);
        when(lopReq.getFromDate()).thenReturn(tue);
        when(lopReq.getToDate()).thenReturn(tue);
        when(lopReq.isHalfDay()).thenReturn(true);

        when(holidayService.holidaysBetween(LOCATION, mon, wed)).thenReturn(List.of());
        when(leaveTypeRepo.findByTenantIdOrderByCodeAsc(TENANT)).thenReturn(List.of(lopType));
        when(leaveRequestRepo.findOverlapping(eq(TENANT), eq(EMPLOYEE), eq(mon), eq(wed), any(), eq(null)))
                .thenReturn(List.of(lopReq));

        LeavePolicy policy = new LeavePolicy();
        policy.setWorkedDaysSource(WorkedDaysSource.LEAVE_CALENDAR);
        policy.setAccrualCountHolidaysWeekends(false);

        WorkedDaysEvaluation eval = service.evaluate(TENANT, EMPLOYEE, LOCATION, policy, mon, wed);

        assertThat(eval.workedByDate().get(mon)).isEqualByComparingTo("1");
        assertThat(eval.workedByDate().get(tue)).isEqualByComparingTo("0.5");
        assertThat(eval.workedByDate().get(wed)).isEqualByComparingTo("1");
    }
}
