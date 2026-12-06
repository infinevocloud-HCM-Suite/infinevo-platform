package com.infinevo.payroll.compliance.form140;

/** A Form 140 statement request that cannot be answered: a year before 2026-27, a bad quarter, the portal file. */
public class Form140ValidationException extends RuntimeException {
    public Form140ValidationException(String message) {
        super(message);
    }
}
