package com.infinevo.hrms.exit;

/** The exit is not in a state that allows the request: a 409 with the reason (W-103 §9). */
public class ExitConflictException extends RuntimeException {

    public ExitConflictException(String message) {
        super(message);
    }
}
