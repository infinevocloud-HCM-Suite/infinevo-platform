import { describe, it, expect } from 'vitest';
import { leaveTotals, availableOf } from './leaveTotals.js';

describe('leaveTotals (W-123 §3)', () => {
  it('leaves expired balances out of the remaining total and the pending total', () => {
    const totals = leaveTotals([
      { leaveTypeId: 'cl', consumedDays: '2', remainingDays: '8', pendingDays: '1', availableDays: '7' },
      { leaveTypeId: 'old', consumedDays: '1', remainingDays: '5', pendingDays: '2', availableDays: '3', expired: true },
    ]);

    expect(totals.totalRemainingActive).toBe(7);
    expect(totals.pendingDays).toBe(1);
    // The allocation still counts every balance, as My Leave always has.
    expect(totals.totalAllocation).toBe(16);
  });

  it('takes availableDays over remaining minus pending when the server sends it', () => {
    expect(availableOf({ remainingDays: 10, pendingDays: 2, availableDays: 5 })).toBe(5);
    expect(availableOf({ remainingDays: 10, pendingDays: 2 })).toBe(8);
    expect(availableOf({ remainingDays: 1, pendingDays: 3 })).toBe(0);
  });

  it('answers zeros for no balances', () => {
    expect(leaveTotals(undefined)).toEqual({ totalAllocation: 0, totalRemainingActive: 0, pendingDays: 0 });
    expect(leaveTotals([])).toEqual({ totalAllocation: 0, totalRemainingActive: 0, pendingDays: 0 });
  });

  it('reads half days and missing figures', () => {
    const totals = leaveTotals([{ consumedDays: '0.5', remainingDays: '1.5', pendingDays: null }]);
    expect(totals).toEqual({ totalAllocation: 2, totalRemainingActive: 1.5, pendingDays: 0 });
  });
});
