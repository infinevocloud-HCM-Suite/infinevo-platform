package com.infinevo.hrms.timesheet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.timesheet.ApprovedHours;
import com.infinevo.hrms.project.ProjectRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.8 §8, {@code HrmsApprovedTimesheetHoursTest}: bad input and no timesheets give the empty answer. */
class HrmsApprovedTimesheetHoursTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final LocalDate FROM = LocalDate.of(2026, 10, 1);
    private static final LocalDate TO = LocalDate.of(2026, 10, 31);

    private final TimesheetDayEntryRepository dayEntries = mock(TimesheetDayEntryRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final HrmsApprovedTimesheetHours port = new HrmsApprovedTimesheetHours(dayEntries, projects);

    @Test
    @DisplayName("Any null argument gives the empty answer, without touching the database")
    void nullArgumentsGiveEmpty() {
        assertThat(port.approvedHours(null, EMPLOYEE, FROM, TO)).isEqualTo(ApprovedHours.empty());
        assertThat(port.approvedHours(TENANT, null, FROM, TO)).isEqualTo(ApprovedHours.empty());
        assertThat(port.approvedHours(TENANT, EMPLOYEE, null, TO)).isEqualTo(ApprovedHours.empty());
        assertThat(port.approvedHours(TENANT, EMPLOYEE, FROM, null)).isEqualTo(ApprovedHours.empty());
        verifyNoInteractions(dayEntries, projects);
    }

    @Test
    @DisplayName("From after to gives the empty answer, without touching the database")
    void fromAfterToGivesEmpty() {
        assertThat(port.approvedHours(TENANT, EMPLOYEE, TO, FROM)).isEqualTo(ApprovedHours.empty());
        verifyNoInteractions(dayEntries, projects);
    }

    @Test
    @DisplayName("An employee with no timesheets gets zero hours at scale 2, no projects, no days")
    void noTimesheetsGiveEmpty() {
        when(dayEntries.sumByDateAndProject(TENANT, EMPLOYEE, FROM, TO, TimesheetStatus.APPROVED))
                .thenReturn(List.of());
        when(dayEntries.sumHours(TENANT, EMPLOYEE, FROM, TO, TimesheetStatus.SUBMITTED))
                .thenReturn(null);

        ApprovedHours answer = port.approvedHours(TENANT, EMPLOYEE, FROM, TO);

        assertThat(answer).isEqualTo(ApprovedHours.empty());
        assertThat(answer.totalHours()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(answer.totalHours().scale()).isEqualTo(2);
        assertThat(answer.daysWorked()).isZero();
        assertThat(answer.byProject()).isEmpty();
        assertThat(answer.pendingHours()).isEqualByComparingTo(BigDecimal.ZERO);
        verifyNoInteractions(projects);
    }

    @Test
    @DisplayName("A single day on one project is summed and named; a project not found keeps a null name")
    void oneRowIsSummed() {
        UUID project = UUID.randomUUID();
        TimesheetDayEntryRepository.DayProjectHours row = mock(TimesheetDayEntryRepository.DayProjectHours.class);
        when(row.getWorkDate()).thenReturn(FROM);
        when(row.getProjectId()).thenReturn(project);
        when(row.getHours()).thenReturn(new BigDecimal("7.50"));
        when(dayEntries.sumByDateAndProject(TENANT, EMPLOYEE, FROM, TO, TimesheetStatus.APPROVED))
                .thenReturn(List.of(row));
        when(projects.findAllByTenantIdAndIdIn(any(), any())).thenReturn(List.of());

        ApprovedHours answer = port.approvedHours(TENANT, EMPLOYEE, FROM, TO);

        assertThat(answer.totalHours()).isEqualByComparingTo("7.50");
        assertThat(answer.daysWorked()).isEqualTo(1);
        assertThat(answer.byProject()).singleElement().satisfies(p -> {
            assertThat(p.projectId()).isEqualTo(project);
            assertThat(p.projectName()).isNull();
            assertThat(p.hours()).isEqualByComparingTo("7.50");
        });
        assertThat(answer.pendingHours()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("approvedHoursByDate sums hours per workDate for APPROVED lines (W-130)")
    void approvedHoursByDateSumsPerDate() {
        UUID project1 = UUID.randomUUID();
        UUID project2 = UUID.randomUUID();
        TimesheetDayEntryRepository.DayProjectHours r1 = mock(TimesheetDayEntryRepository.DayProjectHours.class);
        when(r1.getWorkDate()).thenReturn(FROM);
        when(r1.getProjectId()).thenReturn(project1);
        when(r1.getHours()).thenReturn(new BigDecimal("4.50"));

        TimesheetDayEntryRepository.DayProjectHours r2 = mock(TimesheetDayEntryRepository.DayProjectHours.class);
        when(r2.getWorkDate()).thenReturn(FROM);
        when(r2.getProjectId()).thenReturn(project2);
        when(r2.getHours()).thenReturn(new BigDecimal("4.00"));

        when(dayEntries.sumByDateAndProject(TENANT, EMPLOYEE, FROM, TO, TimesheetStatus.APPROVED))
                .thenReturn(List.of(r1, r2));

        var byDate = port.approvedHoursByDate(TENANT, EMPLOYEE, FROM, TO);
        assertThat(byDate).containsEntry(FROM, new BigDecimal("8.50"));
    }

    @Test
    @DisplayName("pendingDates returns workDates for SUBMITTED lines awaiting approval (W-130)")
    void pendingDatesReturnsSubmittedDates() {
        TimesheetDayEntryRepository.DayProjectHours s1 = mock(TimesheetDayEntryRepository.DayProjectHours.class);
        when(s1.getWorkDate()).thenReturn(FROM);
        when(dayEntries.sumByDateAndProject(TENANT, EMPLOYEE, FROM, TO, TimesheetStatus.SUBMITTED))
                .thenReturn(List.of(s1));

        var pending = port.pendingDates(TENANT, EMPLOYEE, FROM, TO);
        assertThat(pending).containsExactly(FROM);
    }
}
