import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import { TdsDeductionsTab } from './TdsDeductionsTab.jsx';
import { payeeBillService } from './payeeBillService.js';
import { quarterOf, shortPercent } from './payeeBillLabels.js';

vi.mock('./payeeBillService.js', () => ({
  payeeBillService: { deductions: vi.fn() },
}));

const row = (over) => ({
  id: 'd1',
  bill_id: 'b2',
  taxed_bill_id: 'b2',
  payee_id: 'p1',
  payee_name: 'Meera Iyer',
  kind_code: 'PROFESSIONAL_FEES',
  kind_name: 'Professional fees',
  financial_year: '2026-2027',
  quarter: 'Q3',
  deduction_date: '2026-11-10',
  deposit_due_date: '2026-12-07',
  amount: 15000,
  rate_percent: 10,
  tds_amount: 1500,
  rate_reason: 'COMPANY',
  certificate_number: null,
  pan_status: 'VALID',
  catch_up: false,
  superseded_by: null,
  source: 'BILL',
  bill_source: 'FIXED_FEE',
  invoice_number: 'INV-2',
  ...over,
});

const ROWS = [
  row({ id: 'd0', bill_id: 'b1', taxed_bill_id: 'b1', invoice_number: 'INV-1', deduction_date: '2026-10-05', deposit_due_date: '2026-11-07', amount: 40000, rate_percent: 0, tds_amount: 0, rate_reason: 'BELOW_THRESHOLD', superseded_by: 'd2' }),
  row(),
  row({ id: 'd2', taxed_bill_id: 'b1', invoice_number: 'INV-1', amount: 40000, tds_amount: 4000, catch_up: true }),
  row({ id: 'd3', payee_name: 'ABC Caterers', pan_status: 'MISSING', rate_reason: 'NO_PAN', rate_percent: 20, deduction_date: '2027-03-15', deposit_due_date: '2027-04-30', quarter: 'Q4', invoice_number: 'INV-9' }),
];

describe('TdsDeductionsTab (W-125.7)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    payeeBillService.deductions.mockResolvedValue(ROWS);
  });

  it('asks for the current tax year and quarter', async () => {
    render(<TdsDeductionsTab />);
    await waitFor(() => expect(payeeBillService.deductions).toHaveBeenCalledTimes(1));
    const [year, quarter] = payeeBillService.deductions.mock.calls[0];
    expect(year).toMatch(/^\d{4}-\d{4}$/);
    expect(quarter).toBe(quarterOf());
  });

  it('shows the deduction date and the deposit due date of each row, 30 April for March', async () => {
    render(<TdsDeductionsTab />);
    await screen.findByText('INV-2');
    const dues = screen.getAllByTestId('deposit-due').map((e) => e.textContent);
    expect(dues).toEqual(['7 Nov 2026', '7 Dec 2026', '7 Dec 2026', '30 Apr 2027']);

    const own = screen.getByText('INV-2').closest('tr');
    expect(within(own).getByText('10 Nov 2026')).toBeDefined();
    expect(within(own).getByText('PAN valid')).toBeDefined();
    expect(within(own).getByText('Company rate')).toBeDefined();
    expect(within(own).getByText('₹ 1,500.00')).toBeDefined();
    expect(within(own).getByText('10%')).toBeDefined();
  });

  it('tags catch-up rows, greys superseded rows and names the no-PAN rate', async () => {
    render(<TdsDeductionsTab />);
    await screen.findByText('INV-2');
    const trs = screen.getAllByTestId('deposit-due').map((e) => e.closest('tr'));

    expect(within(trs[0]).getByTestId('superseded-tag')).toBeDefined();
    expect(within(trs[0]).getByText('Below the threshold: no TDS')).toBeDefined();
    expect(trs[0].getAttribute('data-superseded')).toBe('true');
    expect(trs[0].style.opacity).toBe('0.5');
    expect(trs[1].getAttribute('data-superseded')).toBeNull();

    expect(within(trs[2]).getByText('Catch-up')).toBeDefined();
    expect(within(trs[3]).getByText('No PAN')).toBeDefined();
    expect(within(trs[3]).getByText('No valid PAN: 20%')).toBeDefined();
  });

  it('a quarter change reloads', async () => {
    render(<TdsDeductionsTab />);
    await waitFor(() => expect(payeeBillService.deductions).toHaveBeenCalledTimes(1));
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Quarter' }));
    const other = quarterOf() === 'Q1' ? 'Q2 (Jul–Sep)' : 'Q1 (Apr–Jun)';
    fireEvent.click(await screen.findByText(other, { selector: '.ant-select-item-option-content' }));
    await waitFor(() =>
      expect(payeeBillService.deductions).toHaveBeenLastCalledWith(expect.any(String), other.slice(0, 2))
    );
  });
});

describe('shortPercent', () => {
  it('drops trailing zeros', () => {
    expect(shortPercent(20)).toBe('20%');
    expect(shortPercent('1.50')).toBe('1.5%');
    expect(shortPercent('10.00')).toBe('10%');
    expect(shortPercent(null)).toBe('—');
  });
});
