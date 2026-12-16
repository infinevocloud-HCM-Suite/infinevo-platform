import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import dayjs from 'dayjs';
import { Modal } from 'antd';
import { RunPage, isPaidOnAllowed } from './RunPage.jsx';
import payrunReducer from './payrunSlice.js';
import { payrunService } from './payrunService.js';
import { pfEcrService } from './pfEcrService.js';
import * as useCanModule from '@shell/screens';
import { formatMoney } from '@shared/ui/format.js';

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

vi.mock('./bankFileService.js', () => ({
  bankFileService: {
    templates: vi.fn().mockResolvedValue([]),
    history: vi.fn().mockResolvedValue([]),
    preview: vi.fn(),
    generate: vi.fn(),
    download: vi.fn(),
  },
  saveBlob: vi.fn(),
}));

vi.mock('./pfEcrService.js', () => ({
  pfEcrService: { getPreview: vi.fn(), downloadFile: vi.fn() },
}));

vi.mock('./payrunService.js', () => ({
  payrunService: {
    get: vi.fn(),
    compute: vi.fn(),
    changes: vi.fn().mockResolvedValue({ items: [], total_count: 0, computed_at: null }),
    checks: vi.fn().mockResolvedValue({ checks: [] }),
    refresh: vi.fn(),
    refreshScheduledEarnings: vi.fn(),
    lock: vi.fn(),
    cancel: vi.fn(),
    approve: vi.fn(),
    pay: vi.fn(),
    export: vi.fn().mockResolvedValue(new Blob(['fake-excel-content'])),
    downloadEsiReturn: vi.fn().mockResolvedValue(new Blob(['fake-esi-content'])),
    downloadPtReturn: vi.fn().mockResolvedValue(new Blob(['fake-pt-content'])),
    exportBankFile: vi.fn(),
    employees: vi.fn().mockResolvedValue({ content: [], totalElements: 0 }),
    employeeNames: vi.fn().mockResolvedValue(new Map()),
    lines: vi.fn().mockResolvedValue({ lines: [] }),
  },
}));

describe('RunPage component (W-47.2 §7)', () => {
  let store;

  beforeEach(() => {
    vi.clearAllMocks();
    store = configureStore({
      reducer: {
        payrun: payrunReducer,
      },
    });
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
  });

  const renderRunPage = (runId = 'run-1') => {
    return render(
      <Provider store={store}>
        <MemoryRouter initialEntries={[`/payroll/runs/${runId}`]}>
          <Routes>
            <Route path="/payroll/runs/:id" element={<RunPage />} />
          </Routes>
        </MemoryRouter>
      </Provider>
    );
  };

  it('verifies button enablement per status across all eight statuses', async () => {
    // Mirrors PayRunStatus.ALLOWED on the server; PAID has no way out (W-36.2 §13 decision 9).
    const statuses = [
      { status: 'DRAFT', canLock: true, canCompute: false, canApprove: false, canPay: false, canCancel: true },
      { status: 'LOCKED', canLock: false, canCompute: true, canApprove: false, canPay: false, canCancel: true },
      { status: 'COMPUTING', canLock: false, canCompute: false, canApprove: false, canPay: false, canCancel: false },
      { status: 'COMPUTED', canLock: false, canCompute: true, canApprove: true, canPay: false, canCancel: false },
      { status: 'FAILED', canLock: false, canCompute: true, canApprove: false, canPay: false, canCancel: false },
      { status: 'APPROVED', canLock: false, canCompute: false, canApprove: false, canPay: true, canCancel: true },
      { status: 'PAID', canLock: false, canCompute: false, canApprove: false, canPay: false, canCancel: false },
      { status: 'CANCELLED', canLock: false, canCompute: false, canApprove: false, canPay: false, canCancel: false },
    ];

    for (const s of statuses) {
      // Reset employees mock per iteration to avoid stale promise state
      payrunService.employees.mockResolvedValue({ content: [], totalElements: 0 });

      payrunService.get.mockResolvedValueOnce({
        id: `run-${s.status}`,
        period: '2026-10',
        status: s.status,
        compute_started_at: new Date().toISOString(), // fresh computing
        included_count: 5,
        skipped_count: 0,
      });

      const { unmount } = renderRunPage(`run-${s.status}`);

      await waitFor(() => {
        expect(screen.getByText(`Pay Run — Oct 2026`)).toBeDefined();
      });

      const lockBtn = screen.getByRole('button', { name: /lock/i });
      const computeBtn = screen.getByRole('button', { name: /compute/i });
      const approveBtn = screen.getByRole('button', { name: /approve/i });
      const payBtn = screen.getByRole('button', { name: /pay$/i });
      const cancelBtn = screen.getByRole('button', { name: /cancel/i });
      const refreshScheduledBtn = screen.getByRole('button', { name: /refresh scheduled earnings/i });

      // W-73.6 follow-up: a regular run takes new schedules only while DRAFT (Lock closes the month).
      const canRefreshScheduled = s.status === 'DRAFT';
      expect(refreshScheduledBtn.hasAttribute('disabled')).toBe(!canRefreshScheduled);
      expect(lockBtn.hasAttribute('disabled')).toBe(!s.canLock);
      expect(computeBtn.hasAttribute('disabled')).toBe(!s.canCompute);
      expect(approveBtn.hasAttribute('disabled')).toBe(!s.canApprove);
      expect(payBtn.hasAttribute('disabled')).toBe(!s.canPay);
      expect(cancelBtn.hasAttribute('disabled')).toBe(!s.canCancel);

      unmount();
    }
  }, 40000);

  it('renders progress bar showing 3 / 10 when status is COMPUTING', async () => {
    payrunService.get.mockResolvedValueOnce({
      id: 'run-comp',
      period: '2026-10',
      status: 'COMPUTING',
      progress_done: 3,
      progress_total: 10,
      compute_attempt: 1,
      compute_started_at: new Date().toISOString(),
    });

    renderRunPage('run-comp');

    await waitFor(() => {
      // Progress text shows 3 / 10
      expect(screen.getAllByText('3 / 10').length).toBeGreaterThan(0);
      expect(screen.getByText(/Computation in progress \(Attempt 1\)/i)).toBeDefined();
    });
  });

  it('enables Compute button during COMPUTING when stale (> 15 mins)', async () => {
    const twentyMinsAgo = new Date(Date.now() - 20 * 60 * 1000).toISOString();
    payrunService.get.mockResolvedValueOnce({
      id: 'run-stale',
      period: '2026-10',
      status: 'COMPUTING',
      progress_done: 2,
      progress_total: 10,
      compute_started_at: twentyMinsAgo,
    });

    renderRunPage('run-stale');

    await waitFor(() => {
      expect(screen.getByText('Pay Run — Oct 2026')).toBeDefined();
    });

    const computeBtn = screen.getByRole('button', { name: /compute/i });
    expect(computeBtn.hasAttribute('disabled')).toBe(false);
  });

  it('Refresh scheduled earnings writes the month\'s schedules and says how many; hidden on an off-cycle run', async () => {
    payrunService.get.mockResolvedValue({ id: 'run-sched', period: '2026-09', status: 'DRAFT' });
    payrunService.refreshScheduledEarnings.mockResolvedValueOnce({ written: 1 });

    const { unmount } = renderRunPage('run-sched');
    const btn = await screen.findByRole('button', { name: /refresh scheduled earnings/i });
    fireEvent.click(btn);

    await waitFor(() => {
      expect(payrunService.refreshScheduledEarnings).toHaveBeenCalledWith('run-sched');
      expect(
        screen.getByText('1 scheduled earning written to the ledger. Lock and compute the run to include it.')
      ).toBeDefined();
    });
    unmount();

    payrunService.get.mockResolvedValue({
      id: 'run-oc',
      period: '2026-09',
      status: 'DRAFT',
      run_type: 'OFF_CYCLE',
    });
    renderRunPage('run-oc');
    await waitFor(() => {
      expect(screen.getByText('Pay Run — Sep 2026')).toBeDefined();
    });
    expect(screen.queryByRole('button', { name: /refresh scheduled earnings/i })).toBeNull();
  });

  it('re-fetches pay run when a 409 conflict occurs on Lock', async () => {
    payrunService.get
      .mockResolvedValueOnce({
        id: 'run-lock-409',
        period: '2026-10',
        status: 'DRAFT',
      })
      .mockResolvedValueOnce({
        id: 'run-lock-409',
        period: '2026-10',
        status: 'LOCKED',
      });

    payrunService.lock.mockRejectedValueOnce({
      status: 409,
      code: 'CONFLICT',
      message: 'Pay run has already been locked by another session',
    });

    renderRunPage('run-lock-409');

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /lock/i })).toBeDefined();
    });

    const lockBtn = screen.getByRole('button', { name: /lock/i });
    fireEvent.click(lockBtn);

    // Confirm popconfirm
    const okBtn = await screen.findByRole('button', { name: 'Lock' });
    fireEvent.click(okBtn);

    await waitFor(() => {
      expect(payrunService.lock).toHaveBeenCalledWith('run-lock-409');
      // Re-fetched after 409
      expect(payrunService.get).toHaveBeenCalledTimes(2);
      expect(
        screen.getByText('Pay run has already been locked by another session')
      ).toBeDefined();
    });
  });

  it('approves a COMPUTED run and re-reads it', async () => {
    payrunService.get
      .mockResolvedValueOnce({ id: 'run-ap', period: '2026-10', status: 'COMPUTED' })
      .mockResolvedValueOnce({ id: 'run-ap', period: '2026-10', status: 'APPROVED' });
    payrunService.approve.mockResolvedValueOnce({ id: 'run-ap', status: 'APPROVED' });

    renderRunPage('run-ap');

    fireEvent.click(await screen.findByRole('button', { name: /approve/i }));
    fireEvent.click(await screen.findByRole('button', { name: 'Approve' }));

    await waitFor(() => {
      expect(payrunService.approve).toHaveBeenCalledWith('run-ap');
      expect(payrunService.get).toHaveBeenCalledTimes(2);
    });
  });

  it('W-114.35: reads the checks again when the run moves on, so after-compute checks appear', async () => {
    payrunService.get
      .mockResolvedValueOnce({ id: 'run-ck', period: '2026-10', status: 'COMPUTED' })
      .mockResolvedValueOnce({ id: 'run-ck', period: '2026-10', status: 'APPROVED' });
    payrunService.approve.mockResolvedValueOnce({ id: 'run-ck', status: 'APPROVED' });

    renderRunPage('run-ck');
    await waitFor(() => expect(payrunService.checks).toHaveBeenCalledWith('run-ck'));
    const before = payrunService.checks.mock.calls.length;

    fireEvent.click(await screen.findByRole('button', { name: /approve/i }));
    fireEvent.click(await screen.findByRole('button', { name: 'Approve' }));

    await waitFor(() => expect(payrunService.checks.mock.calls.length).toBeGreaterThan(before));
  });

  it('pays an APPROVED run with today as paid_on and reports the notifications', async () => {
    const today = dayjs().format('YYYY-MM-DD');
    payrunService.get
      .mockResolvedValueOnce({ id: 'run-pay', period: '2026-10', status: 'APPROVED', period_start: '2000-01-01' })
      .mockResolvedValueOnce({ id: 'run-pay', period: '2026-10', status: 'PAID', paid_on: today });
    payrunService.pay.mockResolvedValueOnce({ id: 'run-pay', status: 'PAID', paid_on: today, notified: 2 });

    renderRunPage('run-pay');

    fireEvent.click(await screen.findByRole('button', { name: /pay$/i }));
    fireEvent.click(await screen.findByRole('button', { name: 'Mark paid' }));

    await waitFor(() => {
      expect(payrunService.pay).toHaveBeenCalledWith('run-pay', today);
      expect(screen.getByText(`Paid on ${today}. 2 payslip notification(s) sent.`)).toBeDefined();
    });
  });

  it('keeps Approve and Pay disabled without their own actions, even with payroll.run.execute', async () => {
    useCanModule.useCan.mockImplementation((code) => code === 'payroll.run.execute');

    for (const status of ['COMPUTED', 'APPROVED']) {
      payrunService.get.mockResolvedValueOnce({ id: `run-perm-${status}`, period: '2026-10', status });
      const { unmount } = renderRunPage(`run-perm-${status}`);
      await screen.findByText('Pay Run — Oct 2026');

      expect(screen.getByRole('button', { name: /approve/i }).hasAttribute('disabled')).toBe(true);
      expect(screen.getByRole('button', { name: /pay$/i }).hasAttribute('disabled')).toBe(true);
      unmount();
    }
  });

  it('W-126.3: hides money totals and Export to Excel without payroll.run.view_amounts while keeping execution buttons', async () => {
    useCanModule.useCan.mockImplementation(
      (code) => code === 'payroll.run.read' || code === 'payroll.run.execute'
    );
    payrunService.employees.mockResolvedValue({ content: [], totalElements: 0 });
    payrunService.get.mockResolvedValueOnce({
      id: 'run-blind',
      period: '2026-10',
      status: 'COMPUTED',
      included_count: 8,
      skipped_count: 1,
      total_gross: null,
      total_deductions: null,
      total_net_pay: null,
    });

    renderRunPage('run-blind');
    await screen.findByText('Pay Run — Oct 2026');

    expect(screen.getByText('8')).toBeDefined();
    expect(screen.getByRole('button', { name: /compute/i })).toBeDefined();
    expect(screen.queryByText('Total Gross')).toBeNull();
    expect(screen.queryByText('Total Deductions')).toBeNull();
    expect(screen.queryByText('Total Net Pay')).toBeNull();
    expect(screen.queryByTestId('export-payrun-button')).toBeNull();
  });

  it('renders "Download Bank File" button for APPROVED and PAID statuses (W-88)', async () => {
    for (const status of ['APPROVED', 'PAID']) {
      payrunService.employees.mockResolvedValue({ content: [], totalElements: 0 });
      payrunService.get.mockResolvedValueOnce({
        id: `run-bank-${status}`,
        period: '2026-10',
        status,
        included_count: 5,
        skipped_count: 0,
      });

      const { unmount } = renderRunPage(`run-bank-${status}`);
      await waitFor(() => {
        expect(screen.getByText('Pay Run — Oct 2026')).toBeDefined();
      });

      const bankBtn = screen.getByTestId('download-bank-file-btn');
      expect(bankBtn).toBeDefined();
      expect(bankBtn.textContent).toContain('Download Bank File');

      unmount();
    }
  });

  it('hides "Download Bank File" button for non-finalized statuses (W-88)', async () => {
    const unfinalizedStatuses = ['DRAFT', 'LOCKED', 'COMPUTING', 'COMPUTED', 'FAILED', 'CANCELLED'];
    for (const status of unfinalizedStatuses) {
      payrunService.employees.mockResolvedValue({ content: [], totalElements: 0 });
      payrunService.get.mockResolvedValueOnce({
        id: `run-unfin-${status}`,
        period: '2026-10',
        status,
        compute_started_at: new Date().toISOString(),
        included_count: 5,
        skipped_count: 0,
      });

      const { unmount } = renderRunPage(`run-unfin-${status}`);
      await waitFor(() => {
        expect(screen.getByText('Pay Run — Oct 2026')).toBeDefined();
      });

      expect(screen.queryByTestId('download-bank-file-btn')).toBeNull();
      unmount();
    }
  });

  it('calls exportBankFile and initiates download when "Download Bank File" is clicked (W-88)', async () => {
    window.URL.createObjectURL = vi.fn(() => 'blob:mock-file-url');
    window.URL.revokeObjectURL = vi.fn();

    const mockBlob = new Blob(['col1,col2\nval1,val2'], { type: 'text/csv' });
    payrunService.exportBankFile.mockResolvedValueOnce(mockBlob);

    payrunService.get.mockResolvedValueOnce({
      id: 'run-dl-1',
      period: '2026-10',
      status: 'APPROVED',
      included_count: 5,
      skipped_count: 0,
    });

    renderRunPage('run-dl-1');

    await waitFor(() => {
      expect(screen.getByText('Pay Run — Oct 2026')).toBeDefined();
    });

    const bankBtn = screen.getByTestId('download-bank-file-btn');
    fireEvent.click(bankBtn);

    await waitFor(() => {
      expect(payrunService.exportBankFile).toHaveBeenCalledWith('run-dl-1');
      expect(window.URL.createObjectURL).toHaveBeenCalledWith(mockBlob);
    });
  });

  it('shows confirmation modal before download when employees are omitted from bank file (W-88)', async () => {
    window.URL.createObjectURL = vi.fn(() => 'blob:mock-file-url');
    window.URL.revokeObjectURL = vi.fn();
    let capturedConfirmOptions = null;
    const modalConfirmSpy = vi.spyOn(Modal, 'confirm').mockImplementation((options) => {
      capturedConfirmOptions = options;
      return { destroy: vi.fn(), update: vi.fn() };
    });

    const mockBlob = new Blob(['col1,col2\nval1,val2'], { type: 'text/csv' });
    mockBlob.omittedEmployees = 2;
    mockBlob.fileTotal = '80000.00';
    mockBlob.runNetPay = '100000.00';
    payrunService.exportBankFile.mockResolvedValueOnce(mockBlob);

    payrunService.get.mockResolvedValueOnce({
      id: 'run-dl-omitted',
      period: '2026-10',
      status: 'APPROVED',
      included_count: 5,
      skipped_count: 0,
    });

    renderRunPage('run-dl-omitted');

    await waitFor(() => {
      expect(screen.getByText('Pay Run — Oct 2026')).toBeDefined();
    });

    const bankBtn = screen.getByTestId('download-bank-file-btn');
    fireEvent.click(bankBtn);

    await waitFor(() => {
      expect(payrunService.exportBankFile).toHaveBeenCalledWith('run-dl-omitted');
      expect(modalConfirmSpy).toHaveBeenCalled();
    });

    expect(capturedConfirmOptions.title).toBe('Bank File Payout Shortfall Warning');
    expect(capturedConfirmOptions.okText).toBe('Download Anyway');
    expect(window.URL.createObjectURL).not.toHaveBeenCalled();

    capturedConfirmOptions.onOk();
    expect(window.URL.createObjectURL).toHaveBeenCalledWith(mockBlob);
    modalConfirmSpy.mockRestore();
  });

  it('hides "Download Bank File" button when user lacks payroll.bank_file.export action (W-88)', async () => {
    vi.spyOn(useCanModule, 'useCan').mockImplementation((action) => action !== 'payroll.bank_file.export');

    payrunService.employees.mockResolvedValue({ content: [], totalElements: 0 });
    payrunService.get.mockResolvedValueOnce({
      id: 'run-bank-no-perm',
      period: '2026-10',
      status: 'APPROVED',
      included_count: 5,
      skipped_count: 0,
    });

    renderRunPage('run-bank-no-perm');
    await waitFor(() => {
      expect(screen.getByText('Pay Run — Oct 2026')).toBeDefined();
    });

    expect(screen.queryByTestId('download-bank-file-btn')).toBeNull();
  });
  // W-90.4: a final settlement run keeps the pay run steps and takes no inputs of its own.
  it('labels a final settlement run, says where its lines come from, and offers no inputs action', async () => {
    payrunService.get.mockResolvedValue({
      id: 'run-fnf',
      period: '2026-11',
      status: 'DRAFT',
      run_type: 'FINAL_SETTLEMENT',
    });
    renderRunPage('run-fnf');

    await waitFor(() => expect(screen.getByText('Pay Run — Nov 2026')).toBeDefined());
    expect(screen.getByTestId('run-type-tag').textContent).toBe('Final settlement');
    expect(screen.getByTestId('final-settlement-run-note').textContent).toContain(
      'This run pays a final settlement. Its lines come from the settlement; change them there.'
    );
    expect(document.body.textContent).not.toContain('FINAL_SETTLEMENT');
    // Not a regular run and not an off-cycle one: no scheduled-earnings refresh, no add-inputs action.
    expect(screen.queryByRole('button', { name: /refresh scheduled earnings/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /add input/i })).toBeNull();
    // The pay run steps stay.
    expect(screen.getByRole('button', { name: /lock/i }).disabled).toBe(false);
    expect(screen.getByRole('button', { name: /compute/i })).toBeDefined();
    expect(screen.getByRole('button', { name: /cancel/i })).toBeDefined();
  });

  it('offers Cancel on a computed or failed final settlement run, and cancels it', async () => {
    for (const status of ['COMPUTED', 'FAILED']) {
      payrunService.get.mockResolvedValue({ id: 'run-fnf', period: '2026-11', status, run_type: 'FINAL_SETTLEMENT' });
      const { unmount } = renderRunPage('run-fnf');
      await waitFor(() => expect(screen.getByText('Pay Run — Nov 2026')).toBeDefined());
      expect(screen.getByRole('button', { name: /cancel/i }).disabled).toBe(false);
      unmount();
    }

    payrunService.get.mockResolvedValue({
      id: 'run-fnf',
      period: '2026-11',
      status: 'COMPUTED',
      run_type: 'FINAL_SETTLEMENT',
    });
    payrunService.cancel.mockResolvedValue({ id: 'run-fnf', status: 'CANCELLED' });
    renderRunPage('run-fnf');
    await waitFor(() => expect(screen.getByText('Pay Run — Nov 2026')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: /cancel/i }));
    fireEvent.click(await screen.findByRole('button', { name: 'Yes, Cancel' }));
    await waitFor(() => expect(payrunService.cancel).toHaveBeenCalledWith('run-fnf'));
  });

  it('keeps Cancel off on a computed or failed run of any other type', async () => {
    for (const run_type of ['REGULAR', 'OFF_CYCLE']) {
      for (const status of ['COMPUTED', 'FAILED']) {
        payrunService.get.mockResolvedValue({ id: 'run-x', period: '2026-11', status, run_type });
        const { unmount } = renderRunPage('run-x');
        await waitFor(() => expect(screen.getByText('Pay Run — Nov 2026')).toBeDefined());
        expect(screen.getByRole('button', { name: /cancel/i }).disabled).toBe(true);
        unmount();
      }
    }
  });

  it('shows no settlement note on a regular or an off-cycle run', async () => {
    payrunService.get.mockResolvedValue({ id: 'run-oc', period: '2026-09', status: 'DRAFT', run_type: 'OFF_CYCLE' });
    renderRunPage('run-oc');

    await waitFor(() => expect(screen.getByText('Pay Run — Sep 2026')).toBeDefined());
    expect(screen.getByTestId('run-type-tag').textContent).toBe('Off cycle');
    expect(screen.queryByTestId('final-settlement-run-note')).toBeNull();
  });

  it('W-114.34: hides changes banner when empty and shows list + Update this run button when changes exist', async () => {
    payrunService.get.mockResolvedValue({
      id: 'run-changes',
      period: '2026-11',
      status: 'COMPUTED',
      includedCount: 10,
      skippedCount: 0,
    });
    payrunService.changes.mockResolvedValueOnce({ items: [], total_count: 0, computed_at: null });

    const { unmount } = renderRunPage('run-changes');
    await waitFor(() => expect(payrunService.changes).toHaveBeenCalledWith('run-changes'));
    expect(screen.queryByTestId('payrun-changes-banner')).toBeNull();
    unmount();

    payrunService.changes.mockResolvedValueOnce({
      items: [
        {
          kind: 'NOW_SKIPPED',
          employee_number: 'P077',
          employee_name: 'Kiran Patel',
          detail: 'Held for final settlement',
        },
      ],
      total_count: 1,
      computed_at: '2026-11-28T11:11:00Z',
    });
    payrunService.refresh.mockResolvedValue({ job_id: 'job-1', status: 'COMPUTING' });

    renderRunPage('run-changes');
    const banner = await screen.findByTestId('payrun-changes-banner');
    expect(banner.textContent).toContain('1 thing changed since this run was computed');
    expect(banner.textContent).toContain('P077 · Kiran Patel — Held for final settlement');

    fireEvent.click(screen.getByRole('button', { name: 'Update this run' }));
    await waitFor(() => expect(payrunService.refresh).toHaveBeenCalledWith('run-changes'));
  });
});

describe('RunPage load errors and failure reason (D-83)', () => {
  let store;
  beforeEach(() => {
    vi.clearAllMocks();
    store = configureStore({ reducer: { payrun: payrunReducer } });
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    payrunService.employees.mockResolvedValue({ content: [], totalElements: 0 });
  });

  const renderAt = (runId) =>
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={[`/payroll/runs/${runId}`]}>
          <Routes>
            <Route path="/payroll/runs/:id" element={<RunPage />} />
          </Routes>
        </MemoryRouter>
      </Provider>
    );

  it('shows the failure reason of a FAILED run', async () => {
    payrunService.get.mockResolvedValueOnce({
      id: 'run-f',
      period: '2026-10',
      status: 'FAILED',
      failure_reason: 'No pay schedule for 2026-10',
    });
    renderAt('run-f');
    expect(await screen.findByText('Computation failed')).toBeDefined();
    expect(screen.getByText('No pay schedule for 2026-10')).toBeDefined();
  });

  it('reads failureReason in camel case too, and says so when there is none', async () => {
    payrunService.get.mockResolvedValueOnce({
      id: 'run-f2',
      period: '2026-10',
      status: 'FAILED',
      failureReason: 'Worker timed out',
    });
    const { unmount } = renderAt('run-f2');
    expect(await screen.findByText('Worker timed out')).toBeDefined();
    unmount();

    payrunService.get.mockResolvedValueOnce({ id: 'run-f3', period: '2026-10', status: 'FAILED' });
    renderAt('run-f3');
    expect(await screen.findByText('The server did not record a reason.')).toBeDefined();
  });

  it('shows no failure banner for a run that has not failed', async () => {
    payrunService.get.mockResolvedValueOnce({
      id: 'run-ok',
      period: '2026-10',
      status: 'COMPUTED',
      failure_reason: 'stale text from an earlier attempt',
    });
    renderAt('run-ok');
    await screen.findByText('Pay Run — Oct 2026');
    expect(screen.queryByText('Computation failed')).toBeNull();
    expect(screen.queryByText('stale text from an earlier attempt')).toBeNull();
  });

  it('shows run totals as exact rupee amounts', async () => {
    payrunService.get.mockResolvedValueOnce({
      id: 'run-t',
      period: '2026-10',
      status: 'COMPUTED',
      total_gross: '12345678901234567.89',
      total_deductions: '1000.5',
      total_net_pay: null,
    });
    const { container } = renderAt('run-t');
    await screen.findByText('Total Gross');
    const values = [...container.querySelectorAll('.ant-statistic-content')].map((n) => n.textContent);
    expect(values).toEqual([formatMoney('12345678901234567.89'), '₹ 1,000.50', '—']);
    // The amount is the decimal the server sent, not a float that lost digits.
    expect(values[0]).toContain('67.89');
  });

  it('a 404 reads "Pay run not found" with no Retry', async () => {
    payrunService.get.mockRejectedValueOnce({ status: 404, code: 'NOT_FOUND', message: 'Pay run x not found' });
    renderAt('run-404');
    expect(await screen.findByText('Pay run not found')).toBeDefined();
    expect(screen.queryByRole('button', { name: /retry/i })).toBeNull();
  });

  it.each([
    ['a 500', { status: 500, code: 'INTERNAL', message: 'Database unavailable' }],
    ['a 403', { status: 403, code: 'FORBIDDEN', message: 'You do not have access to pay runs' }],
    ['a network error', { code: 'INTERNAL', message: 'Something went wrong' }],
  ])('%s shows the server message and a Retry that reloads', async (_n, err) => {
    payrunService.get
      .mockRejectedValueOnce(err)
      .mockResolvedValueOnce({ id: 'run-e', period: '2026-10', status: 'DRAFT' });
    renderAt('run-e');
    expect(await screen.findByText('Could not load the pay run')).toBeDefined();
    expect(screen.queryByText('Pay run not found')).toBeNull();
    expect(screen.getByText(err.message)).toBeDefined();

    fireEvent.click(screen.getByRole('button', { name: /retry/i }));
    expect(await screen.findByText('Pay Run — Oct 2026')).toBeDefined();
    expect(payrunService.get).toHaveBeenCalledTimes(2);
  });
});

describe('RunPage for a finance login (D-82)', () => {
  let store;
  beforeEach(() => {
    vi.clearAllMocks();
    store = configureStore({ reducer: { payrun: payrunReducer } });
    // Finance: payroll.run.read, payroll.run.view_amounts, and payroll.run.approve, no payroll.run.execute, no core.employee.read.
    vi.spyOn(useCanModule, 'useCan').mockImplementation(
      (a) => a === 'payroll.run.read' || a === 'payroll.run.view_amounts' || a === 'payroll.run.approve'
    );
  });

  it('names each employee from the run reply, without asking core', async () => {
    payrunService.get.mockResolvedValueOnce({
      id: 'run-fin',
      period: '2026-10',
      status: 'APPROVED',
      approved_at: '2026-10-28T10:00:00Z',
      approved_by: 'a1b2',
      approved_by_name: 'Fiona Finance',
    });
    payrunService.employees.mockResolvedValue({
      content: [
        { id: 'r1', employee_id: 'e1', employee_number: 'E01', employee_name: 'Alice Smith', inclusion_status: 'INCLUDED' },
        { id: 'r2', employee_id: 'e2', employee_number: 'E02', employee_name: 'Bob Jones', inclusion_status: 'INCLUDED' },
      ],
      totalElements: 2,
    });
    payrunService.employeeNames.mockRejectedValue({ status: 403, code: 'FORBIDDEN' });

    renderAt('run-fin');
    expect(await screen.findByText('Alice Smith')).toBeDefined();
    expect(screen.getByText('Bob Jones')).toBeDefined();
    expect(screen.getByText(/by Fiona Finance/)).toBeDefined();
    expect(payrunService.employeeNames).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: /lock/i }).hasAttribute('disabled')).toBe(true);
    expect(screen.getByRole('button', { name: /cancel/i }).hasAttribute('disabled')).toBe(true);
  });

  it('triggers pay run excel export on clicking Export to Excel button', async () => {
    payrunService.get.mockResolvedValueOnce({
      id: 'run-1',
      period: '2026-10',
      status: 'COMPUTED',
      gross_earnings: 100000,
      total_deductions: 5000,
      net_pay: 95000,
    });
    payrunService.export.mockResolvedValueOnce(new Blob(['fake-excel-content']));

    renderAt('run-1');

    const exportBtn = await screen.findByTestId('export-payrun-button');
    expect(exportBtn).toBeDefined();

    fireEvent.click(exportBtn);

    await waitFor(() => {
      expect(payrunService.export).toHaveBeenCalledWith('run-1');
    });
  });

  it('disables statutory returns dropdown on DRAFT and enables on COMPUTED (W-95)', async () => {
    vi.spyOn(useCanModule, 'useCan').mockImplementation(
      (a) => a === 'payroll.run.read' || a === 'payroll.statutory_report.read'
    );

    payrunService.get.mockResolvedValueOnce({
      id: 'run-draft',
      period: '2026-10',
      status: 'DRAFT',
    });

    const { unmount } = renderAt('run-draft');

    const draftBtn = await screen.findByTestId('statutory-returns-dropdown');
    expect(draftBtn.closest('button').hasAttribute('disabled')).toBe(true);
    unmount();

    payrunService.get.mockResolvedValueOnce({
      id: 'run-comp',
      period: '2026-10',
      status: 'COMPUTED',
    });

    renderAt('run-comp');

    const compBtn = await screen.findByTestId('statutory-returns-dropdown');
    expect(compBtn.closest('button').hasAttribute('disabled')).toBe(false);
  });

  it('opens the PF ECR drawer from the statutory returns menu (W-87)', async () => {
    vi.spyOn(useCanModule, 'useCan').mockImplementation(
      (x) => x === 'payroll.run.read' || x === 'payroll.statutory_report.read'
    );
    payrunService.get.mockResolvedValueOnce({ id: 'run-ecr', period: '2026-10', status: 'COMPUTED' });
    pfEcrService.getPreview.mockResolvedValueOnce({ period: '2026-10', rows: [], warnings: [] });

    renderAt('run-ecr');

    fireEvent.click(await screen.findByTestId('statutory-returns-dropdown'));
    fireEvent.click(await screen.findByText('PF ECR File'));

    expect(await screen.findByText('PF Electronic Challan cum Return (ECR 2.0)')).toBeDefined();
    expect(pfEcrService.getPreview).toHaveBeenCalledWith('run-ecr');
  });

  it('keeps statutory returns dropdown disabled on COMPUTED without payroll.statutory_report.read', async () => {
    // finance user has payroll.run.read and payroll.run.approve only
    payrunService.get.mockResolvedValueOnce({
      id: 'run-no-perm',
      period: '2026-10',
      status: 'COMPUTED',
    });

    renderAt('run-no-perm');
    const btn = await screen.findByTestId('statutory-returns-dropdown');
    expect(btn.closest('button').hasAttribute('disabled')).toBe(true);
  });

  const renderAt = (runId) =>
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={[`/payroll/runs/${runId}`]}>
          <Routes>
            <Route path="/payroll/runs/:id" element={<RunPage />} />
          </Routes>
        </MemoryRouter>
      </Provider>
    );
});

describe('isPaidOnAllowed (W-36.2 §4)', () => {
  const run = { period_start: '2026-10-01' };

  it('allows today and any day from the period start', () => {
    expect(isPaidOnAllowed(dayjs(), { period_start: '2000-01-01' })).toBe(true);
    expect(isPaidOnAllowed(dayjs('2026-10-01'), run)).toBe(true);
  });

  it('refuses a future day, a day before the period, and no day', () => {
    expect(isPaidOnAllowed(dayjs().add(1, 'day'), { period_start: '2000-01-01' })).toBe(false);
    expect(isPaidOnAllowed(dayjs('2026-09-30'), run)).toBe(false);
    expect(isPaidOnAllowed(null, run)).toBe(false);
  });
});
