package com.infinevo.hrms.performance;

import java.util.List;
import java.util.UUID;

/** Review cycles, self-reviews and manager ratings (W-106.1). Every rule of the spec's section 2 is enforced here. */
public interface PerformanceReviewService extends PerformanceReader, SelfReviewSubmitter {

    PerformanceCycleResponse createCycle(CreateCycleRequest request);

    PerformanceCycleResponse getCycle(UUID cycleId);

    PerformanceCycleResponse updateCycleDeadlines(UUID cycleId, UpdateCycleDeadlinesRequest request);

    PerformanceCycleResponse activateCycle(UUID cycleId);

    PerformanceCycleResponse closeCycle(UUID cycleId);

    List<PerformanceReviewResponse> getCycleReviews(UUID cycleId);

    PerformanceReviewResponse reassignManager(UUID reviewId, ReassignManagerRequest request);

    PerformanceReviewResponse submitManagerReview(UUID reviewId, ManagerReviewRequest request);
}
