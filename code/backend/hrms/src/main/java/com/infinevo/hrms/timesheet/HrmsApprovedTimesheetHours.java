package com.infinevo.hrms.timesheet;

import com.infinevo.core.timesheet.ApprovedHours;
import com.infinevo.core.timesheet.ApprovedHours.ProjectHours;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import com.infinevo.hrms.project.Project;
import com.infinevo.hrms.project.ProjectRepository;
import com.infinevo.hrms.timesheet.TimesheetDayEntryRepository.DayProjectHours;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * HRMS's answer to core's {@link ApprovedTimesheetHours} port (W-125.8), as {@code HrmsExitFacts} answers
 * {@code ExitFacts}: the approved hours payroll bills a consultant from (W-125.9).
 *
 * <p>Counted: day entries dated inside the period, on a project line that is {@code APPROVED}, on a timesheet that is
 * not {@code CANCELLED}. An approved line cannot be edited again (only a draft week can, and only a rejected line can be
 * resubmitted), so a bill made from these hours stays true.
 */
@Component
@Transactional(readOnly = true)
public class HrmsApprovedTimesheetHours implements ApprovedTimesheetHours {

    private final TimesheetDayEntryRepository dayEntries;
    private final ProjectRepository projects;

    public HrmsApprovedTimesheetHours(TimesheetDayEntryRepository dayEntries, ProjectRepository projects) {
        this.dayEntries = Objects.requireNonNull(dayEntries, "dayEntries must not be null");
        this.projects = Objects.requireNonNull(projects, "projects must not be null");
    }

    @Override
    public ApprovedHours approvedHours(UUID tenantId, UUID employeeId, LocalDate from, LocalDate to) {
        if (tenantId == null || employeeId == null || from == null || to == null || from.isAfter(to)) {
            return ApprovedHours.empty();
        }
        List<DayProjectHours> rows =
                dayEntries.sumByDateAndProject(tenantId, employeeId, from, to, TimesheetStatus.APPROVED);
        BigDecimal pending = dayEntries.sumHours(tenantId, employeeId, from, to, TimesheetStatus.SUBMITTED);
        if (rows.isEmpty() && pending == null) {
            return ApprovedHours.empty();
        }

        BigDecimal total = BigDecimal.ZERO;
        Set<LocalDate> dates = new HashSet<>();
        Map<UUID, BigDecimal> perProject = new LinkedHashMap<>();
        for (DayProjectHours row : rows) {
            BigDecimal hours = row.getHours() == null ? BigDecimal.ZERO : row.getHours();
            if (hours.signum() > 0) {
                dates.add(row.getWorkDate());
            }
            total = total.add(hours);
            perProject.merge(row.getProjectId(), hours, BigDecimal::add);
        }
        return new ApprovedHours(total, dates.size(), byProject(tenantId, perProject), pending);
    }

    @Override
    public Map<LocalDate, BigDecimal> approvedHoursByDate(
            UUID tenantId, UUID employeeId, LocalDate from, LocalDate to) {
        if (tenantId == null || employeeId == null || from == null || to == null || from.isAfter(to)) {
            return Map.of();
        }
        List<DayProjectHours> rows =
                dayEntries.sumByDateAndProject(tenantId, employeeId, from, to, TimesheetStatus.APPROVED);
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<LocalDate, BigDecimal> byDate = new LinkedHashMap<>();
        for (DayProjectHours row : rows) {
            if (row.getWorkDate() == null) {
                continue;
            }
            BigDecimal hours = row.getHours() == null ? BigDecimal.ZERO : row.getHours();
            byDate.merge(row.getWorkDate(), hours, BigDecimal::add);
        }
        return byDate;
    }

    @Override
    public Set<LocalDate> pendingDates(UUID tenantId, UUID employeeId, LocalDate from, LocalDate to) {
        if (tenantId == null || employeeId == null || from == null || to == null || from.isAfter(to)) {
            return Set.of();
        }
        List<DayProjectHours> rows =
                dayEntries.sumByDateAndProject(tenantId, employeeId, from, to, TimesheetStatus.SUBMITTED);
        if (rows.isEmpty()) {
            return Set.of();
        }
        Set<LocalDate> dates = new HashSet<>();
        for (DayProjectHours row : rows) {
            if (row.getWorkDate() != null) {
                dates.add(row.getWorkDate());
            }
        }
        return dates;
    }

    /** Hours per project with its name, by name; a deleted project keeps its name. */
    private List<ProjectHours> byProject(UUID tenantId, Map<UUID, BigDecimal> perProject) {
        if (perProject.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> names = projects.findAllByTenantIdAndIdIn(tenantId, perProject.keySet()).stream()
                .collect(Collectors.toMap(Project::getId, Project::getName, (a, b) -> a));
        return perProject.entrySet().stream()
                .map(e -> new ProjectHours(e.getKey(), names.get(e.getKey()), e.getValue()))
                .sorted(Comparator.comparing(ProjectHours::projectName, Comparator.nullsLast(String::compareTo))
                        .thenComparing(p -> p.projectId().toString()))
                .toList();
    }
}
