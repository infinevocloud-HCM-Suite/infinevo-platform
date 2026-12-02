package com.infinevo.payroll.settlement;

import java.util.Map;

/**
 * Thrown when a settlement request fails field-level validation: a 400 (W-90).
 */
public class SettlementValidationException extends RuntimeException {

    private final transient Map<String, String> fieldErrors;

    public SettlementValidationException(String message, Map<String, String> fieldErrors) {
        super(message);
        this.fieldErrors = Map.copyOf(fieldErrors);
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
