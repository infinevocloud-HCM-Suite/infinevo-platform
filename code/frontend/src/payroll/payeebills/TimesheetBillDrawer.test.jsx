import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { configure, render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import dayjs from 'dayjs';
import {
  TimesheetBillDrawer,
  billableFromTimesheet,
  lastCalendarMonth,
  toTimesheetRequest,
} from './TimesheetBillDrawer.jsx';
import { payeeBillService } from './payeeBillService.js';
import { payeeService } from '../payees/payeeService.js';

vi.mock('./payeeBillService.js', () => ({
  payeeBillService: {
    timesheetHours: vi.fn(),
    previewFromTimesheet: vi.fn(),
    createFromTimesheet: vi.fn(),
  },
}));

vi.mock('../payees/payeeService.js', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, payeeService: { list: vi.fn() } };
});

const PAYEES = [
  { id: 'p1', name: 'Meera Iyer', payee_type: 'LINKED', employee_id: 'e1', fee_basis: 'HOURLY', fee_rate: 2000, status: 'ACTIVE' },
  { id: 'p2', name: 'Ravi Daily', payee_type: 'LINKED', employee_id: 'e2', fee_basis: 'DAILY', fee_rate: 8000, status: 'ACTIVE' },
  { id: 'p3', name: 'ABC Caterers', payee_type: 'OUTSIDE', employee_id: null, fee_basis: 'HOURLY', fee_rate: 500, status: 'ACTIVE' },
  { id: 'p4', name: 'Fixed Fee Fiona', payee_type: 'LINKED', employee_id: 'e4', fee_basis: 'FIXED', fee_rate: 50000, status: 'ACTIVE' },
  { id: 'p5', name: 'No Rate Nikhil', payee_type: 'LINKED', employee_id: 'e5', fee_basis: 'HOURLY', fee_rate: null, status: 'ACTIVE' },
  { id: 'p6', name: 'Closed Kiran', payee_type: 'LINKED', employee_id: 'e6', fee_basis: 'HOURLY', fee_rate: 1000, status: 'CLOSED' },
];

// The spec's "by hand" case: 16 approved, 8 pending, ₹2,000 an hour → ₹32,000.
const HOURS = {
  payee_id: 'p1',
  payee_name: 'Meera Iyer',
  from: '2026-11-01',
  to: '2026-11-30',
  fee_basis: 'HOURLY',
  unit: 'HOUR',
  rate: 2000,
  approved_hours: 16,
  days_worked: 2,
  pending_hours: 8,
  by_project: [
    { project_id: 'pr1', project_name: 'Apollo', hours: 8 },
    { project_id: 'pr2', project_name: 'Hermes', hours: 8 },
  ],
  already_billed_hours: 0,
  already_billed_days: 0,
  already_billed_amount: 0,
  new_hours: 16,
  new_days: 2,
  quantity: 16,
  amount: 32000,
  lines: [],
  can_bill: true,
  blocked_reason: null,
  warnings: ['8 hours are still waiting for approval and are not billed.'],
};

const TDS = {
  base: 32000,
  rows: [{ catch_up: false, amount: 32000, rate_percent: 10, tds_amount: 3200, reason: 'COMPANY_RATE' }],
  threshold_rule: 'NONE',
  bill_tds: 3200,
  catch_up_tds: 0,
  total_tds: 3200,
  net_payable: 28800,
  warnings: [],
};

configure({ asyncUtilTimeout: 5000 });

const renderDrawer = (props = {}) =>
  render(<TimesheetBillDrawer open onClose={vi.fn()} previewDelayMs={0} {...props} />);

async function choosePayee(name) {
  fireEvent.mouseDown(await screen.findByRole('combobox', { name: 'Payee' }));
  fireEvent.click(await screen.findByText(name, { selector: '.ant-select-item-option-content' }));
}

describe('TimesheetBillDrawer (W-125.9)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    payeeService.list.mockResolvedValue(PAYEES);
    payeeBillService.timesheetHours.mockResolvedValue(HOURS);
    payeeBillService.previewFromTimesheet.mockResolvedValue(TDS);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('offers only active linked payees with an hourly or daily rate', async () => {
    renderDrawer();
    await waitFor(() => expect(payeeService.list).toHaveBeenCalledWith({ status: 'ACTIVE' }));
    fireEvent.mouseDown(await screen.findByRole('combobox', { name: 'Payee' }));
    const options = await screen.findAllByRole('option');
    const names = Array.from(document.querySelectorAll('.ant-select-item-option-content')).map((n) => n.textContent);
    expect(names).toEqual(['Meera Iyer', 'Ravi Daily']);
    expect(options.length).toBeGreaterThan(0);
    expect(billableFromTimesheet(PAYEES).map((p) => p.id)).toEqual(['p1', 'p2']);
  });

  it('reads last calendar month by default and shows hours by project, the pending warning and the amount', async () => {
    renderDrawer();
    await choosePayee('Meera Iyer');

    const [start, end] = lastCalendarMonth();
    await waitFor(() =>
      expect(payeeBillService.timesheetHours).toHaveBeenCalledWith(
        'p1',
        start.format('YYYY-MM-DD'),
        end.format('YYYY-MM-DD')
      )
    );
    const table = await screen.findByTestId('hours-by-project');
    expect(within(table).getByText('Apollo')).toBeDefined();
    expect(within(table).getByText('Hermes')).toBeDefined();
    expect(screen.getByTestId('approved-hours').textContent).toBe('16');
    expect(screen.getByTestId('timesheet-warnings').textContent).toContain('8 hours are still waiting for approval');
    expect(screen.getByTestId('timesheet-amount').textContent).toBe('₹ 32,000.00');
    expect(screen.getByText('₹ 2,000.00 an hour')).toBeDefined();
    expect(screen.queryByTestId('timesheet-blocked')).toBeNull();

    // TDS from W-125.7's preview, through the timesheet preview endpoint.
    expect(await screen.findByTestId('tds-preview')).toBeDefined();
    expect(screen.getByTestId('total-tds').textContent).toBe('₹ 3,200.00');
    expect(payeeBillService.previewFromTimesheet).toHaveBeenCalledWith(
      expect.objectContaining({ payee_id: 'p1', from: start.format('YYYY-MM-DD'), gst_shown_separately: true })
    );
  });

  it('shows what is already billed and the blocked reason, and offers no Create', async () => {
    payeeBillService.timesheetHours.mockResolvedValue({
      ...HOURS,
      already_billed_hours: 16,
      already_billed_amount: 32000,
      new_hours: 0,
      quantity: 0,
      amount: 0,
      can_bill: false,
      blocked_reason: 'Nothing new to bill',
      warnings: ['16 hours of this period are already on a bill.'],
    });
    renderDrawer();
    await choosePayee('Meera Iyer');

    expect((await screen.findByTestId('timesheet-blocked')).textContent).toContain('Nothing new to bill');
    expect(screen.getByTestId('already-billed').textContent).toContain('16 hours');
    expect(screen.getByTestId('btn-create-timesheet-bill').disabled).toBe(true);
    expect(payeeBillService.previewFromTimesheet).not.toHaveBeenCalled();
  });

  it('a payee error from the hours read is shown in words', async () => {
    payeeBillService.timesheetHours.mockRejectedValue({
      status: 400,
      message: 'Validation failed',
      fieldErrors: { payee_id: 'Set an hourly or daily rate on the payee first' },
    });
    renderDrawer();
    await choosePayee('Meera Iyer');
    expect(await screen.findByText('Set an hourly or daily rate on the payee first')).toBeDefined();
    expect(screen.getByTestId('btn-create-timesheet-bill').disabled).toBe(true);
  });

  it('without HRMS it says timesheets are not available and tells the page', async () => {
    payeeBillService.timesheetHours.mockRejectedValue({ status: 409, message: 'Timesheets are not available' });
    const onUnavailable = vi.fn();
    renderDrawer({ onUnavailable });
    await choosePayee('Meera Iyer');
    expect(await screen.findByTestId('timesheets-unavailable')).toBeDefined();
    expect(screen.queryByTestId('btn-create-timesheet-bill')).toBeNull();
    expect(onUnavailable).toHaveBeenCalled();
  });

  it('Create posts the payee, period and bill details and hands the saved bill back', async () => {
    const saved = { id: 'b9', source: 'TIMESHEET', status: 'DRAFT' };
    payeeBillService.createFromTimesheet.mockResolvedValue(saved);
    const onCreated = vi.fn();
    renderDrawer({ onCreated });
    await choosePayee('Meera Iyer');
    await screen.findByTestId('timesheet-amount');

    fireEvent.change(screen.getByLabelText('Invoice number'), { target: { value: 'INV-9' } });
    fireEvent.change(screen.getByLabelText('Credit date'), { target: { value: '2026-12-05' } });
    const create = screen.getByTestId('btn-create-timesheet-bill');
    await waitFor(() => expect(create.disabled).toBe(false));
    fireEvent.click(create);

    const [start, end] = lastCalendarMonth();
    await waitFor(() =>
      expect(payeeBillService.createFromTimesheet).toHaveBeenCalledWith({
        payee_id: 'p1',
        from: start.format('YYYY-MM-DD'),
        to: end.format('YYYY-MM-DD'),
        credit_date: '2026-12-05',
        invoice_number: 'INV-9',
        gst_amount: '0',
        gst_shown_separately: true,
        description: null,
      })
    );
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith(saved));
  });

  it('a refused create shows the server words', async () => {
    payeeBillService.createFromTimesheet.mockRejectedValue({
      status: 409,
      message: 'This period overlaps a timesheet bill of 1 Nov 2026 to 15 Nov 2026',
    });
    const onCreated = vi.fn();
    renderDrawer({ onCreated });
    await choosePayee('Meera Iyer');
    await screen.findByTestId('timesheet-amount');
    fireEvent.click(screen.getByTestId('btn-create-timesheet-bill'));
    expect(await screen.findByText(/overlaps a timesheet bill/)).toBeDefined();
    expect(onCreated).not.toHaveBeenCalled();
  });
});

describe('helpers', () => {
  it('last calendar month runs first to last day of the month before', () => {
    const [from, to] = lastCalendarMonth(dayjs('2026-03-15'));
    expect(from.format('YYYY-MM-DD')).toBe('2026-02-01');
    expect(to.format('YYYY-MM-DD')).toBe('2026-02-28');
  });

  it('the request drops blanks and keeps GST shown separately by default', () => {
    expect(
      toTimesheetRequest({ payee_id: 'p1', period: [dayjs('2026-11-01'), dayjs('2026-11-30')], invoice_number: '  ' })
    ).toEqual({
      payee_id: 'p1',
      from: '2026-11-01',
      to: '2026-11-30',
      credit_date: null,
      invoice_number: null,
      gst_amount: '0',
      gst_shown_separately: true,
      description: null,
    });
  });
});
