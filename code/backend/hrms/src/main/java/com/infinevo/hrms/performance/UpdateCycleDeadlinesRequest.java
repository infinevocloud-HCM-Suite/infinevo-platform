package com.infinevo.hrms.performance;

import java.time.LocalDate;

/** New deadlines for a DRAFT or ACTIVE cycle (W-106.1 §4); both required, the self-review one not after the other. */
public record UpdateCycleDeadlinesRequest(LocalDate selfReviewDeadline, LocalDate managerReviewDeadline) {}
