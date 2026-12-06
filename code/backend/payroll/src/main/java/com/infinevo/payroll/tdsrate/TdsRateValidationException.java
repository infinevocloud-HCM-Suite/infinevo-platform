package com.infinevo.payroll.tdsrate;

import java.io.Serial;
import java.util.Map;

/**
 * A value out of range, a threshold the kind's rule does not take, or a missing reason (W-125.5 §2 item 3). Maps to
 * 400; {@link #getFieldErrors()} names the request field at fault ({@code reason} when only the reason is missing).
 */
public class TdsRateValidationException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Map<String, String> fieldErrors;

    public TdsRateValidationException(String message) {
        this(message, Map.of());
    }

    public TdsRateValidationException(String message, Map<String, String> fieldErrors) {
        super(message);
        this.fieldErrors = Map.copyOf(fieldErrors);
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
