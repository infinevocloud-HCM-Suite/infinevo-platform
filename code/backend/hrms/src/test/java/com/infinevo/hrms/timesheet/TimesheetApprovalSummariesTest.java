package com.infinevo.hrms.timesheet;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The inbox title of a timesheet approval: project name and week, never the project's id. */
class TimesheetApprovalSummariesTest {

    private final Timesheet sheet =
            new Timesheet(UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 11, 30), "test");

    @Test
    @DisplayName("names the project and the week it starts")
    void projectAndWeek() {
        assertThat(TimesheetApprovalSummaries.title("Project Alpha", sheet))
                .isEqualTo("Project Alpha · week of 30 Nov 2026");
    }

    @Test
    @DisplayName("a project with no name read says Timesheet, still with the week")
    void noProjectName() {
        assertThat(TimesheetApprovalSummaries.title(null, sheet)).isEqualTo("Timesheet · week of 30 Nov 2026");
    }
}
