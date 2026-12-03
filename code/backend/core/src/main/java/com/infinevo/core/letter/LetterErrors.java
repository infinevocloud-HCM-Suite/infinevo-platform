package com.infinevo.core.letter;

import java.io.Serial;
import java.util.Map;

/** The ways a letter request fails (W-124.4); {@code LetterControllerAdvice} maps them to 400, 404 and 409. */
public final class LetterErrors {

    private LetterErrors() {}

    /** No such template, letter or subject in this tenant. 404. */
    public static class NotFound extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public NotFound(String message) {
            super(message);
        }
    }

    /** The request cannot be applied; per field. 400. */
    public static class Invalid extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final transient Map<String, String> fieldErrors;

        public Invalid(String field, String message) {
            this(Map.of(field, message));
        }

        public Invalid(Map<String, String> fieldErrors) {
            super("The request was not valid: " + fieldErrors);
            this.fieldErrors = Map.copyOf(fieldErrors);
        }

        public Map<String, String> fieldErrors() {
            return fieldErrors;
        }
    }

    /** The state does not allow it: a retired template, a name in use, no work email. 409. */
    public static class Conflict extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public Conflict(String message) {
            super(message);
        }
    }
}
