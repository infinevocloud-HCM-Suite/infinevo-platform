package com.infinevo.payroll.settlement;

import com.infinevo.payroll.payrun.PayRunStatusChangedEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Full and final settlement (W-90.3). Every method works in the bound tenant. A status change is a
 * method, never a field in a request.
 */
public interface SettlementService extends SettlementStarter, SettlementReader {

    /** The lines a settlement would start with. Nothing is saved; the response has no id. */
    @Override
    SettlementResponse preview(SettlementRequest request);

    /** Starts a {@code DRAFT} settlement with its drafted lines. One live settlement per employee. */
    @Override
    SettlementResponse start(SettlementRequest request);

    SettlementResponse get(UUID id);

    /**
     * The settlement of one employee as a list row: the live one (not cancelled) when there is one, else
     * the newest cancelled one; empty when none was ever started. For a caller who may read settlements.
     */
    @Override
    Optional<SettlementListItem> latestForEmployee(UUID employeeId);

    /** Newest first; {@code status} null means every status. */
    List<SettlementListItem> list(SettlementStatus status);

    /**
     * {@code DRAFT} only. Changes the dates, reason, notice days or salary hold, and drafts the system
     * lines again. Letting a held salary go - the hold off, or the last working day in another month -
     * puts the employee back in a monthly run that is still a draft, and is refused when that run is
     * already locked without them.
     */
    SettlementResponse updateHeader(UUID id, SettlementRequest request);

    /** {@code DRAFT} only. Switches a line on or off, or changes its amount, with a reason. */
    SettlementResponse updateLine(UUID id, UUID lineId, SettlementLineUpdateRequest request);

    /** {@code DRAFT} only. Adds an earning or a recovery by hand. */
    SettlementResponse addLine(UUID id, SettlementLineAddRequest request);

    /** {@code DRAFT} only. Removes a line added by hand; a drafted line is switched off instead. */
    SettlementResponse deleteLine(UUID id, UUID lineId);

    /** {@code DRAFT} only. Drafts the system lines again from current data; the choices HR made stay. */
    SettlementResponse recalculate(UUID id);

    /**
     * {@code DRAFT} to {@code CANCELLED}. An approved settlement is undone by cancelling its pay run.
     * A held salary goes back to a monthly run that is still a draft; when that run is already locked
     * without the employee the settlement is still cancelled and names the month nobody pays
     * ({@code unpaidSalaryMonth}).
     */
    SettlementResponse cancel(UUID id, SettlementCancelRequest request);

    /**
     * {@code DRAFT} to {@code APPROVED}: creates the {@code FINAL_SETTLEMENT} pay run carrying every
     * included line, and the gratuity record when gratuity is paid. All of it in one transaction.
     */
    SettlementResponse approve(UUID id);

    /** The settlement of the signed-in employee, once it is {@code APPROVED} or {@code PAID}. */
    @Override
    SettlementResponse ownSettlement();

    /**
     * The pay run of a settlement was paid or cancelled. Runs inside the transaction that changed the
     * pay run. A run that belongs to no settlement is ignored.
     */
    void payRunStatusChanged(PayRunStatusChangedEvent event);
}
