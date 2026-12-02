package com.infinevo.hrms.exit;

/**
 * The two ways the AI helper may begin an exit behind Confirm, and nothing else (W-103 §12): the employee's own
 * resignation, and an exit HR records that then waits in {@code WAITING_HR} (P4). Through this type an executor
 * cannot agree, confirm, withdraw, cancel, tick, waive, mark as left or open a letter.
 */
public interface ExitStarter {

    /** The signed-in employee resigns: {@code SUBMITTED} to their manager, or {@code WAITING_HR} with none. */
    ExitResponse resign(ResignRequest request);

    /** HR records an exit through the helper: saved {@code WAITING_HR}, for HR to confirm on the screen. */
    ExitResponse recordForConfirmation(ExitRecordRequest request);
}
