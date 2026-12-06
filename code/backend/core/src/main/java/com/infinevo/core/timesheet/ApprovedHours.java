package com.infinevo.core.timesheet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/**
 * Approved hours of one person in a period (W-125.8 §2 row 2). Hours are scale 2, as the timesheet column
 * {@code numeric(4,2)} stores them.
 *
 * @param totalHours hours on approved lines in the period
 * @param daysWorked distinct dates with any approved hours
 * @param byProject approved hours per project; they add up to {@code totalHours}
 * @param pendingHours hours on lines still {@code SUBMITTED} (waiting for approval), for a warning only
 */
public record ApprovedHours(
        BigDecimal totalHours, int daysWorked, List<ProjectHours> byProject, BigDecimal pendingHours) {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);

    public ApprovedHours {
        totalHours = totalHours == null ? ZERO : totalHours.setScale(2, RoundingMode.HALF_UP);
        pendingHours = pendingHours == null ? ZERO : pendingHours.setScale(2, RoundingMode.HALF_UP);
        byProject = byProject == null ? List.of() : List.copyOf(byProject);
    }

    /** Zero hours, no projects. */
    public static ApprovedHours empty() {
        return new ApprovedHours(ZERO, 0, List.of(), ZERO);
    }

    /** Approved hours on one project; a deleted project keeps its name. */
    public record ProjectHours(UUID projectId, String projectName, BigDecimal hours) {}
}
