package com.infinevo.payroll.tdsrate;

import java.io.Serial;

/** An unknown payment kind, a kind with no rule in force, or a reset with no company row (W-125.5). Maps to 404. */
public class TdsRateNotFoundException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public TdsRateNotFoundException(String message) {
        super(message);
    }
}
