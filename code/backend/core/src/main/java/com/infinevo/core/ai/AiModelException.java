package com.infinevo.core.ai;

/**
 * The model could not answer (W-114.4): an HTTP error other than a content-filter stop, a timeout, or a reply that
 * could not be read. Answers {@code 502} with {@code INTERNAL}. The message names a status or a cause, never the
 * prompt or the answer.
 */
public class AiModelException extends RuntimeException {

    /** {@link #errorKind()} for a model that did not answer in time. */
    public static final String TIMEOUT = "timeout";

    private final String errorKind;

    public AiModelException(String message) {
        this(message, (String) null);
    }

    public AiModelException(String message, Throwable cause) {
        this(message, null, cause);
    }

    /** @param errorKind the HTTP status Azure answered, as text, or {@link #TIMEOUT}; never an error body */
    public AiModelException(String message, String errorKind) {
        super(message);
        this.errorKind = errorKind;
    }

    public AiModelException(String message, String errorKind, Throwable cause) {
        super(message, cause);
        this.errorKind = errorKind;
    }

    /** The HTTP status Azure answered, {@link #TIMEOUT}, or {@code null} when neither applies (W-114.24). */
    public String errorKind() {
        return errorKind;
    }
}
