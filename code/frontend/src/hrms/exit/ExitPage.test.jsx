import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { ExitPage } from './ExitPage.jsx';
import { exitService } from './exitService.js';
import { exitFixture } from './exitFixtures.js';

configure({ asyncUtilTimeout: 20000 });

const held = { actions: new Set() };
vi.mock('@shell/screens', () => ({
  useCan: (action) => held.actions.has(action),
  NotFound: () => <div>Page not found</div>,
}));

vi.mock('@shared/ui/msgHelper.js', () => ({ successMsg: vi.fn(), errorMsg: vi.fn() }));

vi.mock('./exitService.js', () => ({
  exitService: {
    get: vi.fn(),
    agree: vi.fn(),
    confirm: vi.fn(),
    update: vi.fn(),
    cancel: vi.fn(),
    markLeft: vi.fn(),
    updateClearance: vi.fn(),
  },
}));

const HR = ['hrms.exit.read', 'hrms.exit.manage'];
const MANAGER = ['hrms.exit.approve'];
/** What the server tells someone with only hrms.exit.approve: no HR action. */
const MANAGER_FLAGS = { canAgree: false, canConfirm: false, canChange: false, canCancel: false };

const renderPage = (state) =>
  render(
    <MemoryRouter initialEntries={[{ pathname: '/hrms/exits/exit-1', state }]}>
      <Routes>
        <Route path="/hrms/exits/:id" element={<ExitPage />} />
        <Route path="/hrms/exits/:id/letters/:kind" element={<div>Letter page</div>} />
      </Routes>
    </MemoryRouter>
  );

describe('ExitPage (W-103.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    held.actions = new Set(HR);
  });

  it('shows the leaver, the stage, the steps, the clearance and why each letter is not ready', async () => {
    exitService.get.mockResolvedValue(exitFixture());
    renderPage();
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
    expect(exitService.get).toHaveBeenCalledWith('exit-1');
    expect(screen.getByText('Confirmed')).toBeDefined();
    expect(screen.getByText(/Ravi Kumar agreed/)).toBeDefined();
    expect(screen.getByText(/Confirmed by Neha Shah/)).toBeDefined();
    expect(screen.getByText('Clearance: 1 of 2 done')).toBeDefined();
    expect(screen.getByText('Work handed over')).toBeDefined();
    expect(screen.getByText(/ready from the last working day/)).toBeDefined();
    expect(screen.getByText('Mark as left from 11 Dec 2026.')).toBeDefined();
    expect(screen.getByRole('button', { name: 'Mark as left' }).disabled).toBe(true);
    expect(screen.getByText('Payroll starts the final settlement.')).toBeDefined();
  });

  it('HR ticks a pending item; a done item can be reopened', async () => {
    exitService.get.mockResolvedValue(exitFixture());
    exitService.updateClearance.mockResolvedValue(exitFixture({ clearancePending: 0 }));
    renderPage();
    await waitFor(() => expect(screen.getByText('Work handed over')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: 'Done' }));
    await waitFor(() => expect(exitService.updateClearance).toHaveBeenCalledWith('exit-1', 'c-2', 'DONE'));
    expect(screen.getAllByRole('button', { name: 'Reopen' }).length).toBeGreaterThan(0);
  });

  it('HR waives with a reason', async () => {
    exitService.get.mockResolvedValue(exitFixture());
    exitService.updateClearance.mockResolvedValue(exitFixture());
    renderPage();
    await waitFor(() => expect(screen.getByText('Work handed over')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: 'Waive' }));
    const reason = await waitFor(() => screen.getByLabelText('Reason'));
    fireEvent.change(reason, { target: { value: 'Worked remotely' } });
    fireEvent.click(screen.getAllByRole('button', { name: 'Waive' }).at(-1));
    await waitFor(() =>
      expect(exitService.updateClearance).toHaveBeenCalledWith('exit-1', 'c-2', 'WAIVED', 'Worked remotely')
    );
  });

  it('a due exit offers Mark as left and HR confirms it', async () => {
    exitService.get.mockResolvedValue(exitFixture({ canMarkAsLeft: true }));
    exitService.markLeft.mockResolvedValue(exitFixture({ status: 'LEFT', leftAt: '2026-12-11T05:00:00Z' }));
    renderPage();
    await waitFor(() => expect(screen.getByTestId('mark-left-due')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: 'Mark as left' }));
    const ok = await waitFor(() => {
      const buttons = [...document.querySelectorAll('.ant-modal-confirm-btns button')];
      const found = buttons.find((b) => b.textContent === 'Mark as left');
      expect(found).toBeTruthy();
      return found;
    });
    fireEvent.click(ok);
    await waitFor(() => expect(exitService.markLeft).toHaveBeenCalledWith('exit-1'));
  });

  it('HR confirms a resignation waiting for HR with the last day on it', async () => {
    exitService.get.mockResolvedValue(exitFixture({ status: 'WAITING_HR', clearance: [], clearanceTotal: 0 }));
    exitService.confirm.mockResolvedValue(exitFixture());
    renderPage();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm exit' })).toBeDefined());
    expect(screen.getByText('The clearance list starts when HR confirms the exit.')).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm exit' }));
    await waitFor(() => expect(document.querySelector('.ant-modal')).toBeTruthy());
    fireEvent.click(screen.getAllByRole('button', { name: 'Confirm exit' }).at(-1));
    await waitFor(() =>
      expect(exitService.confirm).toHaveBeenCalledWith('exit-1', {
        lastWorkingDay: '2026-12-10',
        requiredNoticeDays: 30,
        note: null,
      })
    );
  });

  it('the manager agrees; sees no HR action and no letters', async () => {
    held.actions = new Set(MANAGER);
    exitService.get.mockResolvedValue(
      exitFixture({ ...MANAGER_FLAGS, canAgree: true, status: 'SUBMITTED', clearance: [], clearanceTotal: 0 })
    );
    exitService.agree.mockResolvedValue(exitFixture({ status: 'WAITING_HR' }));
    renderPage({ from: '/approvals' });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Agree' })).toBeDefined());
    expect(screen.queryByRole('button', { name: 'Confirm exit' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Cancel exit' })).toBeNull();
    expect(screen.queryByTestId('exit-letters')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Agree' }));
    await waitFor(() => expect(document.querySelector('.ant-modal')).toBeTruthy());
    fireEvent.click(screen.getAllByRole('button', { name: 'Agree' }).at(-1));
    await waitFor(() =>
      expect(exitService.agree).toHaveBeenCalledWith('exit-1', { lastWorkingDay: '2026-12-10', note: null })
    );
  });

  it('Agree follows the server: holding hrms.exit.approve without being the approver shows no Agree', async () => {
    held.actions = new Set(MANAGER);
    exitService.get.mockResolvedValue(
      exitFixture({ ...MANAGER_FLAGS, status: 'SUBMITTED', clearance: [], clearanceTotal: 0 })
    );
    renderPage();
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
    expect(screen.queryByRole('button', { name: 'Agree' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Confirm exit' })).toBeNull();
  });

  it('HR actions follow the server flags too: none offered when the server says no', async () => {
    exitService.get.mockResolvedValue(exitFixture({ status: 'WAITING_HR', ...MANAGER_FLAGS }));
    renderPage();
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
    expect(screen.queryByRole('button', { name: 'Confirm exit' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Cancel exit' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Agree' })).toBeNull();
  });

  it('a payroll officer gets the start link; a paid settlement is shown with its day; a ready letter opens', async () => {
    held.actions = new Set([...HR, 'payroll.settlement.manage']);
    exitService.get.mockResolvedValueOnce(exitFixture());
    const { unmount } = renderPage();
    await waitFor(() => expect(screen.getByText('Start final settlement')).toBeDefined());
    expect(screen.getByText('Start final settlement').closest('a').getAttribute('href')).toBe(
      '/payroll/settlements/new?employeeId=emp-1'
    );
    unmount();

    exitService.get.mockResolvedValueOnce(
      exitFixture({
        status: 'LEFT',
        settlement: { status: 'PAID', lastWorkingDay: '2026-12-10', paidOn: '2026-12-20' },
        letters: [
          { kind: 'EXPERIENCE', available: true, notReadyReason: null, issuedOn: null },
          { kind: 'RELIEVING', available: true, notReadyReason: null, issuedOn: null },
        ],
      })
    );
    renderPage();
    await waitFor(() => expect(screen.getByText('Paid')).toBeDefined());
    expect(screen.getByText('Paid on 20 Dec 2026')).toBeDefined();
    fireEvent.click(screen.getByText('Open relieving letter'));
    await waitFor(() => expect(screen.getByText('Letter page')).toBeDefined());
  });

  it('a settlement on another day is warned about; a 404 is Not found', async () => {
    exitService.get.mockResolvedValueOnce(exitFixture({ settlementWarning: 'The final settlement uses 5 Dec 2026' }));
    const { unmount } = renderPage();
    await waitFor(() => expect(screen.getByText('The final settlement uses 5 Dec 2026')).toBeDefined());
    unmount();
    exitService.get.mockRejectedValueOnce({ status: 404, message: 'No exit' });
    renderPage();
    await waitFor(() => expect(screen.getByText('Page not found')).toBeDefined());
  });
});
