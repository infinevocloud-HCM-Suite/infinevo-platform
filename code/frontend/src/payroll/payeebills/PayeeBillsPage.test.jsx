import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { configure, render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import * as useCanModule from '@shell/screens';
import { PayeeBillsPage } from './PayeeBillsPage.jsx';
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
    timesheetHours: vi.fn(),
    previewFromTimesheet: vi.fn(),
    createFromTimesheet: vi.fn(),
  },
}));

vi.mock('../payees/payeeService.js', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    payeeService: { list: vi.fn(), kinds: vi.fn(), certificates: vi.fn() },
  };
});

const BILLS = [
  {
    id: 'b1',
    payee_id: 'p1',
    payee_name: 'Meera Iyer',
    kind_code: 'PROFESSIONAL_FEES',
    kind_name: 'Professional fees',
    source: 'FIXED_FEE',
    invoice_number: 'INV-1',
    credit_date: '2026-10-05',
    total_amount: 40000,
    tds_amount: 0,
    net_payable: 40000,
    status: 'PAID',
    caught_up_by_bill_id: 'b2',
  },
  {
    id: 'b2',
    payee_id: 'p1',
    payee_name: 'Meera Iyer',
    kind_code: 'PROFESSIONAL_FEES',
    kind_name: 'Professional fees',
    source: 'TIMESHEET',
    invoice_number: null,
    credit_date: '2026-11-10',
    total_amount: 15000,
    tds_amount: 5500,
    net_payable: 9500,
    status: 'APPROVED',
  },
];

const renderPage = () =>
  render(
    <MemoryRouter>
      <PayeeBillsPage />
    </MemoryRouter>
  );

// antd drawers and the debounced preview are slow to mount when the whole suite runs at once.
configure({ asyncUtilTimeout: 5000 });

describe('PayeeBillsPage (W-125.7)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    payeeBillService.list.mockResolvedValue(BILLS);
    payeeBillService.deductions.mockResolvedValue([]);
    payeeService.list.mockResolvedValue([{ id: 'p1', name: 'Meera Iyer', default_kind_code: 'PROFESSIONAL_FEES' }]);
    payeeService.kinds.mockResolvedValue(FALLBACK_KINDS);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists bills with payee, kind, source, amounts and status tags', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByText('INV-1')).toBeDefined());

    const first = screen.getByText('INV-1').closest('tr');
    expect(within(first).getByText('Meera Iyer')).toBeDefined();
    expect(within(first).getByText('Professional fees')).toBeDefined();
    expect(within(first).getByText('Fixed fee')).toBeDefined();
    expect(within(first).getAllByText('₹ 40,000.00')).toHaveLength(2);
    expect(within(first).getByText('Paid')).toBeDefined();
    expect(within(first).getByText('Caught up')).toBeDefined();

    const second = screen.getByTestId('open-bill-b2').closest('tr');
    expect(within(second).getByText('Timesheet')).toBeDefined();
    expect(within(second).getByText('₹ 5,500.00')).toBeDefined();
    expect(within(second).getByText('Approved')).toBeDefined();
  });

  it('opens on the current tax year and reloads with a status filter', async () => {
    renderPage();
    await waitFor(() => expect(payeeBillService.list).toHaveBeenCalledTimes(1));
    expect(payeeBillService.list.mock.calls[0][0].financial_year).toMatch(/^\d{4}-\d{4}$/);

    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Status' }));
    fireEvent.click(await screen.findByText('Approved', { selector: '.ant-select-item-option-content' }));

    await waitFor(() =>
      expect(payeeBillService.list).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'APPROVED' }))
    );
  });

  it('New bill is a menu: Fixed fee opens the bill drawer, Opening entry its own', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByText('INV-1')).toBeDefined());

    fireEvent.click(screen.getByTestId('btn-new-bill'));
    fireEvent.click(await screen.findByText('Fixed fee', { selector: '.ant-dropdown-menu-title-content' }));
    expect(await screen.findByText('New bill – fixed fee')).toBeDefined();

    fireEvent.click(screen.getByTestId('btn-new-bill'));
    fireEvent.click(await screen.findByText('Opening entry', { selector: '.ant-dropdown-menu-title-content' }));
    expect(await screen.findByTestId('btn-save-opening')).toBeDefined();
  });

  it('W-125.9: From timesheet sits between Fixed fee and the divider and opens its drawer', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByText('INV-1')).toBeDefined());

    fireEvent.click(screen.getByTestId('btn-new-bill'));
    const entry = await screen.findByText('From timesheet', { selector: '.ant-dropdown-menu-title-content' });
    const texts = Array.from(document.querySelectorAll('.ant-dropdown-menu > li')).map((li) =>
      li.classList.contains('ant-dropdown-menu-item-divider') ? '---' : li.textContent
    );
    expect(texts).toEqual(['Fixed fee', 'From timesheet', '---', 'Opening entry']);

    fireEvent.click(entry);
    expect(await screen.findByText('New bill – from timesheet')).toBeDefined();
  });

  it('W-125.9: once the hours answer "Timesheets are not available" the entry is hidden', async () => {
    payeeService.list.mockResolvedValue([
      { id: 'p1', name: 'Meera Iyer', payee_type: 'LINKED', employee_id: 'e1', fee_basis: 'HOURLY', fee_rate: 2000, status: 'ACTIVE' },
    ]);
    payeeBillService.timesheetHours.mockRejectedValue({ status: 409, code: 'CONFLICT', message: 'Timesheets are not available' });
    renderPage();
    await waitFor(() => expect(screen.getByText('INV-1')).toBeDefined());

    fireEvent.click(screen.getByTestId('btn-new-bill'));
    fireEvent.click(await screen.findByText('From timesheet', { selector: '.ant-dropdown-menu-title-content' }));
    fireEvent.mouseDown(await screen.findByRole('combobox', { name: 'Payee' }));
    fireEvent.click(await screen.findByText('Meera Iyer', { selector: '.ant-select-item-option-content' }));

    expect(await screen.findByTestId('timesheets-unavailable')).toBeDefined();
    expect(screen.queryByTestId('btn-create-timesheet-bill')).toBeNull();

    fireEvent.click(screen.getByTestId('btn-new-bill'));
    await screen.findAllByText('Fixed fee', { selector: '.ant-dropdown-menu-title-content' });
    expect(screen.queryByText('From timesheet', { selector: '.ant-dropdown-menu-title-content' })).toBeNull();
  });

  it('without payroll.payee_bill.manage there is no New bill', async () => {
    useCanModule.useCan.mockImplementation((action) => action === 'payroll.payee.read');
    renderPage();
    await waitFor(() => expect(screen.getByText('INV-1')).toBeDefined());
    expect(screen.queryByTestId('btn-new-bill')).toBeNull();
    expect(useCanModule.useCan).toHaveBeenCalledWith('payroll.payee_bill.manage');
  });

  it('a row opens its bill in the drawer', async () => {
    payeeBillService.get.mockResolvedValue({ ...BILLS[1], lines: [], deductions: [] });
    renderPage();
    fireEvent.click(await screen.findByTestId('open-bill-b2'));
    await waitFor(() => expect(payeeBillService.get).toHaveBeenCalledWith('b2'));
  });

  it('carries no page header or tabs of its own: Payees and bills holds them', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByText('INV-1')).toBeDefined());
    expect(screen.queryAllByRole('heading')).toHaveLength(0);
    expect(screen.queryAllByRole('tab')).toHaveLength(0);
    expect(screen.getByTestId('tab-count').textContent).toBe('2 bills');
  });

  it('a failed read shows the error with Retry', async () => {
    payeeBillService.list.mockRejectedValueOnce({ status: 500, message: 'The server is busy' });
    renderPage();
    expect(await screen.findByText('The server is busy')).toBeDefined();
    expect(screen.getByRole('button', { name: /Retry/ })).toBeDefined();
  });
});
