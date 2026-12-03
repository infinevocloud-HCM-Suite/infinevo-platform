package com.infinevo.hrms.performance;

/** No such cycle or review in the caller's tenant: a 404. */
public class PerformanceNotFoundException extends RuntimeException {

    public PerformanceNotFoundException(String message) {
        super(message);
    }
}
