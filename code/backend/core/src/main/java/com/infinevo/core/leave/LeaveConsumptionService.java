package com.infinevo.core.leave;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Service managing leave consumption logging, loss-of-pay derivation, and pay-input ledger posting (W-16.4a).
 */
public interface LeaveConsumptionService {

    /**
     * Consumes balance for an approved leave request.
     * Idempotent: duplicate invocations for the same leave request produce no additional rows.
     */
    void consume(LeaveRequest request);

    /**
     * Reverses consumption and loss-of-pay records for a cancelled leave request.
     */
    void cancel(LeaveRequest request, String reason);

    /**
     * Takes encashed leave days off the balance (W-90): one consumption row against the allocation of
     * {@code leaveTypeId} in force on {@code asOf} - the allocation the balance read on that day uses.
     *
     * <p>Never more than the balance holds on {@code asOf}: the days are capped at the remaining days, so a
     * balance is never driven below zero, and the result says how many were taken. No allocation, or
     * nothing left, takes nothing. The row is dated {@code asOf}, so days carried forward that were still
     * valid on that day are counted against it, as the balance read counts them.
     *
     * <p>Idempotent on {@code sourceRef} per allocation: a repeat writes nothing and answers with the days
     * that reference holds. Unlike {@link #consume} it never derives loss of pay and never posts a pay
     * input: the money side belongs to whoever encashes. Runs in the caller's transaction.
     *
     * @param sourceRef what encashed the days, at most 64 characters, e.g. {@code fnf:<settlement id>}
     * @throws IllegalArgumentException for a missing argument, days below zero or a reference too long
     */
    LeaveEncashmentResult recordEncashment(
            UUID tenantId, UUID employeeId, UUID leaveTypeId, BigDecimal days, LocalDate asOf, String sourceRef);

    /**
     * Returns consumption rows for an employee in order, optionally filtered by calendar year.
     */
    List<LeaveConsumptionResponse> getConsumption(UUID employeeId, Integer year);

    /**
     * Returns monthly LOP details with delta row breakdown for an employee and period.
     */
    LopResponse getLop(UUID employeeId, YearMonth period);
}
