package com.infinevo.payroll.settlement;

/**
 * What a recovery HR adds to a settlement is for (W-90.3).
 */
public enum SettlementDeductionType {
    ADVANCE_RECOVERY,
    LOAN_RECOVERY,
    ASSET_RECOVERY,
    DAMAGE,
    EXCESS_PAYMENT,
    OTHER
}
