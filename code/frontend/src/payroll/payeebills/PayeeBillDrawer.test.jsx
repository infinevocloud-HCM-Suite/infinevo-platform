import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { configure, render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import * as useCanModule from '@shell/screens';
import { PayeeBillDrawer, toBillRequest } from './PayeeBillDrawer.jsx';
import { payeeBillService } from './payeeBillService.js';
import { payeeService, FALLBACK_KINDS } from '../payees/payeeService.js';

vi.mock('./payeeBillService.js', () => ({
  payeeBillService: {
    list: vi.fn(),
    get: vi.fn(),
    previewSaved: vi.fn(),
    preview: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    opening: vi.fn(),
    approve: vi.fn(),
    markPaid: vi.fn(),
    cancel: vi.fn(),
    deductions: vi.fn(),
  },
}));

vi.mock('../payees/payeeService.js', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    payeeService: { list: vi.fn(), kinds: vi.fn(), certificates: vi.fn() },
  };
});

const PAYEES = [
  { id: 'p1', name: 'Meera Iyer', default_kind_code: 'PROFESSIONAL_FEES', status: 'ACTIVE' },
  { id: 'p2', name: 'ABC Caterers', default_kind_code: 'CONTRACTOR_OTHER', status: 'ACTIVE' },
];

const DRAFT = {
  id: 'b1',
  payee_id: 'p1',
  payee_name: 'Meera Iyer',
  kind_code: 'PROFESSIONAL_FEES',
  kind_name: 'Professional fees',
  source: 'FIXED_FEE',
  invoice_number: 'INV-2',
  credit_date: '2026-11-10',
  financial_year: '2026-2027',
  quarter: 'Q3',
  description: 'November advice',
  taxable_amount: 15000,
  gst_amount: 2700,
  gst_shown_separately: true,
  total_amount: 17700,
  tds_amount: 0,
  status: 'DRAFT',
  lines: [{ line_no: 1, description: 'November advice', quantity: 1, unit: 'LUMP_SUM', rate: 15000, amount: 15000 }],
  deductions: [],
};

const ownRow = (over) => ({
  taxed_bill_id: 'b1',
  taxed_bill_credit_date: '2026-11-10',
  taxed_bill_invoice_number: 'INV-2',
  catch_up: false,
  amount: 15000,
  rate_percent: 10,
  rate_reason: 'COMPANY',
  certificate_number: null,
  tds_amount: 1500,
  ...over,
});

const preview = (over) => ({
  base: 15000,
  total_amount: 17700,
  threshold_rule: 'ANNUAL',
  single_bill_threshold: null,
  annual_threshold: 50000,
  year_to_date: 40000,
  year_to_date_after: 55000,
  taxed: true,
  single_crossed: false,
  annual_crossed: true,
  pan_status: 'VALID',
  company_rate_percent: 10,
  own_rate_percent: null,
  no_pan_rate_percent: 20,
  certificate: null,
  rows: [ownRow()],
  bill_tds: 1500,
  catch_up_tds: 0,
  total_tds: 1500,
  recovery_in: 0,
  recovery_applied: 0,
  recovery_carried: 0,
  net_payable: 16200,
  warnings: [],
  ...over,
});

const can = (allowed) =>
  vi.spyOn(useCanModule, 'useCan').mockImplementation((action) => allowed.includes(action));

const ALL = ['payroll.payee.read', 'payroll.payee_bill.manage', 'payroll.payee_bill.approve'];

const renderDrawer = (props = {}) =>
  render(<PayeeBillDrawer open billId="b1" onClose={vi.fn()} onSaved={vi.fn()} previewDelayMs={0} {...props} />);

// antd drawers and the debounced preview are slow to mount when the whole suite runs at once.
configure({ asyncUtilTimeout: 5000 });

describe('PayeeBillDrawer (W-125.7)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can(ALL);
    payeeService.list.mockResolvedValue(PAYEES);
    payeeService.kinds.mockResolvedValue(FALLBACK_KINDS);
    payeeBillService.get.mockResolvedValue(DRAFT);
    payeeBillService.preview.mockResolvedValue(preview());
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it.each([
    [ownRow({ rate_reason: 'CERTIFICATE', certificate_number: 'LDC-1', rate_percent: 2 }), 'Lower-deduction certificate LDC-1'],
    [ownRow({ rate_reason: 'PAYEE', rate_percent: 5 }), "Payee's own rate"],
    [ownRow({ rate_reason: 'COMPANY' }), 'Company rate'],
    [ownRow({ rate_reason: 'NO_PAN', rate_percent: 20, tds_amount: 3000 }), 'No valid PAN: 20%'],
    [ownRow({ rate_reason: 'BELOW_THRESHOLD', rate_percent: 0, tds_amount: 0 }), 'Below the threshold: no TDS'],
  ])('the live preview says why the rate: %#', async (row, text) => {
    payeeBillService.preview.mockResolvedValue(preview({ rows: [row] }));
    renderDrawer();
    const line = await screen.findByTestId('tds-own-line');
    expect(within(line).getByTestId('tds-reason').textContent).toBe(text);
  });

  it('shows the threshold position and the net payable', async () => {
    renderDrawer();
    expect((await screen.findByTestId('threshold-position')).textContent).toBe('₹ 40,000.00 of ₹ 50,000.00 used');
    expect(screen.getByTestId('net-payable').textContent).toBe('₹ 16,200.00');
    expect(payeeBillService.preview).toHaveBeenCalledWith(
      expect.objectContaining({ payee_id: 'p1', credit_date: '2026-11-10', taxable_amount: '15000', source: 'FIXED_FEE' })
    );
  });

  it('unticking "GST shown separately" asks for the TDS on the amount with GST', async () => {
    renderDrawer();
    await screen.findByTestId('tds-preview');
    expect(payeeBillService.preview).toHaveBeenLastCalledWith(expect.objectContaining({ gst_shown_separately: true }));

    payeeBillService.preview.mockResolvedValue(preview({ base: 17700 }));
    fireEvent.click(screen.getByLabelText('GST shown separately on the invoice'));

    await waitFor(() =>
      expect(payeeBillService.preview).toHaveBeenLastCalledWith(
        expect.objectContaining({ gst_shown_separately: false, gst_amount: '2700', taxable_amount: '15000' })
      )
    );
    await waitFor(() => expect(screen.getByTestId('tds-base').textContent).toBe('₹ 17,700.00'));
  });

  it('lists each catch-up line of an earlier bill', async () => {
    payeeBillService.preview.mockResolvedValue(
      preview({
        rows: [
          ownRow(),
          ownRow({
            taxed_bill_id: 'b0',
            taxed_bill_credit_date: '2026-10-05',
            taxed_bill_invoice_number: 'INV-1',
            catch_up: true,
            amount: 40000,
            tds_amount: 4000,
          }),
        ],
        catch_up_tds: 4000,
        total_tds: 5500,
      })
    );
    renderDrawer();
    const lines = await screen.findAllByTestId('catch-up-line');
    expect(lines).toHaveLength(1);
    expect(lines[0].textContent).toContain('Catch-up for the bill of 5 Oct 2026 (INV-1)');
    expect(lines[0].textContent).toContain('₹ 4,000.00');
    expect(screen.getByTestId('total-tds').textContent).toBe('₹ 5,500.00');
  });

  it('shows the recovery carried in and carried on', async () => {
    payeeBillService.preview.mockResolvedValue(
      preview({ recovery_in: 500, recovery_applied: 500, recovery_carried: 200, net_payable: 0 })
    );
    renderDrawer();
    expect((await screen.findByTestId('recovery')).textContent).toContain('₹ 500.00 carried from the last bill');
    expect(screen.getByTestId('recovery-carried').textContent).toBe('₹ 200.00');
  });

  it('Approve shows on a draft with payroll.payee_bill.approve', async () => {
    renderDrawer();
    expect(await screen.findByTestId('btn-approve-bill')).toBeDefined();
    expect(screen.getByTestId('btn-save-bill')).toBeDefined();
  });

  it('without payroll.payee_bill.approve there is no Approve', async () => {
    vi.restoreAllMocks();
    can(['payroll.payee.read', 'payroll.payee_bill.manage']);
    renderDrawer();
    expect(await screen.findByTestId('btn-save-bill')).toBeDefined();
    expect(screen.queryByTestId('btn-approve-bill')).toBeNull();
  });

  it('a reader without manage sees the draft read-only and its saved preview', async () => {
    vi.restoreAllMocks();
    can(['payroll.payee.read']);
    payeeBillService.previewSaved.mockResolvedValue(preview());
    renderDrawer();
    expect(await screen.findByTestId('tds-preview')).toBeDefined();
    expect(payeeBillService.previewSaved).toHaveBeenCalledWith('b1');
    expect(payeeBillService.preview).not.toHaveBeenCalled();
    expect(screen.queryByTestId('btn-save-bill')).toBeNull();
    expect(screen.queryByTestId('btn-approve-bill')).toBeNull();
    expect(screen.queryByTestId('btn-cancel-bill')).toBeNull();
  });

  it('an approved bill shows the TDS fixed; Mark paid needs a reference unless cash', async () => {
    payeeBillService.get.mockResolvedValue({
      ...DRAFT,
      status: 'APPROVED',
      tds_amount: 1500,
      net_payable: 16200,
      deductions: [{ id: 'd1', ...ownRow(), deduction_date: '2026-11-10' }],
    });
    payeeBillService.markPaid.mockResolvedValue({ ...DRAFT, status: 'PAID', payment_mode: 'CASH', paid_on: '2026-11-12' });
    renderDrawer();
    expect(await screen.findByTestId('bill-deductions')).toBeDefined();
    expect(screen.queryByTestId('btn-approve-bill')).toBeNull();
    expect(payeeBillService.preview).not.toHaveBeenCalled();

    fireEvent.click(screen.getByTestId('btn-mark-paid'));
    const ok = await screen.findByTestId('btn-confirm-paid');
    expect(ok.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText('Payment reference'), { target: { value: 'UTR123' } });
    await waitFor(() => expect(screen.getByTestId('btn-confirm-paid').disabled).toBe(false));
    fireEvent.click(screen.getByTestId('btn-confirm-paid'));
    await waitFor(() =>
      expect(payeeBillService.markPaid).toHaveBeenCalledWith(
        'b1',
        expect.objectContaining({ payment_mode: 'BANK_TRANSFER', payment_reference: 'UTR123' })
      )
    );
  });

  it('Cancel sends the reason', async () => {
    payeeBillService.cancel.mockResolvedValue({ ...DRAFT, status: 'CANCELLED', cancelled_reason: 'Duplicate' });
    renderDrawer();
    fireEvent.click(await screen.findByTestId('btn-cancel-bill'));
    fireEvent.change(await screen.findByLabelText('Reason'), { target: { value: 'Duplicate' } });
    fireEvent.click(screen.getByTestId('btn-confirm-cancel'));
    await waitFor(() => expect(payeeBillService.cancel).toHaveBeenCalledWith('b1', 'Duplicate'));
  });

  it('a timesheet bill shows its period and lines read-only and sends them unchanged', async () => {
    const sheet = {
      ...DRAFT,
      source: 'TIMESHEET',
      period_from: '2026-10-01',
      period_to: '2026-10-31',
      quantity: 20,
      unit: 'HOUR',
      rate: 750,
      taxable_amount: 15000,
      lines: [
        { line_no: 1, description: 'Week 1-2', quantity: 12, unit: 'HOUR', rate: 750, amount: 9000 },
        { line_no: 2, description: 'Week 3-4', quantity: 8, unit: 'HOUR', rate: 750, amount: 6000 },
      ],
    };
    payeeBillService.get.mockResolvedValue(sheet);
    renderDrawer();
    const lines = await screen.findByTestId('bill-lines');
    expect(within(lines).getByText('Week 1-2')).toBeDefined();
    expect(screen.getByText('1 Oct 2026 to 31 Oct 2026')).toBeDefined();
    expect(screen.getByLabelText('Taxable amount').disabled).toBe(true);
    await waitFor(() =>
      expect(payeeBillService.preview).toHaveBeenCalledWith(
        expect.objectContaining({ source: 'TIMESHEET', unit: 'HOUR', quantity: '20', lines: expect.any(Array) })
      )
    );
  });

  it('a new bill is a fixed fee and opens with the GST tick on', async () => {
    render(<PayeeBillDrawer open billId={null} onClose={vi.fn()} previewDelayMs={0} />);
    expect(await screen.findByText('New bill – fixed fee')).toBeDefined();
    expect(screen.getByLabelText('GST shown separately on the invoice').checked).toBe(true);
    expect(payeeBillService.get).not.toHaveBeenCalled();
    expect(screen.queryByTestId('btn-approve-bill')).toBeNull();
  });
});

describe('toBillRequest', () => {
  it('a fixed fee sends only the taxable amount, no lines', () => {
    const body = toBillRequest(
      { payee_id: 'p1', credit_date: '2026-11-10', taxable_amount: '100000', gst_amount: '18000', gst_shown_separately: true },
      null
    );
    expect(body).toMatchObject({ source: 'FIXED_FEE', taxable_amount: '100000', gst_amount: '18000', gst_shown_separately: true });
    expect(body.lines).toBeUndefined();
  });

  it('a blank GST is sent as 0', () => {
    expect(toBillRequest({ taxable_amount: '1' }, null).gst_amount).toBe('0');
  });
});
