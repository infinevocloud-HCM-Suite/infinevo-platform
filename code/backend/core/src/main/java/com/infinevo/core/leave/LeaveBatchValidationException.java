package com.infinevo.core.leave;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Thrown when one or more rows in a multi-row leave submission fail validation (W-119).
 * Carries per-row errors keyed as {@code rows[i]} so nothing is persisted and the UI can highlight failing rows.
 */
public class LeaveBatchValidationException extends RuntimeException {

    private final Map<String, String> fieldErrors;

    public LeaveBatchValidationException(String message, Map<String, String> fieldErrors) {
        super(message);
        this.fieldErrors =
                fieldErrors == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(fieldErrors));
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
