import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { BonusPayoutsPanel, financialYearOf, payoutRows } from './BonusPayoutsPanel.jsx';
import { salaryService } from './salaryService.js';
import * as useCanModule from '@shell/screens';

vi.mock('./salaryService.js', () => ({
  salaryService: { bonusPayouts: vi.fn(), setBonusPayAmount: vi.fn() },
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn().mockResolvedValue(true),
  errorMsg: vi.fn().mockResolvedValue(true),
}));

function view(jan = {}) {
  return {
    startYear: 2026,
    financialYear: '2026-27',
    lines: [
      {
        componentId: 'c-bonus',
        componentCode: 'BONUS',
        componentName: 'Bonus',
        plannedAnnual: 50000,
        upToAmount: 80000,
        includedInCtc: true,
        plannedTotal: 50000,
        toPayTotal: 50000,
        paidTotal: 25000,
        months: [
          { period: '2026-07', month: 7, planned: 25000, toPay: 25000, changed: false, paid: 25000, status: 'PAID', editable: false },
          { period: '2027-01', month: 1, planned: 25000, toPay: 25000, changed: false, paid: 0, status: 'UPCOMING', editable: true, ...jan },
        ],
      },
    ],
  };
}

function renderPanel(can = () => true) {
  vi.spyOn(useCanModule, 'useCan').mockImplementation(can);
  return render(<BonusPayoutsPanel employeeId="emp-1" />);
}

describe('BonusPayoutsPanel (W-124.2)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    salaryService.bonusPayouts.mockResolvedValue(view());
  });

  it('financialYearOf: April starts the year, January belongs to the one before', () => {
    expect(financialYearOf(new Date(2026, 3, 1))).toBe(2026);
    expect(financialYearOf(new Date(2027, 0, 15))).toBe(2026);
  });

  it('payoutRows: one row per month, the component cell spans its months', () => {
    const rows = payoutRows(view());
    expect(rows.map((r) => r.period)).toEqual(['2026-07', '2027-01']);
    expect(rows.map((r) => r.span)).toEqual([2, 0]);
  });

  it('shows July paid, January to be paid, and the up-to note', async () => {
    renderPanel();
    const panel = await screen.findByTestId('bonus-payouts');
    await within(panel).findByText(/based on performance/);
    const tags = [...panel.querySelectorAll('.ant-tag')].map((t) => t.textContent);
    expect(tags).toEqual(['Paid', 'To be paid']);
    expect(within(panel).getByText(/based on performance/).textContent).toMatch(/^Up to ₹ 80,000.00, based on performance$/);
    expect(within(panel).queryByRole('button', { name: /Change Bonus for Jul 2026/ })).toBeNull();
  });

  it('HR changes January 2027 to 20,000: sends the amount and shows the Changed tag', async () => {
    salaryService.setBonusPayAmount.mockResolvedValue(view({ toPay: 20000, changed: true }));
    renderPanel();
    fireEvent.click(await screen.findByRole('button', { name: /Change Bonus for Jan 2027/ }));
    const input = screen.getByLabelText('Amount to pay');
    fireEvent.change(input, { target: { value: '20000' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(salaryService.setBonusPayAmount).toHaveBeenCalledWith('emp-1', 'c-bonus', '2027-01', '20000')
    );
    expect(await screen.findByText('Changed')).toBeDefined();
  });

  it('without manage permission there is no Change button; without read the panel is not shown', async () => {
    renderPanel((code) => code === 'payroll.salary.read');
    await screen.findByTestId('bonus-payouts');
    expect(screen.queryByRole('button', { name: /Change/ })).toBeNull();

    vi.clearAllMocks();
    const { container } = renderPanel(() => false);
    expect(container.querySelector('[data-testid="bonus-payouts"]')).toBeNull();
    expect(salaryService.bonusPayouts).not.toHaveBeenCalled();
  });
});
