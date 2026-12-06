package com.infinevo.payroll.payee.bill;

import java.util.UUID;

/**
 * The list filters of {@code GET /api/v1/payroll/payee-bills} (W-125.7 §4). Every field is optional.
 *
 * @param financialYear "2026-2027"
 * @param quarter {@code Q1}..{@code Q4}: the quarter of the credit date; with {@code financialYear} or alone
 */
public record PayeeBillFilter(
        UUID payeeId, String kindCode, PayeeBillStatus status, String financialYear, String quarter) {

    public static PayeeBillFilter all() {
        return new PayeeBillFilter(null, null, null, null, null);
    }
}
