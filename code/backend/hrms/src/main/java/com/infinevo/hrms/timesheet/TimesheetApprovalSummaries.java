package com.infinevo.hrms.timesheet;

import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalSummaryProvider;
import com.infinevo.hrms.project.Project;
import com.infinevo.hrms.project.ProjectRepository;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Titles a {@code TIMESHEET} approval in the inbox by its project and week, e.g. "Project Alpha · week of 30 Nov 2026".
 * The approval's subject is one project line; without this the inbox showed the project's id. A deleted project keeps
 * its name.
 */
@Component
public class TimesheetApprovalSummaries implements ApprovalSummaryProvider {

    private static final DateTimeFormatter WEEK = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final TimesheetProjectEntryRepository entryRepository;
    private final ProjectRepository projectRepository;

    public TimesheetApprovalSummaries(
            TimesheetProjectEntryRepository entryRepository, ProjectRepository projectRepository) {
        this.entryRepository = Objects.requireNonNull(entryRepository, "entryRepository must not be null");
        this.projectRepository = Objects.requireNonNull(projectRepository, "projectRepository must not be null");
    }

    @Override
    public ApprovalFlowType flowType() {
        return ApprovalFlowType.TIMESHEET;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> summaries(UUID tenantId, Collection<UUID> subjectIds) {
        if (subjectIds == null || subjectIds.isEmpty()) {
            return Map.of();
        }
        List<TimesheetProjectEntry> entries = entryRepository.findAllByTenantIdAndIdIn(tenantId, subjectIds);
        Map<UUID, String> projectNames = new HashMap<>();
        List<UUID> projectIds = entries.stream()
                .map(TimesheetProjectEntry::getProjectId)
                .distinct()
                .toList();
        if (!projectIds.isEmpty()) {
            for (Project p : projectRepository.findAllByTenantIdAndIdIn(tenantId, projectIds)) {
                projectNames.put(p.getId(), p.getName());
            }
        }
        Map<UUID, String> out = new HashMap<>();
        for (TimesheetProjectEntry entry : entries) {
            out.put(entry.getId(), title(projectNames.get(entry.getProjectId()), entry.getTimesheet()));
        }
        return out;
    }

    static String title(String projectName, Timesheet sheet) {
        String project = projectName != null && !projectName.isBlank() ? projectName : "Timesheet";
        if (sheet == null || sheet.getWeekStartDate() == null) {
            return project;
        }
        return project + " · week of " + WEEK.format(sheet.getWeekStartDate());
    }
}
