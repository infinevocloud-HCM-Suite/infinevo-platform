package com.infinevo.payroll.settlement;

import com.infinevo.core.exit.ExitSummary;
import java.util.Optional;
import java.util.UUID;

/** The reads the AI helper tools use (W-90 section 11). Nothing here saves or changes a settlement. */
public interface SettlementReader {

    /** The lines a settlement would start with. Nothing is saved; the response has no id. */
    SettlementResponse preview(SettlementRequest request);

    /**
     * The settlement of one employee as a list row: the live one (not cancelled) when there is one, else
     * the newest cancelled one; empty when none was ever started. For a caller who may read settlements.
     */
    Optional<SettlementListItem> latestForEmployee(UUID employeeId);

    /** The settlement of the signed-in employee, once it is {@code APPROVED} or {@code PAID}. */
    SettlementResponse ownSettlement();

    /**
     * The employee's confirmed exit in HRMS (W-103.4), the facts the start form fills its empty fields from; empty
     * when there is none or HRMS is absent.
     */
    Optional<ExitSummary> exitOf(UUID employeeId);
}
