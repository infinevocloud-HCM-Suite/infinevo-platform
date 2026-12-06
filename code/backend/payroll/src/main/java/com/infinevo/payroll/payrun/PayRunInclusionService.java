package com.infinevo.payroll.payrun;

import com.infinevo.core.employee.EmployeeResponse;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The inclusion rule of W-29.1 §3, replacing the legacy stream filter that dropped people silently.
 *
 * <p>The order of the checks on a regular run ({@link #decide}), first match wins:
 *
 * <ol>
 *   <li>not employed in the period ({@link PayRunInclusionServiceImpl#isConsidered}) - no row at all;
 *   <li>employment type whose nature is not paid by salary ({@code NON_EMPLOYEE}, {@code NON_EXEC_DIRECTOR})
 *       - {@link SkipReason#NOT_AN_EMPLOYEE} (W-125.3). {@code EMPLOYEE}, {@code APPRENTICE} and no type at
 *       all go on. The natures come from core's {@code EmploymentNatureQuery} in one read per run, never
 *       one per employee; the nature is the current one;
 *   <li>settled before the period - {@link SkipReason#SETTLED} (W-90);
 *   <li>salary held for the settlement - {@link SkipReason#HELD_FOR_SETTLEMENT} (W-90.3);
 *   <li>no salary version in force at the period's end - {@link SkipReason#NO_SALARY};
 *   <li>no bank section - {@link SkipReason#NO_BANK_DETAILS};
 *   <li>otherwise included.
 * </ol>
 *
 * <p>An off-cycle run for named employees ({@link #forNamed}) and a settlement run ({@link #forSettlement})
 * apply the same {@code NOT_AN_EMPLOYEE} skip right after their own "is this person in the period" check and
 * before salary and bank. {@link #decideReleased} does not: it re-decides a row the regular run already
 * passed the nature check for.
 */
public interface PayRunInclusionService {

    /**
     * One decision per employee the run considers, in the order given. An employee outside the
     * period ({@link PayRunInclusionServiceImpl#isConsidered}) gets no decision at all. W-125.3: one whose
     * employment type is not paid by salary is skipped with {@link SkipReason#NOT_AN_EMPLOYEE} before
     * anything else is looked at. W-90.3: an
     * employee any {@link SalaryHold} reports as held for {@code period} is skipped with
     * {@link SkipReason#HELD_FOR_SETTLEMENT}, before salary and bank are looked at. W-90: so is one
     * whose settlement is approved or paid with a last working day before {@code periodStart}, with
     * {@link SkipReason#SETTLED}.
     */
    List<InclusionDecision> decide(
            UUID tenantId,
            YearMonth period,
            List<EmployeeResponse> employees,
            LocalDate periodStart,
            LocalDate periodEnd);

    /** {@link #decide(UUID, YearMonth, List, LocalDate, LocalDate)} for the month {@code periodEnd} falls in. */
    default List<InclusionDecision> decide(
            UUID tenantId, List<EmployeeResponse> employees, LocalDate periodStart, LocalDate periodEnd) {
        return decide(tenantId, YearMonth.from(periodEnd), employees, periodStart, periodEnd);
    }

    /**
     * The normal rule for one employee - salary, then bank - with no look at a {@link SalaryHold}
     * (W-90): for a row whose hold the settlement has just let go, in the same transaction or before
     * its own save.
     */
    InclusionDecision decideReleased(UUID tenantId, UUID employeeId, LocalDate periodEnd);

    /**
     * Employee id to last working day for everyone any {@link SettledExit} reports as settled with a
     * last working day before {@code periodStart} (W-90); empty with no bean. {@link #decide} skips
     * them as {@link SkipReason#SETTLED}.
     */
    Map<UUID, LocalDate> settledBefore(UUID tenantId, LocalDate periodStart);

    /** Whether any {@link SalaryHold} holds this employee's salary for the month (W-90.3); false with no bean. */
    boolean isHeld(UUID tenantId, UUID employeeId, YearMonth period);

    /**
     * An off-cycle run's rows for the employees the officer named, in the order given (W-30.2 §3):
     * a non-employee skipped {@link SkipReason#NOT_AN_EMPLOYEE} (W-125.3), then bank details required, a salary version recorded when one is in force but never required.
     *
     * @throws EmployeeNotInRunException naming every employee outside the period — the officer named
     *     them and hears why, rather than a silent skip
     */
    List<OffCycleInclusion> forNamed(
            UUID tenantId, List<EmployeeResponse> employees, LocalDate periodStart, LocalDate periodEnd);

    /**
     * The one row of a {@code FINAL_SETTLEMENT} run (W-90.3). Like {@link #forNamed} - bank details
     * required - except that the leaver is considered whatever their status and termination date
     * (the exit process may or may not have marked them {@code TERMINATED} yet), and that a run
     * carrying the last salary needs a salary version in force on the last working day, or the row
     * is skipped {@link SkipReason#NO_SALARY} as on a regular run. A non-employee first
     * ({@link SkipReason#NOT_AN_EMPLOYEE}, W-125.3), then salary, then bank.
     *
     * @throws EmployeeNotInRunException if the employee has no joining date or joined after the last working day
     */
    OffCycleInclusion forSettlement(
            UUID tenantId, EmployeeResponse employee, LocalDate lastWorkingDay, boolean includesSalary);
}
