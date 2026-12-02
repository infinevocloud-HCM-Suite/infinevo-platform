package com.infinevo.hrms.exit;

/** One clearance item on an exit (W-103 §4). A waiver needs a reason; a reopen returns the item to pending. */
public enum ClearanceStatus {
    PENDING,
    DONE,
    WAIVED
}
