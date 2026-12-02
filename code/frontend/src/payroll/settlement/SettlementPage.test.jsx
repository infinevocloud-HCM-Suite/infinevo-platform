import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { theme } from 'antd';
import * as useCanModule from '@shell/screens';
import { SettlementPage } from './SettlementPage.jsx';
import { SALARY_HELD_CANCEL_WARNING } from './SettlementModals.jsx';
import { settlementService } from './settlementService.js';
import { RAW_CODE, UUID, USER_ID, draftSettlement } from './settlementFixtures.js';

vi.mock('./settlementService.js', () => ({
  settlementService: {
    get: vi.fn(),
    updateHeader: vi.fn(),
    updateLine: vi.fn(),
    addLine: vi.fn(),
    deleteLine: vi.fn(),
    recalculate: vi.fn(),
    cancel: vi.fn(),
    approve: vi.fn(),
  },
}));

// Each test mounts the whole page and often a modal; on a busy machine that outlasts the default.
vi.setConfig({ testTimeout: 45000 });

const renderPage = () =>
  render(
    <MemoryRouter initialEntries={['/payroll/settlements/s1']}>
      <Routes>
        <Route path="/payroll/settlements/:id" element={<SettlementPage />} />
      </Routes>
    </MemoryRouter>
  );

function allow(...actions) {
  vi.spyOn(useCanModule, 'useCan').mockImplementation((action) => actions.includes(action));
}

function cssColor(value) {
  const probe = document.createElement('span');
  probe.style.color = value;
  return probe.style.color;
}

const line = (id) => screen.getByTestId(`settlement-line-${id}`);

describe('SettlementPage (W-90.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    allow('payroll.settlement.read', 'payroll.settlement.manage', 'payroll.settlement.approve');
    settlementService.get.mockResolvedValue(draftSettlement());
  });

  it('shows the header, the facts, the notes and every line in words', async () => {
    const { container } = renderPage();

    expect(await screen.findByRole('heading', { name: 'Asha Rao' })).toBeDefined();
    expect(settlementService.get).toHaveBeenCalledWith('s1');
    expect(screen.getByText('EMP-001 — Asha Rao')).toBeDefined();
    expect(screen.getByText('Draft')).toBeDefined();

    const summary = screen.getByTestId('settlement-summary').textContent;
    expect(summary).toContain('1 Apr 2020');
    expect(summary).toContain('30 Nov 2026');
    expect(summary).toContain('6 years 8 months');
    expect(summary).toContain('Resignation');
    expect(summary).toContain('1 Nov 2026');
    expect(summary).toContain('60 days');
    expect(summary).toContain('Paid by the monthly pay run');

    expect(screen.getByText('No notice pay is due.')).toBeDefined();
    expect(screen.getByTestId('tax-note').textContent).toContain('TDS is switched off for the company');

    // Leave encashment: the tax-free part under the amount.
    expect(line('l1').textContent).toContain('₹ 30,000.00 tax-free');
    // Gratuity: changed by HR - the drafted amount struck through, the reason and who.
    expect(line('l2').textContent).toContain('Worked out as ₹ 2,00,000.00. Changed: Agreed with the employee (by Meera Nair)');
    expect(within(line('l2')).getByText('₹ 2,00,000.00').parentElement.style.textDecoration).toBe('line-through');
    // Notice recovery: switched off, with its reason; who did it by the name the server resolved, never the account id.
    expect(within(line('l3')).getByText('Not included')).toBeDefined();
    expect(line('l3').textContent).toContain('Reason: Notice waived by the manager (by Arun Shah)');
    // The company heads the statement, and the facts say who started it.
    expect(screen.getByTestId('statement-company').textContent).toBe('Acme Technologies Pvt Ltd');
    expect(summary).toContain('Started byMeera Nair');
    expect(summary).not.toContain('Approved by');
    // The line HR added.
    expect(within(line('l4')).getByText('Added by HR')).toBeDefined();
    expect(within(line('l4')).getByText('Asset')).toBeDefined();
    expect(within(line('l1')).queryByText('Added by HR')).toBeNull();

    const text = container.textContent;
    expect(text).not.toMatch(RAW_CODE);
    expect(text).not.toMatch(UUID);
    expect(text).not.toContain(USER_ID);
  });

  it('opens the workings of a line as words, money and plain counts', async () => {
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(within(line('l1')).getByText('How this was worked out'));

    await waitFor(() => expect(within(line('l1')).getByText('Day rate rule')).toBeDefined());
    const text = line('l1').textContent;
    expect(text).toContain('(Basic + DA) ÷ 30');
    expect(text).toContain('Day rate₹ 2,000.00');
    expect(text).toContain('Days15');
    expect(text).toContain('Leave type name: Earned Leave, Days: 15, Amount: ₹ 30,000.00');
    expect(text).toContain('DeathNo');
    expect(text).not.toContain('EL,');
  });

  it('shows the monthly run that paid the last salary when the server sends it', async () => {
    settlementService.get.mockResolvedValue(
      draftSettlement({
        exitMonthSalary: { period: '2026-11', payRunId: 'run-nov', status: 'PAID', netPay: 54000 },
      })
    );
    renderPage();

    const ref = await screen.findByTestId('exit-month-salary');
    expect(ref.textContent).toContain('Nov 2026 pay run: Paid, net pay ₹ 54,000.00');
    expect(within(ref).getByRole('link', { name: 'Open pay run' }).getAttribute('href')).toBe('/payroll/runs/run-nov');
  });

  it('editing a line needs a reason when it is switched off', async () => {
    const after = draftSettlement();
    after.lines[0] = { ...after.lines[0], included: false, changeReason: 'Paid earlier' };
    settlementService.updateLine.mockResolvedValue(after);
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: 'Edit Leave encashment' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('switch'));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(
      await within(dialog).findByText('Give a reason for switching the line off or changing its amount')
    ).toBeDefined();
    expect(settlementService.updateLine).not.toHaveBeenCalled();

    fireEvent.change(within(dialog).getByLabelText('Reason'), { target: { value: 'Paid earlier' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(settlementService.updateLine).toHaveBeenCalledWith('s1', 'l1', {
        included: false,
        amount: '30000.00',
        reason: 'Paid earlier',
      })
    );
    // The screen shows the server's answer.
    await waitFor(() => expect(within(line('l1')).getByText('Not included')).toBeDefined());
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('editing a line needs a reason when the amount differs, and shows the server field errors', async () => {
    settlementService.updateLine.mockRejectedValue({
      status: 400,
      message: 'Validation failed',
      fieldErrors: { amount: 'must not be more than 10,00,000' },
    });
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: 'Edit Leave encashment' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.change(within(dialog).getByLabelText('Amount'), { target: { value: '25000' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(
      await within(dialog).findByText('Give a reason for switching the line off or changing its amount')
    ).toBeDefined();

    // Back at the worked-out amount no reason is needed.
    fireEvent.click(within(dialog).getByRole('button', { name: 'Reset to worked-out amount' }));
    await waitFor(() =>
      expect(
        within(dialog).queryByText('Give a reason for switching the line off or changing its amount')
      ).toBeNull()
    );

    fireEvent.change(within(dialog).getByLabelText('Amount'), { target: { value: '25000' } });
    fireEvent.change(within(dialog).getByLabelText('Reason'), { target: { value: 'Agreed' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(settlementService.updateLine).toHaveBeenCalledWith('s1', 'l1', {
        included: true,
        amount: '25000.00',
        reason: 'Agreed',
      })
    );
    expect(await within(dialog).findByText('Amount must not be more than 10,00,000')).toBeDefined();
  });

  it('a line that was switched off can be included again without a new reason', async () => {
    const after = draftSettlement();
    after.lines[2] = { ...after.lines[2], included: true, changeReason: null, changedBy: null };
    settlementService.updateLine.mockResolvedValue(after);
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: 'Edit Notice recovery' }));
    const dialog = await screen.findByRole('dialog');
    const include = within(dialog).getByRole('switch');
    expect(include.getAttribute('aria-checked')).toBe('false');
    fireEvent.click(include);
    fireEvent.change(within(dialog).getByLabelText('Reason'), { target: { value: '' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(settlementService.updateLine).toHaveBeenCalledWith('s1', 'l3', {
        included: true,
        amount: '20000.00',
        reason: null,
      })
    );
    await waitFor(() => expect(within(line('l3')).queryByText('Not included')).toBeNull());
  });

  it('adds a recovery with its type, amount and reason', async () => {
    settlementService.addLine.mockResolvedValue(draftSettlement());
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: /add recovery/i }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.change(within(dialog).getByLabelText('Name'), { target: { value: 'Salary advance' } });
    fireEvent.mouseDown(within(dialog).getByRole('combobox', { name: 'Recovery type' }));
    await waitFor(() => expect(document.querySelectorAll('.ant-select-item-option').length).toBe(6));
    expect([...document.querySelectorAll('.ant-select-item-option')].map((o) => o.textContent)).toEqual([
      'Advance',
      'Loan',
      'Asset',
      'Damage',
      'Excess payment',
      'Other',
    ]);
    fireEvent.click(document.querySelectorAll('.ant-select-item-option')[0]);
    fireEvent.change(within(dialog).getByLabelText('Amount'), { target: { value: '7500' } });
    fireEvent.change(within(dialog).getByLabelText('Reason'), { target: { value: 'Advance of October' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add' }));

    await waitFor(() =>
      expect(settlementService.addLine).toHaveBeenCalledWith('s1', {
        code: 'DEDUCTION_RECOVERY',
        label: 'Salary advance',
        amount: '7500.00',
        taxable: null,
        deductionType: 'ADVANCE_RECOVERY',
        reason: 'Advance of October',
      })
    );
  });

  it('adds an earning and says whether it is taxable', async () => {
    settlementService.addLine.mockResolvedValue(draftSettlement());
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: /add earning/i }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).queryByRole('combobox', { name: 'Recovery type' })).toBeNull();
    fireEvent.change(within(dialog).getByLabelText('Name'), { target: { value: 'Bonus' } });
    fireEvent.change(within(dialog).getByLabelText('Amount'), { target: { value: '10000' } });
    fireEvent.click(within(dialog).getByRole('switch'));
    fireEvent.change(within(dialog).getByLabelText('Reason'), { target: { value: 'Yearly bonus' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Add' }));

    await waitFor(() =>
      expect(settlementService.addLine).toHaveBeenCalledWith('s1', {
        code: 'OTHER_EARNING',
        label: 'Bonus',
        amount: '10000.00',
        taxable: false,
        deductionType: null,
        reason: 'Yearly bonus',
      })
    );
  });

  it('deletes only a line HR added, after a confirm', async () => {
    const after = draftSettlement();
    after.lines = after.lines.slice(0, 3);
    settlementService.deleteLine.mockResolvedValue(after);
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    expect(screen.queryByRole('button', { name: 'Delete Leave encashment' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Delete Laptop' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Delete' }));

    await waitFor(() => expect(settlementService.deleteLine).toHaveBeenCalledWith('s1', 'l4'));
    await waitFor(() => expect(screen.queryByTestId('settlement-line-l4')).toBeNull());
  });

  it('Recalculate works the lines out again and shows the answer', async () => {
    settlementService.recalculate.mockResolvedValue(draftSettlement({ notes: ['Leave balance changed.'] }));
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: /recalculate/i }));

    await waitFor(() => expect(settlementService.recalculate).toHaveBeenCalledWith('s1'));
    expect(await screen.findByText('Leave balance changed.')).toBeDefined();
  });

  it('the totals switch to the amount to recover, in the warning colour', async () => {
    settlementService.get.mockResolvedValue(
      draftSettlement({
        totals: { totalEarnings: 1000, totalDeductions: 6000, netPayable: 0, recoverableFromEmployee: 5000 },
      })
    );
    renderPage();

    const owed = await screen.findByTestId('amount-to-recover');
    expect(owed.textContent).toBe('Amount to recover from employee₹ 5,000.00');
    expect(owed.style.color).toBe(cssColor(theme.getDesignToken().colorWarning));
    expect(owed.style.color).not.toBe(cssColor(theme.getDesignToken().colorSuccess));
    const totals = screen.getByTestId('settlement-totals').textContent;
    expect(totals).toContain('Net payable₹ 0.00');
    expect(screen.queryByTestId('net-payable')).toBeNull();
  });

  it('shows net payable when nothing is owed', async () => {
    renderPage();

    const net = await screen.findByTestId('net-payable');
    expect(net.textContent).toBe('Net payable₹ 2,05,000.00');
    expect(screen.queryByTestId('amount-to-recover')).toBeNull();
  });

  it('hides Approve without payroll.settlement.approve, and the edit actions without manage', async () => {
    allow('payroll.settlement.read', 'payroll.settlement.manage');
    const first = renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });
    expect(screen.queryByRole('button', { name: /approve/i })).toBeNull();
    expect(screen.getByRole('button', { name: /cancel settlement/i })).toBeDefined();
    first.unmount();

    allow('payroll.settlement.read', 'payroll.settlement.approve');
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });
    expect(screen.getByRole('button', { name: /approve/i })).toBeDefined();
    expect(screen.queryByRole('button', { name: 'Edit Leave encashment' })).toBeNull();
    expect(screen.queryByRole('button', { name: /add earning/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /recalculate/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /edit details/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /cancel settlement/i })).toBeNull();
  });

  it('Approve says a pay run will be created, then shows the approved settlement', async () => {
    settlementService.approve.mockResolvedValue(draftSettlement({ status: 'APPROVED', payRunId: 'run-9' }));
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: /approve/i }));
    expect(
      await screen.findByText('A pay run will be created for this settlement. The lines can no longer be changed here.')
    ).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: 'Approve' }));

    await waitFor(() => expect(settlementService.approve).toHaveBeenCalledWith('s1'));
    const panel = await screen.findByTestId('pay-run-panel');
    expect(within(panel).getByRole('link', { name: 'Open pay run' }).getAttribute('href')).toBe('/payroll/runs/run-9');
  });

  it('an approved settlement shows the pay run link and no edit actions', async () => {
    settlementService.get.mockResolvedValue(draftSettlement({ status: 'APPROVED', payRunId: 'run-9' }));
    renderPage();

    const panel = await screen.findByTestId('pay-run-panel');
    expect(within(panel).getByRole('link', { name: 'Open pay run' }).getAttribute('href')).toBe('/payroll/runs/run-9');
    expect(panel.textContent).toContain(
      'Lock, compute, approve and pay this run like any other pay run. To take the settlement back, cancel that pay run.'
    );
    expect(screen.queryByRole('button', { name: /approve/i })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Edit Leave encashment' })).toBeNull();
    expect(screen.queryByRole('button', { name: /cancel settlement/i })).toBeNull();
    expect(screen.getByRole('button', { name: /print statement/i })).toBeDefined();
  });

  it('a paid settlement shows the day it was paid', async () => {
    settlementService.get.mockResolvedValue(
      draftSettlement({ status: 'PAID', payRunId: 'run-9', paidAt: '2026-12-05T10:00:00Z' })
    );
    renderPage();

    const panel = await screen.findByTestId('pay-run-panel');
    expect(panel.textContent).toContain('Paid on 5 Dec 2026.');
  });

  it('on a 409 shows the server message and reads the settlement again', async () => {
    settlementService.approve.mockRejectedValue({
      status: 409,
      code: 'CONFLICT',
      message: 'The tax figure has changed since this settlement was drafted. Recalculate and check it.',
    });
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });
    expect(settlementService.get).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: /approve/i }));
    fireEvent.click(await screen.findByRole('button', { name: 'Approve' }));

    const alert = await screen.findByTestId('settlement-conflict');
    expect(alert.textContent).toContain('The tax figure has changed since this settlement was drafted.');
    await waitFor(() => expect(settlementService.get).toHaveBeenCalledTimes(2));
  });

  it('Cancel needs a reason, and warns when the last salary was held', async () => {
    settlementService.get.mockResolvedValue(draftSettlement({ salaryHeld: true }));
    settlementService.cancel.mockResolvedValue(
      draftSettlement({ status: 'CANCELLED', cancelledAt: '2026-12-02T10:00:00Z', cancelReason: 'Started by mistake' })
    );
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: /cancel settlement/i }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByTestId('cancel-salary-held-warning').textContent).toBe(SALARY_HELD_CANCEL_WARNING);
    expect(SALARY_HELD_CANCEL_WARNING).toBe(
      "The last month's salary was held for this settlement. If the monthly pay run for that month has already moved on, that salary will stay unpaid until you start a new settlement or pay it off-cycle."
    );

    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel settlement' }));
    expect(await within(dialog).findByText('Give a reason for cancelling')).toBeDefined();
    expect(settlementService.cancel).not.toHaveBeenCalled();

    fireEvent.change(within(dialog).getByLabelText('Reason'), { target: { value: 'Started by mistake' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel settlement' }));

    await waitFor(() => expect(settlementService.cancel).toHaveBeenCalledWith('s1', 'Started by mistake'));
    expect(await screen.findByText('Cancelled on 2 Dec 2026')).toBeDefined();
    expect(screen.getByText('Reason: Started by mistake')).toBeDefined();
  });

  it('a cancelled settlement whose held salary nobody pays says which month, and what to do', async () => {
    settlementService.get.mockResolvedValue(
      draftSettlement({
        status: 'CANCELLED',
        salaryHeld: true,
        cancelledAt: '2026-12-02T10:00:00Z',
        cancelReason: 'Stays on',
        unpaidSalaryMonth: '2026-11',
      })
    );
    renderPage();

    const warning = await screen.findByTestId('unpaid-salary-warning');
    expect(warning.textContent).toBe(
      'November 2026 salary was left out of the monthly run and is not paid by this settlement. Pay it with an off-cycle run or a new settlement.'
    );
  });

  it('shows no unpaid-salary warning when the server names no month', async () => {
    settlementService.get.mockResolvedValue(
      draftSettlement({ status: 'CANCELLED', cancelledAt: '2026-12-02T10:00:00Z', cancelReason: 'Stays on' })
    );
    renderPage();

    expect(await screen.findByText('Cancelled on 2 Dec 2026')).toBeDefined();
    expect(screen.queryByTestId('unpaid-salary-warning')).toBeNull();
  });

  it('Edit details sends the same fields as the start form, without changing the employee', async () => {
    settlementService.updateHeader.mockResolvedValue(draftSettlement({ salaryHeld: true }));
    renderPage();
    await screen.findByRole('heading', { name: 'Asha Rao' });

    fireEvent.click(screen.getByRole('button', { name: /edit details/i }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).queryByLabelText('Employee')).toBeNull();
    fireEvent.click(within(dialog).getByRole('switch'));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(settlementService.updateHeader).toHaveBeenCalledWith('s1', {
        employeeId: 'emp-1',
        lastWorkingDay: '2026-11-30',
        noticeGivenOn: '2026-11-01',
        reason: 'RESIGNATION',
        requiredNoticeDays: null,
        salaryHeld: true,
      })
    );
  });

  it('shows the load error with Retry', async () => {
    settlementService.get.mockRejectedValueOnce({ status: 500, message: 'The server is busy' });
    renderPage();

    expect(await screen.findByText('The server is busy')).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: /retry/i }));

    expect(await screen.findByRole('heading', { name: 'Asha Rao' })).toBeDefined();
  });
});
