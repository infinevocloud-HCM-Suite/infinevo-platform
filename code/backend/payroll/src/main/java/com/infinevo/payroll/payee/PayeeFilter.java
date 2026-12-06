package com.infinevo.payroll.payee;

/**
 * The list filters of {@code GET /api/v1/payroll/payees} (W-125.6 §4). Every field is optional; text is matched
 * case-insensitively.
 *
 * @param kind a default payment kind code
 * @param search part of the name, the employee number or the PAN
 */
public record PayeeFilter(PayeeType type, String kind, PayeeStatus status, PanStatus panStatus, String search) {

    public static PayeeFilter all() {
        return new PayeeFilter(null, null, null, null, null);
    }
}
