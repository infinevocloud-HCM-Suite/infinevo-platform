package com.infinevo.hrms.performance;

import java.util.UUID;

/**
 * Submits the caller's own self-review, with every check of {@code PATCH /reviews/{id}/self-submit}. The one write the
 * AI helper's Confirm card may make; it cannot rate, assign, activate or close (W-106.1 AI part).
 */
public interface SelfReviewSubmitter {

    PerformanceReviewResponse submitSelfReview(UUID reviewId, SelfReviewRequest request);
}
