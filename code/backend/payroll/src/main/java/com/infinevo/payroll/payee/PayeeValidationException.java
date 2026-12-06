package com.infinevo.payroll.payee;

import java.io.Serial;
import java.util.Map;

/**
 * A value the payee screen refuses (W-125.6 §2): a missing or malformed field, a kind that does not fit the payee, an
 * own rate below the suggestion with no reason, overlapping certificates. Maps to 400; {@link #getFieldErrors()}
 * names the request fields at fault.
 */
public class PayeeValidationException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Map<String, String> fieldErrors;

    public PayeeValidationException(String message, Map<String, String> fieldErrors) {
        super(message);
        this.fieldErrors = Map.copyOf(fieldErrors);
    }

    public PayeeValidationException(Map<String, String> fieldErrors) {
        this(String.join("; ", fieldErrors.values()), fieldErrors);
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
