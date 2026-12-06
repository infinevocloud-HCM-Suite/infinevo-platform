package com.infinevo.payroll.payee.bill;

/** {@code DRAFT -> APPROVED -> PAID}; {@code CANCELLED} from a draft or an unpaid bill (W-125.7 §2 row 3). */
public enum PayeeBillStatus {
    DRAFT,
    APPROVED,
    PAID,
    CANCELLED;

    /** Approved or paid: the bill's TDS is fixed and counts toward the year. */
    public boolean approved() {
        return this == APPROVED || this == PAID;
    }
}
