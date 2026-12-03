package com.infinevo.hrms.performance;

import java.time.LocalDate;

/**
 * Creates a cycle in DRAFT (W-106.1 §4). Every field is required; the self-review deadline is not after the manager
 * review deadline. There is no rating scale: it is fixed at 1-5. Checked by the service, so a bad body is a 400 with
 * field errors.
 */
public record CreateCycleRequest(
        String name,
        LocalDate periodStart,
        LocalDate periodEnd,
        LocalDate selfReviewDeadline,
        LocalDate managerReviewDeadline) {}
