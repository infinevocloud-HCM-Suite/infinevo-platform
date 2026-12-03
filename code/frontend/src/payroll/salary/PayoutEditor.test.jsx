import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { PayoutEditor } from './PayoutEditor.jsx';
import { lockedPayoutMonths } from './payoutFrequency.js';

const PLAN = [
  { month: 1, amount: '25000.00' },
  { month: 7, amount: '25000.00' },
];

describe('PayoutEditor locked months (W-124)', () => {
  it('lockedPayoutMonths keeps only paid and in-run months, by component and month', () => {
    const view = {
      lines: [
        {
          componentId: 'bonus',
          months: [
            { period: '2026-07', status: 'PAID', paid: '25000.0000' },
            { period: '2027-01', status: 'TO_BE_PAID', paid: null },
          ],
        },
      ],
    };
    expect(lockedPayoutMonths(view)).toEqual({ bonus: { 7: { period: '2026-07', paid: '25000.0000', status: 'PAID' } } });
    expect(lockedPayoutMonths(null)).toEqual({});
  });

  it('a paid month cannot be changed or removed and shows what was paid', () => {
    render(
      <PayoutEditor
        label="Half-yearly"
        value={PLAN}
        onChange={vi.fn()}
        locked={{ 7: { period: '2026-07', paid: '25000', status: 'PAID' } }}
      />
    );
    expect(screen.getByLabelText('Amount in Jul').disabled).toBe(true);
    expect(screen.getByLabelText('Amount in Jan').disabled).toBe(false);
    expect(screen.getByLabelText('Remove Jul').disabled).toBe(true);
    expect(screen.getByTestId('payout-locked-7').textContent).toContain('Paid Jul 2026');
    expect(screen.getByText(/Paid months are locked/)).toBeDefined();
  });

  it('a new yearly total is shared over the unpaid months only', () => {
    const onChange = vi.fn();
    render(
      <PayoutEditor
        label="Half-yearly"
        value={PLAN}
        onChange={onChange}
        locked={{ 7: { period: '2026-07', paid: '25000', status: 'PAID' } }}
      />
    );
    const total = screen.getByLabelText('Yearly total');
    fireEvent.change(total, { target: { value: '60000' } });
    fireEvent.blur(total);
    expect(onChange).toHaveBeenCalledWith([
      { month: 1, amount: '35000.00' },
      { month: 7, amount: '25000.00' },
    ]);
  });
});
