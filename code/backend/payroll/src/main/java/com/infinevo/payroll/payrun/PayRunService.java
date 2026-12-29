package com.infinevo.payroll.payrun;

import com.infinevo.payroll.tds.TaxLineContributor;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * Pay run creation, inclusion and locking (W-29.1). Every method works in the bound tenant. Status
 * changes are methods, never a field in a request.
 */
public interface PayRunService {

    /**
     * Creates the {@code DRAFT} run for {@code period} with one row per considered employee.
     *
     * @throws DuplicatePayRunException if a non-cancelled run exists for the period
     * @throws com.infinevo.payroll.schedule.NoPayScheduleException if the tenant has no pay schedule
     * @throws IllegalArgumentException if the period is before the schedule's first period
     */
    PayRunResponse create(YearMonth period);

    /**
     * Creates a {@code DRAFT} off-cycle run (W-30.2 §3) for the named employees, in the pay date's
     * month: bank details required, salary not. Any number of off-cycle runs may exist for a month.
     *
     * @throws EmployeeNotInRunException naming every employee not found or not employed in the period
     * @throws com.infinevo.payroll.schedule.NoPayScheduleException if the tenant has no pay schedule
     * @throws IllegalArgumentException if no employee is named, the pay date is missing or before the
     *     schedule's first period, or the note is longer than 500 characters
     */
    PayRunResponse createOffCycle(LocalDate payDate, List<UUID> employeeIds, String notes);

    /**
     * Records each item on the ledger tagged with the off-cycle run (W-30.2 §3) — one result per item,
     * in order. Every item is checked before any is written.
     *
     * @throws NotAnOffCycleRunException unless the run is off-cycle and {@code DRAFT}
     * @throws EmployeeNotInRunException naming every employee who is not an included row of the run
     * @throws IllegalArgumentException for an empty list, a missing field, {@code LOP_DAYS}, an amount
     *     not above zero, or a reference longer than {@link #MAX_INPUT_SOURCE_REF_LENGTH}
     */
    List<PayRunInputResponse> addInputs(UUID id, List<PayRunInputRequest> inputs);

    /**
     * The officer's reference fits the ledger's 64-character {@code source_ref} once the run prefixes it
     * with {@code payrun:<id>:} (44 characters).
     */
    int MAX_INPUT_SOURCE_REF_LENGTH = 20;

    /**
     * Creates the {@code DRAFT} {@code FINAL_SETTLEMENT} run for one leaver (W-90.3): period the month
     * of {@code lastWorkingDay}, dates from the pay schedule, one employee row. No HTTP endpoint calls
     * this; the settlement service does, when a settlement is approved.
     *
     * <p>The employee is taken whatever their status and termination date. The row is
     * {@code SKIPPED} with {@code NO_BANK_DETAILS} when there is no bank section and, when
     * {@code includesSalary}, with {@code NO_SALARY} when no salary version is in force on the last
     * working day - read {@link PayRunResponse#includedCount()}: a run with nobody included pays
     * nothing.
     *
     * <p>{@code includesSalary}: the run also computes the exit month's structure, loss of pay and
     * statutory lines to the last working day, and reads the employee's month-level pay inputs.
     * Refused when a regular run already has the month ({@link #regularRunCoversEmployee}) or another
     * live settlement run already carries this employee's salary for it.
     *
     * <p>Safe inside the caller's transaction: the run and its row join it.
     *
     * @param payDate the planned pay date; {@code null} means today in the tenant's timezone, or the
     *     last working day when that is later
     * @throws EmployeeNotInRunException if the employee is not in this tenant, or joined after the last working day
     * @throws IllegalStateException if {@code includesSalary} and the month's salary is already taken, as above
     * @throws com.infinevo.payroll.schedule.NoPayScheduleException if the tenant has no pay schedule
     * @throws IllegalArgumentException for a missing employee or last working day, a period before the
     *     schedule's first, or a note longer than 500 characters
     */
    PayRunResponse createFinalSettlement(
            UUID employeeId, LocalDate lastWorkingDay, boolean includesSalary, LocalDate payDate, String notes);

    /**
     * Records the settlement's lines on the ledger, tagged with its {@code FINAL_SETTLEMENT} run and
     * for the run's one employee (W-90.3) - one result per item, in order. Every item is checked
     * before any is written. An item whose reference this run already holds with the same kind and
     * amount is a retry and comes back {@code DUPLICATE}, nothing written.
     *
     * <p>Safe inside the caller's transaction: every write joins it, so a failure rolls all of them back.
     *
     * @throws IllegalStateException unless the run is a {@code FINAL_SETTLEMENT} run in {@code DRAFT}
     *     with its employee included; or a reference is already used by a different pay input - on
     *     this run with another kind or amount, or anywhere else in the tenant
     * @throws IllegalArgumentException for an empty list, a kind outside the five allowed, an amount
     *     not above zero, a missing, repeated or over-long reference, or an over-long label
     */
    List<PayRunInputResponse> addSettlementInputs(UUID runId, List<PayRunSettlementInput> inputs);

    /** The ledger's {@code source_ref} column: a settlement input's reference is written as it is. */
    int MAX_SETTLEMENT_SOURCE_REF_LENGTH = 64;

    /** The ledger's {@code note} column, which carries a settlement input's label. */
    int MAX_SETTLEMENT_LABEL_LENGTH = 200;

    /**
     * Whether a regular run has already taken the employee's salary for the month (W-90.3): a
     * {@code REGULAR} run for {@code period} in any status but {@code DRAFT} and {@code CANCELLED}
     * that carries the employee as {@code INCLUDED}. The salary can then no longer be held for a
     * settlement. A {@code DRAFT} run is not counted: it drops a held employee when it is locked.
     */
    boolean regularRunCoversEmployee(UUID employeeId, YearMonth period);

    /**
     * The {@code REGULAR} run for {@code period}, in any status but {@code CANCELLED}, that carries the
     * employee as {@code INCLUDED}, with the employee's net pay in it (W-90.3); empty when there is no
     * such run yet. Read in the bound tenant.
     */
    Optional<EmployeeRegularRunPay> regularRunPay(UUID employeeId, YearMonth period);

    /**
     * The settlement no longer holds the salary of {@code period} for this employee (W-90): it was
     * cancelled, the hold was switched off, or the last working day moved to another month. A regular
     * run for the month that had left the employee out as {@code HELD_FOR_SETTLEMENT} takes them back
     * while it is still {@code DRAFT} - under the normal rule, so a missing salary or bank section then
     * shows as the reason. A run that is locked or further is not touched: it has no state from which
     * one more employee is computed, and the answer says so.
     *
     * <p>Safe inside the transaction of the caller: the writes join it.
     */
    SalaryHoldRelease releaseSalaryHold(UUID employeeId, YearMonth period);

    /**
     * The TDS of the employee in the {@code REGULAR} run for {@code period} when that run is computed,
     * approved or paid, else zero (W-90): the part of the tax already deducted that a final settlement
     * counted for the exit month. Read in the bound tenant.
     */
    java.math.BigDecimal regularRunTds(UUID employeeId, YearMonth period);

    PayRunResponse get(UUID id);

    /** Newest period first; {@code status} null means every status. */
    default Page<PayRunResponse> list(PayRunStatus status, Pageable pageable) {
        return list(status, null, pageable);
    }

    /** Newest period first; a null {@code status} or {@code runType} means every one (W-30.2). */
    Page<PayRunResponse> list(PayRunStatus status, PayRunType runType, Pageable pageable);

    /** The run's employee rows; {@code inclusion} null means both. */
    Page<EmployeePayRunResponse> employees(UUID id, InclusionStatus inclusion, Pageable pageable);

    /**
     * {@code DRAFT → LOCKED}, locking the pay inputs first: the period's ({@code PayInputService.lock})
     * for a regular run, the run's own ({@code lockRun}) for an off-cycle one — never the month (W-30.2).
     * A final settlement run locks its own inputs too, never the month, even when it carries the last
     * salary (W-90.3). A regular run first drops every included employee whose salary has been held
     * for a settlement since the run was created ({@code HELD_FOR_SETTLEMENT}), and every one whose
     * settlement was approved since with a last working day before the period ({@code SETTLED}).
     */
    PayRunResponse lock(UUID id);

    /**
     * {@code DRAFT}, {@code LOCKED} or {@code APPROVED → CANCELLED}. A regular run's LOCKED period lock
     * is removed (D-144, D-138), so the month takes entries in place again; a CLOSED one (the run was
     * approved) stays. A {@code FINAL_SETTLEMENT} run is also cancelled from {@code COMPUTED} and
     * {@code FAILED} (W-90.3); its own input lock stays, as an off-cycle run's does.
     *
     * <p>W-90.3: {@code cancel}, {@link #approve} and {@link #pay} each publish a
     * {@link PayRunStatusChangedEvent} inside the transaction that changes the status.
     */
    PayRunResponse cancel(UUID id);

    /**
     * {@code LOCKED | COMPUTED | FAILED → COMPUTING}, and the computation queued for the worker
     * (W-29.4 §3); returns at once. A {@code COMPUTING} run whose job has not moved for 15 minutes
     * starts a new attempt that keeps the rows the abandoned one finished.
     *
     * @throws IllegalPayRunTransitionException from {@code DRAFT}, {@code APPROVED}, {@code PAID} or
     *     {@code CANCELLED}
     * @throws PayRunComputeInProgressException from {@code COMPUTING} within the stale window
     * @throws PayRunEnqueueException if no queue is configured or the message could not be sent
     */
    ComputeAcceptedResponse compute(UUID id);

    /**
     * W-114.34: re-decides who is in the run (DRAFT, COMPUTED or FAILED), updates the rows and counts,
     * and queues computation.
     */
    ComputeAcceptedResponse refresh(UUID id);

    /** One employee's lines in {@code sort_order}, with the row's computation error if any. */
    EmployeePayRunLinesResponse lines(UUID id, UUID employeeId);

    /**
     * {@code COMPUTED → APPROVED}: officer signs off on the computed figures (W-36.2 §4). A regular
     * run's month is closed with it ({@code PayInputService.lock} at CLOSED, D-144): an entry for it
     * is refused from now on.
     *
     * @throws IllegalPayRunTransitionException unless in {@code COMPUTED} status
     */
    PayRunResponse approve(UUID id);

    /**
     * {@code APPROVED → PAID}: marks the run paid and releases payslips to employees (W-36.2 §4).
     * Dispatches {@code PAYSLIP_READY} notification with 7-day signed link for each included employee
     * after commit.
     *
     * @param id the pay run id
     * @param paidOn the payment date
     * @return the paid run response with {@code notified} count
     * @throws IllegalPayRunTransitionException unless in {@code APPROVED} status
     * @throws IllegalArgumentException if paidOn is in the future or before period start
     */
    PayRunResponse pay(UUID id, LocalDate paidOn);

    /**
     * Writes the scheduled earnings due in the run's month onto the ledger (W-73.6
     * {@code ScheduledEarningService.materialise}) for a schedule added after the run was created,
     * or dated into a month whose run already existed. Regular {@code DRAFT} runs only: locking the
     * run locks the month's inputs, and the ledger would redirect a later row to the next open
     * month. Idempotent, so a second call writes nothing. The first compute reads the rows.
     *
     * @return how many ledger rows this call wrote
     * @throws ScheduledEarningsRefreshRefusedException for an off-cycle run, or a regular run no
     *     longer {@code DRAFT}
     */
    ScheduledEarningsRefreshResponse refreshScheduledEarnings(UUID id);

    /**
     * Returns a copy of {@code run} with all monetary totals cleared ({@code null}) for callers that
     * hold {@code payroll.run.read} without {@code payroll.run.view_amounts} (W-126.3).
     */
    static PayRunResponse mask(PayRunResponse run) {
        if (run == null) {
            return null;
        }
        return new PayRunResponse(
                run.id(),
                run.period(),
                run.periodStart(),
                run.periodEnd(),
                run.cutoffDate(),
                run.payDate(),
                run.runType(),
                run.notes(),
                run.status(),
                run.includedCount(),
                run.skippedCount(),
                null,
                null,
                null,
                run.negativeNetCount(),
                run.computedAt(),
                run.failureReason(),
                run.lockedAt(),
                run.lockedBy(),
                run.lockedByName(),
                run.cancelledAt(),
                run.cancelledBy(),
                run.cancelledByName(),
                run.jobId(),
                run.computeAttempt(),
                run.computeStartedAt(),
                run.progressDone(),
                run.progressTotal(),
                run.approvedAt(),
                run.approvedBy(),
                run.approvedByName(),
                run.paidAt(),
                run.paidBy(),
                run.paidByName(),
                run.paidOn(),
                run.payslipsReleasedAt(),
                run.notified(),
                run.createdAt(),
                run.updatedAt(),
                run.inputsSinceCompute(),
                run.settlementLastDay(),
                run.settlementIncludesSalary());
    }

    /**
     * Returns a copy of {@code row} with salary version and all monetary amounts cleared
     * ({@code null}) for callers without {@code payroll.run.view_amounts} (W-126.3). The note stays, less
     * the annual tax a pending TDS suggestion names (W-128.3).
     */
    static EmployeePayRunResponse mask(EmployeePayRunResponse row) {
        if (row == null) {
            return null;
        }
        return new EmployeePayRunResponse(
                row.id(),
                row.employeeId(),
                row.employeeNumber(),
                row.employeeName(),
                row.inclusionStatus(),
                row.skipReason(),
                null,
                null,
                null,
                null,
                null,
                null,
                row.lopDays(),
                row.unpaidDays(),
                row.paidDays(),
                row.unpricedInputCount(),
                row.computedAt(),
                row.computationError(),
                TaxLineContributor.maskSuggestionNote(row.computationNote()));
    }
}
