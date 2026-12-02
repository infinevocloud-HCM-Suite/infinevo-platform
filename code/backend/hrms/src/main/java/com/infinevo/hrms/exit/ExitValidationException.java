package com.infinevo.hrms.exit;

import java.util.Map;

/** The request cannot be applied: a 400 naming each field (W-103 §9). */
public class ExitValidationException extends RuntimeException {

    private final transient Map<String, String> fieldErrors;

    public ExitValidationException(Map<String, String> fieldErrors) {
        super("The request was not valid: " + fieldErrors);
        this.fieldErrors = Map.copyOf(fieldErrors);
    }

    public ExitValidationException(String field, String message) {
        this(Map.of(field, message));
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
