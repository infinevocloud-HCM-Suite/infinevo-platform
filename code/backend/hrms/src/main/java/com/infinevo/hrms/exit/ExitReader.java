package com.infinevo.hrms.exit;

import java.util.Optional;
import java.util.UUID;

/** The reads the AI helper tools use (W-103 §12). Nothing here saves or changes an exit. */
public interface ExitReader {

    /** The signed-in employee's live exit, or none, and the last day the form suggests. */
    MyExitResponse mine();

    /**
     * The employee's live exit, else the newest one, for {@code hrms.exit.read} or the employee's manager on the day;
     * empty when there is none or the caller may not see it.
     */
    Optional<ExitResponse> latestFor(UUID employeeId);
}
