package com.infinevo.hrms.exit;

/**
 * The reporting manager's answer to a resignation (W-103 P3). A resignation cannot be refused: "Reject" in the
 * approvals inbox records {@code DISAGREED} and the exit still moves on to HR, who decides.
 */
public enum ManagerDecision {
    AGREED,
    DISAGREED
}
