package com.infinevo.payroll.settlement;

/**
 * Who made a settlement line (W-90.3): the server when it drafted the settlement, or HR by hand.
 */
public enum SettlementLineOrigin {
    SYSTEM,
    MANUAL
}
