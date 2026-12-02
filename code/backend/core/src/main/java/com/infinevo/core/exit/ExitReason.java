package com.infinevo.core.exit;

/**
 * Why an employee leaves (W-103 §5). The same five names as payroll's {@code SettlementReason}, so payroll maps
 * with {@code SettlementReason.valueOf(reason.name())} and neither module reads the other.
 */
public enum ExitReason {
    RESIGNATION,
    RETIREMENT,
    TERMINATION,
    DEATH,
    DISABLEMENT
}
