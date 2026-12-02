package com.infinevo.payroll.settlement;

import com.infinevo.payroll.gratuity.GratuityReason;

/**
 * Why the employment ended (W-90). The same five reasons gratuity uses (W-91).
 */
public enum SettlementReason {
    RESIGNATION,
    RETIREMENT,
    /** The company ended the employment. */
    TERMINATION,
    DEATH,
    DISABLEMENT;

    public GratuityReason toGratuityReason() {
        return GratuityReason.valueOf(name());
    }
}
