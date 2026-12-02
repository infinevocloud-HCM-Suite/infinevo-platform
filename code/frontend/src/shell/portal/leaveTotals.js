/**
 * The leave figures My Leave and Home both show (W-123 §3), so the two never disagree. Moved out of
 * `MyLeave.jsx`, where it was written for D-141 and D-158. Days, not money: plain numbers are fine.
 */

/** A day count from the server's BigDecimal, or 0 when it is missing. */
export function days(value) {
  const n = Number(value);
  return Number.isFinite(n) ? n : 0;
}

/** Days still free on one balance: the server's `availableDays`, else remaining minus pending (D-138). */
export function availableOf(balance) {
  const remaining = days(balance?.remainingDays);
  const pending = days(balance?.pendingDays);
  return balance?.availableDays !== undefined ? days(balance.availableDays) : Math.max(0, remaining - pending);
}

/**
 * Totals over the caller's leave balances.
 *
 * - `totalAllocation`: used plus remaining on every balance, expired ones included.
 * - `totalRemainingActive`: days available on balances that have not expired (D-158).
 * - `pendingDays`: days waiting for approval on balances that have not expired.
 *
 * @param {Array} balances rows of GET /api/v1/me/leave-balances
 * @returns {{ totalAllocation: number, totalRemainingActive: number, pendingDays: number }}
 */
export function leaveTotals(balances) {
  const list = Array.isArray(balances) ? balances : [];
  const active = list.filter((b) => !b.expired);
  return {
    totalAllocation: list.reduce((sum, b) => sum + days(b.consumedDays) + days(b.remainingDays), 0),
    totalRemainingActive: active.reduce((sum, b) => sum + availableOf(b), 0),
    pendingDays: active.reduce((sum, b) => sum + days(b.pendingDays), 0),
  };
}
