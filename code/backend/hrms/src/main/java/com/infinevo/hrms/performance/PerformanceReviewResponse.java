package com.infinevo.hrms.performance;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One review as a screen shows it (W-106.1 §2). The employee's own copy carries the manager's rating and comments only
 * once the review is {@code COMPLETED}. {@code canSelfReview} and {@code canRate} say whether the caller may act on it
 * now (state, cycle open, deadline not passed, and who they are), so a screen offers only what the server will accept.
 */
public record PerformanceReviewResponse(
        UUID id,
        UUID cycleId,
        String cycleName,
        PerformanceCycleStatus cycleStatus,
        LocalDate selfReviewDeadline,
        LocalDate managerReviewDeadline,
        UUID employeeId,
        String employeeName,
        String employeeNumber,
        UUID managerId,
        String managerName,
        Integer selfRating,
        String selfComments,
        Instant selfSubmittedAt,
        Integer managerRating,
        String managerComments,
        Instant managerSubmittedAt,
        PerformanceReviewStatus status,
        boolean canSelfReview,
        boolean canRate) {}
