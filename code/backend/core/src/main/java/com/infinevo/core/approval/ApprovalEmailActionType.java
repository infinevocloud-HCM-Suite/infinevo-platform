package com.infinevo.core.approval;

/** Supported actions embedded inside signed email approval links. */
public enum ApprovalEmailActionType {
    APPROVE,
    REJECT;

    public ApprovalDecision toApprovalDecision() {
        return this == APPROVE ? ApprovalDecision.APPROVED : ApprovalDecision.REJECTED;
    }
}
