package com.infinevo.payroll.settlement;

import java.math.BigDecimal;

/**
 * A line HR adds by hand (W-90.3): another earning, or a recovery.
 *
 * @param code {@code OTHER_EARNING} or {@code DEDUCTION_RECOVERY}
 * @param taxable for {@code OTHER_EARNING} only; left out means taxable
 * @param deductionType for {@code DEDUCTION_RECOVERY} only, where it is required
 */
public record SettlementLineAddRequest(
        SettlementLineCode code,
        String label,
        BigDecimal amount,
        Boolean taxable,
        SettlementDeductionType deductionType,
        String reason) {}
