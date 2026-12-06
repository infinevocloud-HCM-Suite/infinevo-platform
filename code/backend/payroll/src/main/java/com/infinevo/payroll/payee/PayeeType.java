package com.infinevo.payroll.payee;

/**
 * Who a payee is (W-125.6 §2 row 1, {@code payroll/V306__payees.sql} {@code ck_payee_type}). {@code LINKED} points at a
 * {@code core.employee} whose name, PAN and bank stay on the employee record; {@code OUTSIDE} holds its own.
 */
public enum PayeeType {
    LINKED,
    OUTSIDE
}
