package com.infinevo.hrms.timesheet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads {@code hrms.timesheet_day_entry} (W-42.1). Day entries are reached through their task entry; this exists so
 * that the table has a repository like its siblings, and so that tests can count what a delete leaves behind.
 *
 * <p>The two sums below answer core's {@code ApprovedTimesheetHours} port (W-125.8). Each filters {@code tenantId} on
 * the root and on every join (DEBT-022), as {@code DashboardQueryRepository.weeks} does.
 */
@Transactional(readOnly = true)
public interface TimesheetDayEntryRepository extends JpaRepository<TimesheetDayEntry, UUID> {

    long countByTenantId(UUID tenantId);

    /**
     * The employee's hours between {@code from} and {@code to} inclusive on project lines in {@code lineStatus}, on
     * timesheets that are not cancelled, summed by work date and project. By date, not by week: a Monday-to-Sunday week
     * can straddle two months.
     */
    @Query(
            """
        SELECT d.workDate AS workDate, pe.projectId AS projectId, SUM(d.hours) AS hours
        FROM TimesheetDayEntry d
        JOIN d.taskEntry te
        JOIN te.projectEntry pe
        JOIN pe.timesheet t
        WHERE d.tenantId = :tenantId
          AND te.tenantId = :tenantId
          AND pe.tenantId = :tenantId
          AND t.tenantId = :tenantId
          AND t.employeeId = :employeeId
          AND t.status <> com.infinevo.hrms.timesheet.TimesheetStatus.CANCELLED
          AND pe.status = :lineStatus
          AND d.workDate BETWEEN :from AND :to
        GROUP BY d.workDate, pe.projectId
    """)
    List<DayProjectHours> sumByDateAndProject(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("lineStatus") TimesheetStatus lineStatus);

    /**
     * The employee's total hours between {@code from} and {@code to} inclusive on project lines in {@code lineStatus},
     * on timesheets that are not cancelled; {@code null} when there are none.
     */
    @Query(
            """
        SELECT SUM(d.hours)
        FROM TimesheetDayEntry d
        JOIN d.taskEntry te
        JOIN te.projectEntry pe
        JOIN pe.timesheet t
        WHERE d.tenantId = :tenantId
          AND te.tenantId = :tenantId
          AND pe.tenantId = :tenantId
          AND t.tenantId = :tenantId
          AND t.employeeId = :employeeId
          AND t.status <> com.infinevo.hrms.timesheet.TimesheetStatus.CANCELLED
          AND pe.status = :lineStatus
          AND d.workDate BETWEEN :from AND :to
    """)
    BigDecimal sumHours(
            @Param("tenantId") UUID tenantId,
            @Param("employeeId") UUID employeeId,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("lineStatus") TimesheetStatus lineStatus);

    /** One row of {@link #sumByDateAndProject}: hours on one date for one project. */
    interface DayProjectHours {

        LocalDate getWorkDate();

        UUID getProjectId();

        BigDecimal getHours();
    }
}
