package com.infinevo.core.approval;

/** Where an overdue approval step escalates after {@code escalate_after_days} elapses. */
public enum EscalationTarget {
    /** Escalate one level up the current approver's reporting line (manager -> manager's manager). */
    REPORTING_LINE,
    /** Escalate by advancing directly to the next configured step in the workflow (e.g. Manager -> HR). */
    NEXT_STEP
}
