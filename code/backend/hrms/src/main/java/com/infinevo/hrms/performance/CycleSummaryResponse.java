package com.infinevo.hrms.performance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A cycle's progress for HR (W-106.1 §4): how many reviews, how many rated, how many wait on whom, how many have no
 * manager and are not rated yet, and the average manager rating of the rated ones (null when none is rated).
 */
public record CycleSummaryResponse(
        UUID cycleId,
        String cycleName,
        PerformanceCycleStatus status,
        LocalDate selfReviewDeadline,
        LocalDate managerReviewDeadline,
        long totalReviews,
        long completedReviews,
        long pendingSelfReviews,
        long pendingManagerReviews,
        long unassignedReviews,
        int completionPercent,
        BigDecimal averageRating) {}
