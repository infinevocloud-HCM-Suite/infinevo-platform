package com.infinevo.hrms.performance;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A review cycle as the HR screen shows it (W-106.1 §4). */
public record PerformanceCycleResponse(
        UUID id,
        String name,
        LocalDate periodStart,
        LocalDate periodEnd,
        LocalDate selfReviewDeadline,
        LocalDate managerReviewDeadline,
        PerformanceCycleStatus status,
        Instant activatedAt,
        Instant closedAt,
        Instant createdAt,
        Instant updatedAt) {

    public static PerformanceCycleResponse from(PerformanceCycle cycle) {
        return new PerformanceCycleResponse(
                cycle.getId(),
                cycle.getName(),
                cycle.getPeriodStart(),
                cycle.getPeriodEnd(),
                cycle.getSelfReviewDeadline(),
                cycle.getManagerReviewDeadline(),
                cycle.getStatus(),
                cycle.getActivatedAt(),
                cycle.getClosedAt(),
                cycle.getCreatedAt(),
                cycle.getUpdatedAt());
    }
}
