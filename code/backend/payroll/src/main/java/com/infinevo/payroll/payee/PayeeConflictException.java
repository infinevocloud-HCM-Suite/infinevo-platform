package com.infinevo.payroll.payee;

import java.io.Serial;

/**
 * The request clashes with what is saved (W-125.6): a second open payee for one employee, a reopen of an open payee,
 * an edit of a retired or used certificate. Maps to 409.
 */
public class PayeeConflictException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PayeeConflictException(String message) {
        super(message);
    }
}
