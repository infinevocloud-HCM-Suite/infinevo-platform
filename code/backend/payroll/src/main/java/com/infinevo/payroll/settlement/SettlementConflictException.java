package com.infinevo.payroll.settlement;

/**
 * Thrown when a settlement is not in a state that allows the request: a 409 (W-90).
 */
public class SettlementConflictException extends RuntimeException {

    public SettlementConflictException(String message) {
        super(message);
    }
}
