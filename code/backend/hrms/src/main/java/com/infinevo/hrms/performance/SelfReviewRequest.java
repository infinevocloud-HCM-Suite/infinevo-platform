package com.infinevo.hrms.performance;

/** The employee's self-review: a rating 1-5 and optional comments (W-106.1 §4). */
public record SelfReviewRequest(Integer selfRating, String comments) {}
