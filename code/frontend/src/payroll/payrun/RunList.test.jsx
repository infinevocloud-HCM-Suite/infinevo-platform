import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { RunList } from './RunList.jsx';
import { payrunService } from './payrunService.js';
import { priorPayrollService } from '../priorpayroll/priorPayrollService.js';
import * as useCanModule from '@shell/screens';

vi.mock('./payrunService.js', () => ({
  payrunService: {
    list: vi.fn(),
    create: vi.fn(),
  },
}));

vi.mock('../priorpayroll/priorPayrollService.js', () => ({
  priorPayrollService: {
    status: vi.fn(),
  },
}));

describe('RunList component (W-47.2 §7)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    priorPayrollService.status.mockResolvedValue({
      missing_periods: [],
      setup_step_skipped: false,
    });
    payrunService.list.mockResolvedValue({
      content: [
        {
          id: 'run-1',
          period: '2026-10',
          pay_date: '2026-10-31',
          run_type: 'REGULAR',
          status: 'COMPUTED',
          included_count: 50,
          skipped_count: 2,
          total_net_pay: 1500000.0,
        },
      ],
      totalElements: 1,
    });
  });

  it('renders runs table and filters send status and runType', async () => {
    render(
      <MemoryRouter>
        <RunList />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Oct 2026')).toBeDefined();
      expect(screen.getByText('Computed')).toBeDefined();
    });

    // Initial list call
    expect(payrunService.list).toHaveBeenCalledWith({
      status: undefined,
      runType: undefined,
      page: 0,
      size: 20,
    });

    // Select Off-Cycle in Segmented
    const offCycleRadio = screen.getByRole('radio', { name: 'Off-Cycle' });
    fireEvent.click(offCycleRadio);

    await waitFor(() => {
      expect(payrunService.list).toHaveBeenCalledWith({
        status: undefined,
        runType: 'OFF_CYCLE',
        page: 0,
        size: 20,
      });
    });
  });

  it('"New run" modal opens, picks period and posts {period}', async () => {
    payrunService.create.mockResolvedValueOnce({
      id: 'run-created',
      period: '2026-11',
    });

    render(
      <MemoryRouter>
        <RunList />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /new run/i })).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /new run/i }));

    expect(screen.getByText('Create Regular Pay Run')).toBeDefined();

    // Find datepicker and select month
    const input = screen.getByPlaceholderText('Choose Year and Month');
    fireEvent.change(input, { target: { value: '2026-11' } });
    fireEvent.keyDown(input, { key: 'Enter' });

    const okBtn = screen.getByRole('button', { name: /ok/i });
    fireEvent.click(okBtn);

    await waitFor(() => {
      expect(payrunService.create).toHaveBeenCalledWith({ period: '2026-11' });
    });
  });

  it('renders verbatim error message with pay-schedule link on 409 Conflict', async () => {
    payrunService.create.mockRejectedValueOnce({
      status: 409,
      code: 'CONFLICT',
      message: 'No pay schedule exists for this tenant; cannot derive dates',
    });

    render(
      <MemoryRouter>
        <RunList />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /new run/i })).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /new run/i }));

    const input = screen.getByPlaceholderText('Choose Year and Month');
    fireEvent.change(input, { target: { value: '2026-12' } });
    fireEvent.keyDown(input, { key: 'Enter' });

    const okBtn = screen.getByRole('button', { name: /ok/i });
    fireEvent.click(okBtn);

    await waitFor(() => {
      // Verbatim message rendered
      expect(
        screen.getByText('No pay schedule exists for this tenant; cannot derive dates')
      ).toBeDefined();
      // Link to /payroll/settings/pay-schedule
      const link = screen.getByRole('link', { name: /configure pay schedule settings/i });
      expect(link).toBeDefined();
      expect(link.getAttribute('href')).toBe('/payroll/settings/pay-schedule');
    });
  });

  it('renders mid-year warning above the runs table when prior payroll months are missing', async () => {
    priorPayrollService.status.mockResolvedValueOnce({
      financial_year: '2026-2027',
      missing_periods: ['2026-04'],
      setup_step_skipped: false,
    });

    const { container } = render(
      <MemoryRouter>
        <RunList />
      </MemoryRouter>
    );

    const alert = await screen.findByText(
      /Payroll for Apr 2026 is not loaded. Tax already deducted in those months will be charged again./i,
      {},
      { timeout: 5000 }
    );
    expect(alert).toBeDefined();

    const table = container.querySelector('.ant-table');
    expect(table).toBeDefined();
    expect(alert.compareDocumentPosition(table) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  // W-90.4: the run that pays a final settlement is its own type, not an off-cycle run.
  it('shows a final settlement run with its own tag, and can filter by it', async () => {
    payrunService.list.mockResolvedValue({
      content: [
        { id: 'run-fnf', period: '2026-11', pay_date: '2026-11-30', run_type: 'FINAL_SETTLEMENT', status: 'DRAFT' },
        { id: 'run-oc', period: '2026-10', pay_date: '2026-10-20', run_type: 'OFF_CYCLE', status: 'DRAFT' },
      ],
      totalElements: 2,
    });
    const { container } = render(
      <MemoryRouter>
        <RunList />
      </MemoryRouter>
    );

    await waitFor(() => expect(screen.getByText('Nov 2026')).toBeDefined());
    const tags = [...container.querySelectorAll('.ant-table-tbody .ant-tag')].map((t) => t.textContent);
    expect(tags).toContain('Final settlement');
    expect(tags).toContain('Off cycle');
    expect(container.querySelector('.ant-table-tbody').textContent).not.toMatch(/FINAL_SETTLEMENT|OFF_CYCLE/);

    fireEvent.click(screen.getByText('Final settlement', { selector: '.ant-segmented-item-label' }));
    await waitFor(() =>
      expect(payrunService.list).toHaveBeenLastCalledWith(expect.objectContaining({ runType: 'FINAL_SETTLEMENT' }))
    );
  });

  it('D-164: restores status/type/page/focus from URL and highlights focused row', async () => {
    render(
      <MemoryRouter initialEntries={['/payroll/runs?status=COMPUTED&type=REGULAR&page=2&focus=run-1']}>
        <RunList />
      </MemoryRouter>
    );

    await waitFor(() =>
      expect(payrunService.list).toHaveBeenCalledWith({
        status: 'COMPUTED',
        runType: 'REGULAR',
        page: 1,
        size: 20,
      })
    );
    const row = await screen.findByTestId('payrun-row-run-1');
    expect(row.className).toContain('row-focused');
  });

  it('W-126.3: hides the Net Total column without payroll.run.view_amounts', async () => {
    useCanModule.useCan.mockImplementation((action) => action === 'payroll.run.read' || action === 'payroll.run.execute');

    render(
      <MemoryRouter>
        <RunList />
      </MemoryRouter>
    );

    await waitFor(() => expect(screen.getByText('Oct 2026')).toBeDefined());
    expect(screen.getByText('50 / 2')).toBeDefined();
    expect(screen.queryByText('Net Total')).toBeNull();
  });
});
