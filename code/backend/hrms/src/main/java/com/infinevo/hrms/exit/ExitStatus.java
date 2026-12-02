package com.infinevo.hrms.exit;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where an exit stands (W-103 §3). {@code SUBMITTED} waits for the reporting manager, {@code WAITING_HR} for HR,
 * {@code CONFIRMED} has an agreed last working day, {@code LEFT} once HR marked the employee as left.
 * {@code WITHDRAWN} and {@code CANCELLED} are final. Only the server sets it.
 */
public enum ExitStatus {
    SUBMITTED,
    WAITING_HR,
    CONFIRMED,
    LEFT,
    WITHDRAWN,
    CANCELLED;

    /** The statuses the partial unique index counts: at most one of these per employee. */
    public static final Set<ExitStatus> LIVE = EnumSet.of(SUBMITTED, WAITING_HR, CONFIRMED, LEFT);

    /** Not yet left, withdrawn or cancelled. */
    public static final Set<ExitStatus> OPEN = EnumSet.of(SUBMITTED, WAITING_HR, CONFIRMED);

    public boolean isLive() {
        return LIVE.contains(this);
    }

    public boolean isOpen() {
        return OPEN.contains(this);
    }
}
