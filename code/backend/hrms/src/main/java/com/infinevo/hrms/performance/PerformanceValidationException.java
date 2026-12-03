package com.infinevo.hrms.performance;

import java.util.Map;

/** Bad input, with the field it concerns: a 400 carrying field errors, never a 500 (W-106.1 §4). */
public class PerformanceValidationException extends RuntimeException {

    private final transient Map<String, String> fieldErrors;

    public PerformanceValidationException(Map<String, String> fieldErrors) {
        super(String.join(" ", fieldErrors.values()));
        this.fieldErrors = Map.copyOf(fieldErrors);
    }

    public PerformanceValidationException(String field, String message) {
        this(Map.of(field, message));
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
