import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { theme } from 'antd';
import * as useCanModule from '@shell/screens';
import { SettlementList } from './SettlementList.jsx';
import { settlementService } from './settlementService.js';
import { RAW_CODE, UUID } from './settlementFixtures.js';

vi.mock('./settlementService.js', () => ({
  settlementService: { list: vi.fn() },
}));

const ROWS = [
  {
    id: '0d6f8f0a-51c4-4f8e-a1de-6a3d6d1c9b01',
    employee: { id: 'emp-1', number: 'EMP-001', name: 'Asha Rao', dateOfJoining: '2020-04-01' },
    lastWorkingDay: '2026-11-30',
    reason: 'RESIGNATION',
    salaryHeld: false,
    status: 'DRAFT',
    totals: { totalEarnings: 210000, totalDeductions: 5000, netPayable: 205000, recoverableFromEmployee: 0 },
    payRunId: null,
    createdAt: '2026-12-01T07:00:00Z',
  },
  {
    id: 's2',
    employee: { id: 'emp-2', number: 'EMP-002', name: 'Ravi Kumar', dateOfJoining: '2024-01-01' },
    lastWorkingDay: '2026-10-15',
    reason: 'TERMINATION',
    salaryHeld: true,
    status: 'APPROVED',
    totals: { totalEarnings: 1000, totalDeductions: 6000, netPayable: 0, recoverableFromEmployee: 5000 },
    payRunId: 'run-9',
    createdAt: '2026-10-20T07:00:00Z',
  },
];

const renderList = () =>
  render(
    <MemoryRouter>
      <SettlementList />
    </MemoryRouter>
  );

/** The colour as jsdom spells it once set on an element. */
function cssColor(value) {
  const probe = document.createElement('span');
  probe.style.color = value;
  return probe.style.color;
}

describe('SettlementList (W-90.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    settlementService.list.mockResolvedValue(ROWS);
  });

  it('lists settlements in words, with the count and a link to each', async () => {
    const { container } = renderList();

    const link = await screen.findByRole('link', { name: 'EMP-001 — Asha Rao' });
    expect(link.getAttribute('href')).toBe(`/payroll/settlements/${ROWS[0].id}`);
    expect(settlementService.list).toHaveBeenCalledWith(undefined);
    expect(screen.getByText('Final settlements')).toBeDefined();
    expect(screen.getByText('2')).toBeDefined();
    expect(screen.getByText('30 Nov 2026')).toBeDefined();
    expect(screen.getByText('Resignation')).toBeDefined();
    expect(screen.getByText('Termination by company')).toBeDefined();
    expect(screen.getByText('Draft')).toBeDefined();
    expect(screen.getByText('Approved')).toBeDefined();
    expect(screen.getByText('₹ 2,05,000.00')).toBeDefined();
    expect(screen.getByText('1 Dec 2026')).toBeDefined();

    // No server code and no id reaches the table.
    const table = container.querySelector('.ant-table').textContent;
    expect(table).not.toMatch(RAW_CODE);
    expect(table).not.toMatch(UUID);
  });

  it('shows what the employee owes in the warning colour, not as net payable', async () => {
    renderList();

    const cell = await screen.findByTestId('to-recover-s2');
    expect(cell.textContent).toBe('To recover ₹ 5,000.00');
    expect(cell.style.color).toBe(cssColor(theme.getDesignToken().colorWarning));
    expect(cell.style.color).not.toBe(cssColor(theme.getDesignToken().colorSuccess));
  });

  it('warns on the row of a cancelled settlement whose held salary nobody pays', async () => {
    settlementService.list.mockResolvedValue([
      { ...ROWS[0], status: 'CANCELLED', salaryHeld: true, unpaidSalaryMonth: '2026-11' },
      ROWS[1],
    ]);
    renderList();

    const warning = await screen.findByTestId(`unpaid-salary-${ROWS[0].id}`);
    expect(warning.textContent).toContain('November 2026 salary not paid');
    expect(warning.getAttribute('title')).toBe(
      'November 2026 salary was left out of the monthly run and is not paid by this settlement. Pay it with an off-cycle run or a new settlement.'
    );
    expect(warning.style.color).toBe(cssColor(theme.getDesignToken().colorWarning));
    expect(screen.queryByTestId('unpaid-salary-s2')).toBeNull();
  });

  it('asks the server again when a status is chosen', async () => {
    renderList();
    await screen.findByRole('link', { name: 'EMP-001 — Asha Rao' });

    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Status' }));
    const option = await waitFor(() => {
      const found = [...document.querySelectorAll('.ant-select-item-option')].find(
        (o) => o.textContent === 'Draft'
      );
      expect(found).toBeTruthy();
      return found;
    });
    fireEvent.click(option);

    await waitFor(() => expect(settlementService.list).toHaveBeenLastCalledWith('DRAFT'));
  });

  it('hides Start settlement without payroll.settlement.manage', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    renderList();

    await screen.findByRole('link', { name: 'EMP-001 — Asha Rao' });
    expect(screen.queryByRole('button', { name: /start settlement/i })).toBeNull();
  });

  it('shows Start settlement with the permission, and the empty text when there are none', async () => {
    settlementService.list.mockResolvedValue([]);
    renderList();

    expect(await screen.findByText('No final settlements yet. Start one when an employee is leaving.')).toBeDefined();
    expect(screen.getByRole('button', { name: /start settlement/i })).toBeDefined();
  });

  it('shows the load error with Retry, and loads again', async () => {
    settlementService.list.mockRejectedValueOnce({ status: 500, message: 'The server is busy' });
    renderList();

    expect(await screen.findByText('The server is busy')).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: /retry/i }));

    expect(await screen.findByRole('link', { name: 'EMP-001 — Asha Rao' })).toBeDefined();
    expect(settlementService.list).toHaveBeenCalledTimes(2);
  });
});
