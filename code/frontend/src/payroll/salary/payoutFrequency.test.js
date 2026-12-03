import { describe, it, expect } from 'vitest';
import { defaultPayouts, payoutSummary, payoutTotal, periodicPayout, splitTotal } from './payoutFrequency.js';

describe('payoutFrequency (W-124.1)', () => {
  it('only a variable quarterly, half-yearly or yearly earning has payout months', () => {
    expect(periodicPayout({ variable: true, earningFrequency: 'Half-Yearly' }).months).toEqual([1, 7]);
    expect(periodicPayout({ variable: true, earningFrequency: 'QUARTERLY' }).months).toEqual([1, 4, 7, 10]);
    expect(periodicPayout({ variable: true, earningFrequency: 'YEARLY' }).months).toEqual([1]);
    expect(periodicPayout({ variable: true, earningFrequency: 'MONTHLY' })).toBeNull();
    expect(periodicPayout({ variable: false, earningFrequency: 'HALF_YEARLY' })).toBeNull();
  });

  it('splits a total equally and the amounts add up exactly', () => {
    expect(splitTotal([1, 7], '50000')).toEqual([
      { month: 1, amount: '25000.00' },
      { month: 7, amount: '25000.00' },
    ]);
    const odd = splitTotal([1, 4, 7], '100');
    expect(payoutTotal(odd)).toBe(100);
    expect(odd.map((p) => p.amount)).toEqual(['33.33', '33.33', '33.34']);
  });

  it('default months come from the frequency, blank without a total', () => {
    const bonus = { variable: true, earningFrequency: 'HALF_YEARLY' };
    expect(defaultPayouts(bonus, '')).toEqual([
      { month: 1, amount: '' },
      { month: 7, amount: '' },
    ]);
    expect(defaultPayouts(bonus, '100000')[1]).toEqual({ month: 7, amount: '50000.00' });
    expect(defaultPayouts({ variable: false }, '1')).toBeUndefined();
  });

  it('sums with blanks as zero and summarises by month', () => {
    expect(payoutTotal([{ amount: '10' }, { amount: '' }])).toBe(10);
    const fmt = (v) => `₹${Number(v)}`;
    expect(payoutSummary([{ month: 7, amount: '2' }, { month: 1, amount: '1' }], fmt)).toBe('Jan ₹1 · Jul ₹2');
  });
});
