import { describe, it, expect } from 'vitest';
import { momChange, regularSeries } from './regularSeries.js';

describe('regularSeries', () => {
  it('filters out off-cycle runs, keeps the later regular run per period, and sorts oldest first', () => {
    const months = [
      { payrun_id: 'r-sep', period: '2026-09', run_type: 'REGULAR', net_pay: 1140952.5 },
      { payrun_id: 'r-aug-old', period: '2026-08', run_type: 'REGULAR', net_pay: 1000000 },
      { payrun_id: 'r-aug-off', period: '2026-08', run_type: 'OFF_CYCLE', net_pay: 50000 },
      { payrun_id: 'r-aug-new', period: '2026-08', run_type: 'REGULAR', net_pay: 1105000 },
    ];

    const series = regularSeries(months);
    expect(series.map((r) => r.payrun_id)).toEqual(['r-aug-new', 'r-sep']);
  });
});

describe('momChange', () => {
  it('computes +3.3% from Aug (1105000) to Sep (1140952.5)', () => {
    const result = momChange([
      { period: '2026-08', net_pay: 1105000 },
      { period: '2026-09', net_pay: 1140952.5 },
    ]);
    expect(result).toMatchObject({
      formatted: '3.3',
      direction: 'up',
      vsPeriod: '2026-08',
    });
  });

  it('returns down direction when net pay drops', () => {
    const result = momChange([
      { period: '2026-08', net_pay: 1000000 },
      { period: '2026-09', net_pay: 900000 },
    ]);
    expect(result).toMatchObject({
      formatted: '10.0',
      direction: 'down',
      vsPeriod: '2026-08',
    });
  });

  it('returns null with one entry or an earlier net pay of 0', () => {
    expect(momChange([{ period: '2026-04', net_pay: 500000 }])).toBeNull();
    expect(
      momChange([
        { period: '2026-04', net_pay: 0 },
        { period: '2026-05', net_pay: 500000 },
      ])
    ).toBeNull();
  });
});
