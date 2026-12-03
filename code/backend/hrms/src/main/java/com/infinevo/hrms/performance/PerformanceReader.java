package com.infinevo.hrms.performance;

import java.util.List;
import java.util.UUID;

/**
 * The reads the AI helper may use (W-106.1 AI part): cycles and their progress for HR, the caller's own reviews and
 * the caller's team reviews. Each applies the same rules as the screens' endpoints.
 */
public interface PerformanceReader {

    List<PerformanceCycleResponse> listCycles();

    CycleSummaryResponse getCycleSummary(UUID cycleId);

    List<PerformanceReviewResponse> getMyReviews();

    List<PerformanceReviewResponse> getTeamReviews();
}
