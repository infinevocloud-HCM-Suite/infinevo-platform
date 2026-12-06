package com.infinevo.payroll.compliance.form131;

import java.io.Serial;

/** A malformed year or quarter, or a tax year before Form 131 began (W-125.11). Maps to 400. */
public class Form131ValidationException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public Form131ValidationException(String message) {
        super(message);
    }
}
