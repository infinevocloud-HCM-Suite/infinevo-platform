package com.infinevo.hrms.performance;

import java.util.UUID;

/** The new rater of a review that is not completed: an active employee other than the review's own (W-106.1 §2). */
public record ReassignManagerRequest(UUID managerId) {}
