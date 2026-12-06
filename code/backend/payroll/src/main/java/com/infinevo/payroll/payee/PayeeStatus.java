package com.infinevo.payroll.payee;

/** Open or closed (W-125.6 §2 row 8, {@code ck_payee_status}). A closed payee has a {@code closed_on} date. */
public enum PayeeStatus {
    ACTIVE,
    CLOSED
}
