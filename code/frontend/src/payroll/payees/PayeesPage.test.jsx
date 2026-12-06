import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import * as useCanModule from '@shell/screens';
import { PayeesPage } from './PayeesPage.jsx';
import { payeeService, FALLBACK_KINDS } from './payeeService.js';

vi.mock('./payeeService.js', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    payeeService: {
      list: vi.fn(),
      get: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
      close: vi.fn(),
      reopen: vi.fn(),
      certificates: vi.fn(),
      addCertificate: vi.fn(),
      updateCertificate: vi.fn(),
      retireCertificate: vi.fn(),
      kinds: vi.fn(),
    },
  };
});

vi.mock('../claims/claimService.js', () => ({
  claimService: { searchEmployees: vi.fn().mockResolvedValue([]), getEmployee: vi.fn() },
}));

const ROWS = [
  {
    id: 'p1',
    payee_type: 'LINKED',
    employee_number: 'C-001',
    name: 'Meera Iyer',
    default_kind_code: 'PROFESSIONAL_FEES',
    default_kind_name: 'Professional fees',
    pan_status: 'VALID',
    own_rate_percent: null,
    status: 'ACTIVE',
  },
  {
    id: 'p2',
    payee_type: 'OUTSIDE',
    name: 'ABC Caterers',
    legal_name: 'ABC Caterers',
    default_kind_code: 'CONTRACTOR_OTHER',
    default_kind_name: 'Contractor – firm, company or other',
    pan_status: 'MISSING',
    own_rate_percent: 1.5,
    status: 'CLOSED',
    closed_on: '2027-03-31',
  },
];

const renderPage = () =>
  render(
    <MemoryRouter>
      <PayeesPage />
    </MemoryRouter>
  );

describe('PayeesPage (W-125.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    payeeService.list.mockResolvedValue(ROWS);
    payeeService.kinds.mockResolvedValue(FALLBACK_KINDS);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('lists name, type, kind, PAN status, own rate and status, active payees first', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByText('Meera Iyer')).toBeDefined());

    expect(payeeService.list).toHaveBeenCalledWith(expect.objectContaining({ status: 'ACTIVE' }));
    const linked = screen.getByText('Meera Iyer').closest('tr');
    expect(within(linked).getByText('Linked person')).toBeDefined();
    expect(within(linked).getByText('Professional fees')).toBeDefined();
    expect(within(linked).getByText('PAN valid')).toBeDefined();
    expect(within(linked).getByText('Company rate')).toBeDefined();
    expect(within(linked).getByText('Active')).toBeDefined();

    const outside = screen.getByText('ABC Caterers').closest('tr');
    expect(within(outside).getByText('Outside')).toBeDefined();
    expect(within(outside).getByText('No PAN')).toBeDefined();
    expect(within(outside).getByText('1.50%')).toBeDefined();
    expect(within(outside).getByText(/Closed from/)).toBeDefined();
  });

  it('the PAN status tag shows inoperative in orange', async () => {
    payeeService.list.mockResolvedValue([{ ...ROWS[0], pan_status: 'INOPERATIVE' }]);
    renderPage();
    const tag = await screen.findByText('PAN inoperative');
    expect(tag.className).toContain('orange');
  });

  it('a PAN status filter reloads the list with it', async () => {
    renderPage();
    await waitFor(() => expect(payeeService.list).toHaveBeenCalledTimes(1));

    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'PAN status' }));
    fireEvent.click(await screen.findByText('No PAN', { selector: '.ant-select-item-option-content' }));

    await waitFor(() =>
      expect(payeeService.list).toHaveBeenLastCalledWith(expect.objectContaining({ pan_status: 'MISSING' }))
    );
  });

  it('New payee shows with payroll.payee.manage and opens an empty drawer', async () => {
    renderPage();
    await waitFor(() => expect(screen.getByText('Meera Iyer')).toBeDefined());

    fireEvent.click(screen.getByTestId('btn-new-payee'));
    expect(await screen.findByLabelText('Legal name')).toBeDefined();
    expect(screen.getAllByText('New payee').length).toBe(2);
    expect(useCanModule.useCan).toHaveBeenCalledWith('payroll.payee.manage');
  });

  it('without payroll.payee.manage there is no New payee button', async () => {
    useCanModule.useCan.mockReturnValue(false);
    renderPage();
    await waitFor(() => expect(screen.getByText('Meera Iyer')).toBeDefined());
    expect(screen.queryByTestId('btn-new-payee')).toBeNull();
  });

  it('a failed read shows the error with Retry', async () => {
    payeeService.list.mockRejectedValueOnce({ status: 500, message: 'The server is busy' });
    renderPage();
    expect(await screen.findByText('The server is busy')).toBeDefined();
    expect(screen.getByRole('button', { name: /Retry/ })).toBeDefined();
  });
});
