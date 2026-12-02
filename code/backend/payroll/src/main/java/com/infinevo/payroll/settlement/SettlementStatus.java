package com.infinevo.payroll.settlement;

/**
 * Where a full and final settlement stands (W-90.3). The column has a {@code CHECK}. Only the server
 * moves a settlement from one status to the next.
 */
public enum SettlementStatus {
    DRAFT,
    APPROVED,
    PAID,
    CANCELLED
}
