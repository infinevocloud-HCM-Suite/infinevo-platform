package com.infinevo.hrms.exit;

import java.util.List;
import java.util.UUID;

/**
 * The exit process (W-103.1, .3): resign, agree, confirm, change, withdraw, cancel and mark as left. The server sets
 * every status and every "who"; no request carries one. Failures: {@link ExitNotFoundException} (404),
 * {@link ExitConflictException} (409), {@link ExitValidationException} (400).
 */
public interface ExitService extends ExitStarter, ExitReader {

    /** The signed-in employee's live exit, or none, and the last day the form suggests. */
    MyExitResponse mine();

    /** The signed-in employee resigns: {@code SUBMITTED} to their manager, or {@code WAITING_HR} with none. */
    ExitResponse resign(ResignRequest request);

    /** The signed-in employee withdraws their resignation, while {@code SUBMITTED} or {@code WAITING_HR} (P1). */
    ExitResponse withdraw();

    /**
     * Every exit for {@code hrms.exit.read}; only the caller's direct reports for {@code hrms.exit.approve}.
     *
     * @param status only this status, when given
     * @param openOnly only exits not yet left, withdrawn or cancelled
     * @param dueOnly only exits due to be marked as left (W-103.3)
     */
    List<ExitListItem> list(ExitStatus status, boolean openOnly, boolean dueOnly);

    /** One exit, for {@code hrms.exit.read} or the leaver's manager on the day; anyone else gets 404. */
    ExitResponse get(UUID id);

    /** HR records an exit on the screen: saved {@code CONFIRMED} at once (P4), or {@code LEFT} for a leaver. */
    ExitResponse record(ExitRecordRequest request);

    /**
     * An exit recorded through the AI helper (W-103.6): saved {@code WAITING_HR}, for HR to confirm on the screen
     * (P4). The helper never confirms.
     */
    ExitResponse recordForConfirmation(ExitRecordRequest request);

    /** HR changes the dates, notice days, reason or note before the employee has left. */
    ExitResponse update(UUID id, ExitUpdateRequest request);

    /** The leaver's reporting manager on the day agrees, optionally with another last day: {@code WAITING_HR}. */
    ExitResponse agree(UUID id, ExitAgreeRequest request);

    /** HR confirms, from {@code WAITING_HR} or over a manager who has not answered (P2): {@code CONFIRMED}. */
    ExitResponse confirm(UUID id, ExitConfirmRequest request);

    /** HR cancels before the employee has left; refused while a final settlement is live. */
    ExitResponse cancel(UUID id, ExitCancelRequest request);

    /**
     * HR marks the employee as left (W-103.3), from the day after the last working day: the employee becomes
     * {@code TERMINATED} on the last working day unless already so, and the exit {@code LEFT}.
     */
    ExitResponse markLeft(UUID id);
}
