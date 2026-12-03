package com.infinevo.hrms.performance;

/** The manager's (or HR's) rating 1-5 and optional comments (W-106.1 §4). Final once saved. */
public record ManagerReviewRequest(Integer managerRating, String comments) {}
