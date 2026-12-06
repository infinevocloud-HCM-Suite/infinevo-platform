package com.infinevo.hrms.timesheet;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.timesheet.ApprovedHours;
import com.infinevo.core.timesheet.ApprovedHours.ProjectHours;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import com.infinevo.hrms.project.AssignmentRequest;
import com.infinevo.hrms.project.HrmsProjectTestSchema;
import com.infinevo.hrms.project.HrmsTestApp;
import com.infinevo.hrms.timesheet.TimesheetRequest.ProjectLine;
import com.infinevo.hrms.timesheet.TimesheetRequest.TaskLine;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * W-125.8 §8, {@code ApprovedTimesheetHoursIT}: core's {@link ApprovedTimesheetHours} port answered by hrms, against
 * real Postgres as {@code app_user} (RLS on).
 *
 * <p>Employee A, period October 2026:
 *
 * <table>
 *   <caption>Seeded weeks</caption>
 *   <tr><th>Week</th><th>Project P</th><th>Project Q</th></tr>
 *   <tr><td>09-28 (straddles)</td><td>APPROVED: 09-29 8h (outside), 10-01 4h + 2h (two tasks), 10-02 4.5h</td>
 *       <td>—</td></tr>
 *   <tr><td>10-05</td><td>SUBMITTED: 10-05 7h</td><td>APPROVED: 10-05 2h, 10-06 3.25h</td></tr>
 *   <tr><td>10-12</td><td>APPROVED: 10-12 8h</td><td>APPROVED: 10-12 1.5h</td></tr>
 *   <tr><td>10-19, timesheet CANCELLED</td><td>APPROVED: 10-20 8h</td><td>—</td></tr>
 *   <tr><td>10-26 (straddles)</td><td>DRAFT: 10-26 8h</td><td>REJECTED: 10-27 4h, 11-01 5h</td></tr>
 * </table>
 *
 * <p>Approved: P 6 + 4.5 + 8 = 18.50, Q 2 + 3.25 + 1.5 = 6.75, total 25.25 on 5 distinct dates; pending 7.00.
 */
class ApprovedTimesheetHoursIT extends TimesheetItSupport {

    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);
    private static final LocalDate W_0928 = LocalDate.of(2026, 9, 28);
    private static final LocalDate W_1005 = LocalDate.of(2026, 10, 5);
    private static final LocalDate W_1012 = LocalDate.of(2026, 10, 12);
    private static final LocalDate W_1019 = LocalDate.of(2026, 10, 19);
    private static final LocalDate W_1026 = LocalDate.of(2026, 10, 26);

    @Autowired
    private ApprovedTimesheetHours port;

    private UUID tenantB;
    private UUID empInB;

    @BeforeEach
    void seedWeeks() throws SQLException {
        inTenant();
        try {
            assignments.assign(projectQ, new AssignmentRequest(empA, LocalDate.of(2026, 1, 1)));

            UUID t0928 = timesheets
                    .create(new TimesheetRequest(
                            W_0928,
                            List.of(new ProjectLine(
                                    projectP,
                                    List.of(
                                            new TaskLine(
                                                    taskP1,
                                                    List.of(
                                                            day(W_0928.plusDays(1), "8"),
                                                            day(OCT_1, "4"),
                                                            day(OCT_1.plusDays(1), "4.5"))),
                                            new TaskLine(taskP2, List.of(day(OCT_1, "2"))))))))
                    .id();
            line(t0928, projectP, "APPROVED");
            sheet(t0928, "APPROVED");

            UUID t1005 = timesheets
                    .create(new TimesheetRequest(
                            W_1005,
                            List.of(
                                    new ProjectLine(projectP, List.of(new TaskLine(taskP1, List.of(day(W_1005, "7"))))),
                                    new ProjectLine(
                                            projectQ,
                                            List.of(new TaskLine(
                                                    taskQ1,
                                                    List.of(day(W_1005, "2"), day(W_1005.plusDays(1), "3.25"))))))))
                    .id();
            line(t1005, projectP, "SUBMITTED");
            line(t1005, projectQ, "APPROVED");
            sheet(t1005, "SUBMITTED");

            UUID t1012 = timesheets
                    .create(new TimesheetRequest(
                            W_1012,
                            List.of(
                                    new ProjectLine(projectP, List.of(new TaskLine(taskP1, List.of(day(W_1012, "8"))))),
                                    new ProjectLine(
                                            projectQ, List.of(new TaskLine(taskQ1, List.of(day(W_1012, "1.5"))))))))
                    .id();
            line(t1012, projectP, "APPROVED");
            line(t1012, projectQ, "APPROVED");
            sheet(t1012, "APPROVED");

            UUID t1019 = timesheets
                    .create(request(W_1019, projectP, taskP1, day(W_1019.plusDays(1), "8")))
                    .id();
            line(t1019, projectP, "APPROVED");
            sheet(t1019, "CANCELLED");

            UUID t1026 = timesheets
                    .create(new TimesheetRequest(
                            W_1026,
                            List.of(
                                    new ProjectLine(projectP, List.of(new TaskLine(taskP1, List.of(day(W_1026, "8"))))),
                                    new ProjectLine(
                                            projectQ,
                                            List.of(new TaskLine(
                                                    taskQ1,
                                                    List.of(
                                                            day(W_1026.plusDays(1), "4"),
                                                            day(W_1026.plusDays(6), "5"))))))))
                    .id();
            line(t1026, projectQ, "REJECTED");
            sheet(t1026, "REJECTED");
        } finally {
            TenantContext.clear();
        }
        seedTenantB();
    }

    /** Tenant B: its own employee with approved hours on the same October dates, which A must never see. */
    private void seedTenantB() throws SQLException {
        tenantB = HrmsProjectTestSchema.insertTenant("Approved hours B " + UUID.randomUUID());
        HrmsTestApp.ENTITLED.put(tenantB, Set.of(PlatformModule.HRMS));
        empInB = HrmsProjectTestSchema.insertEmployee(tenantB, "EMP-HB-" + UUID.randomUUID());
        UUID tenantA = tenant;
        UUID currentA = empA;
        tenant = tenantB;
        TenantContext.set(tenantB);
        try {
            UUID managerB = HrmsProjectTestSchema.insertEmployee(tenantB, "MGR-HB-" + UUID.randomUUID());
            UUID savedManager = managerEmp;
            managerEmp = managerB;
            UUID projectB = project("Project B " + UUID.randomUUID());
            managerEmp = savedManager;
            UUID taskB = task(projectB, "Task B");
            assignments.assign(projectB, new AssignmentRequest(empInB, LocalDate.of(2026, 1, 1)));
            actAs(empInB);
            UUID sheetB = timesheets
                    .create(request(W_1005, projectB, taskB, day(W_1005, "9"), day(W_1005.plusDays(1), "9")))
                    .id();
            line(sheetB, projectB, "APPROVED");
            sheet(sheetB, "APPROVED");
        } finally {
            TenantContext.clear();
            tenant = tenantA;
            actAs(currentA);
        }
    }

    @AfterEach
    void cleanTenantB() {
        HrmsTestApp.ENTITLED.remove(tenantB);
    }

    private static void line(UUID timesheet, UUID project, String status) throws SQLException {
        HrmsProjectTestSchema.update(
                "UPDATE hrms.timesheet_project_entry SET status = ? WHERE timesheet_id = ? AND project_id = ?",
                status,
                timesheet,
                project);
    }

    private static void sheet(UUID timesheet, String status) throws SQLException {
        HrmsProjectTestSchema.update("UPDATE hrms.timesheet SET status = ? WHERE id = ?", status, timesheet);
    }

    /** Asks the port with {@code bound} as the request's tenant, as a payroll call would run. */
    private ApprovedHours ask(UUID bound, UUID tenantId, UUID employee, LocalDate from, LocalDate to) {
        TenantContext.set(bound);
        try {
            return port.approvedHours(tenantId, employee, from, to);
        } finally {
            TenantContext.clear();
        }
    }

    private ApprovedHours october() {
        return ask(tenant, tenant, empA, OCT_1, OCT_31);
    }

    @Test
    @DisplayName("The port is answered by hrms")
    void theBeanIsHrms() {
        assertThat(port).isInstanceOf(HrmsApprovedTimesheetHours.class);
    }

    @Test
    @DisplayName("Approved lines count; submitted, rejected, draft and cancelled-sheet lines do not; total is 25.25")
    void onlyApprovedLinesCount() {
        ApprovedHours answer = october();

        assertThat(answer.totalHours()).isEqualByComparingTo("25.25");
        assertThat(answer.totalHours().scale()).isEqualTo(2);
    }

    @Test
    @DisplayName("A SUBMITTED line's hours are only in pendingHours")
    void submittedIsPendingOnly() {
        ApprovedHours answer = october();

        assertThat(answer.pendingHours()).isEqualByComparingTo("7.00");
        assertThat(answer.byProject())
                .filteredOn(p -> p.projectId().equals(projectP))
                .singleElement()
                .extracting(ProjectHours::hours)
                .satisfies(h -> assertThat(h).isEqualByComparingTo("18.50"));
    }

    @Test
    @DisplayName("A week across a month end counts only the dates inside the period")
    void straddlingWeekCountsOnlyDatesInside() {
        assertThat(ask(tenant, tenant, empA, W_0928, LocalDate.of(2026, 9, 30)).totalHours())
                .as("September side of the 09-28 week")
                .isEqualByComparingTo("8.00");
        assertThat(ask(tenant, tenant, empA, OCT_1, LocalDate.of(2026, 10, 4)).totalHours())
                .as("October side of the 09-28 week")
                .isEqualByComparingTo("10.50");
        assertThat(ask(tenant, tenant, empA, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))
                        .totalHours())
                .as("the rejected Q line's 11-01 hours")
                .isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("daysWorked counts distinct dates, not rows: two tasks on 10-01 and two projects on 10-12 are one day")
    void daysWorkedCountsDistinctDates() {
        assertThat(october().daysWorked()).isEqualTo(5);
        assertThat(ask(tenant, tenant, empA, W_1012, W_1012).daysWorked()).isEqualTo(1);
    }

    @Test
    @DisplayName("By-project hours carry the project name, are ordered by name, and add up to the total")
    void byProjectAddsUpToTotal() throws SQLException {
        HrmsProjectTestSchema.update("UPDATE hrms.project SET name = 'Alpha' WHERE id = ?", projectQ);
        HrmsProjectTestSchema.update("UPDATE hrms.project SET name = 'Beta' WHERE id = ?", projectP);

        ApprovedHours answer = october();

        assertThat(answer.byProject())
                .extracting(ProjectHours::projectId, ProjectHours::projectName)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(projectQ, "Alpha"),
                        org.assertj.core.groups.Tuple.tuple(projectP, "Beta"));
        assertThat(answer.byProject().get(0).hours()).isEqualByComparingTo("6.75");
        assertThat(answer.byProject().stream().map(ProjectHours::hours).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(answer.totalHours());
    }

    @Test
    @DisplayName("A deleted project keeps its name on approved hours")
    void deletedProjectKeepsItsName() throws SQLException {
        HrmsProjectTestSchema.update("UPDATE hrms.project SET name = 'Gone', is_deleted = true WHERE id = ?", projectQ);

        assertThat(october().byProject())
                .filteredOn(p -> p.projectId().equals(projectQ))
                .singleElement()
                .extracting(ProjectHours::projectName)
                .isEqualTo("Gone");
    }

    @Test
    @DisplayName("An employee with no timesheets, or a period with none, gets the empty answer")
    void nothingGivesEmpty() {
        assertThat(ask(tenant, tenant, empB, OCT_1, OCT_31)).isEqualTo(ApprovedHours.empty());
        assertThat(ask(tenant, tenant, empA, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30)))
                .isEqualTo(ApprovedHours.empty());
    }

    @Test
    @DisplayName("Another tenant's hours are never seen: not by the tenantId filter, not through RLS")
    void anotherTenantIsNeverSeen() {
        ApprovedHours ownB = ask(tenantB, tenantB, empInB, OCT_1, OCT_31);
        assertThat(ownB.totalHours()).as("B sees its own").isEqualByComparingTo("18.00");

        assertThat(october().totalHours())
                .as("A's answer holds none of B's hours")
                .isEqualByComparingTo("25.25");
        assertThat(ask(tenant, tenant, empInB, OCT_1, OCT_31))
                .as("A asking for B's employee, tenantId filter")
                .isEqualTo(ApprovedHours.empty());
        assertThat(ask(tenantB, tenant, empA, OCT_1, OCT_31))
                .as("bound to B, asking for A's rows: RLS hides them")
                .isEqualTo(ApprovedHours.empty());
        assertThat(ask(tenant, tenantB, empInB, OCT_1, OCT_31))
                .as("bound to A, asking for B's rows: RLS hides them")
                .isEqualTo(ApprovedHours.empty());
    }
}
