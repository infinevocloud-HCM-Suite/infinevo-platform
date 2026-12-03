package com.infinevo.hrms.performance;

/** A move the cycle's or the review's state does not allow, or a passed deadline: a 409 (W-106.1 §4). */
public class PerformanceConflictException extends RuntimeException {

    public PerformanceConflictException(String message) {
        super(message);
    }
}
