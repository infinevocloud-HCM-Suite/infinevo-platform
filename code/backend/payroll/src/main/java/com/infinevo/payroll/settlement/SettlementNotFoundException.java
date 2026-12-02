package com.infinevo.payroll.settlement;

/**
 * Thrown when a settlement or one of its lines does not exist in the current tenant: a 404 (W-90.3).
 */
public class SettlementNotFoundException extends RuntimeException {

    public SettlementNotFoundException(String message) {
        super(message);
    }
}
