package com.infinevo.hrms.exit;

/** HR cancels an exit before the employee has left. The reason is required (W-103 §3). */
public record ExitCancelRequest(String reason) {}
