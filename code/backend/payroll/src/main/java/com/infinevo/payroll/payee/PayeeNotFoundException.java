package com.infinevo.payroll.payee;

import java.io.Serial;

/** No such payee or certificate in the bound tenant, or an unknown payment kind (W-125.6). Maps to 404. */
public class PayeeNotFoundException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PayeeNotFoundException(String message) {
        super(message);
    }
}
