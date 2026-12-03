import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { PerformanceCyclesScreen } from './PerformanceCyclesScreen.jsx';
import { performanceService } from './performanceService.js';
import { cycleFixture, reviewFixture, SUMMARY } from './performanceFixtures.js';

configure({ asyncUtilTimeout: 20000 });

const can = { value: true };
vi.mock('@shell/screens', () => ({
  useCan: () => can.value,
}));

vi.mock('@shared/ui/msgHelper.js', () => ({ successMsg: vi.fn(), errorMsg: vi.fn() }));

// The picker searches the server; here it is a plain select of one manager.
vi.mock('../../core/leave/EmployeePicker.jsx', () => ({
  // eslint-disable-next-line react/prop-types
  EmployeePicker: ({ value, onChange, ariaLabel }) => (
    <select aria-label={ariaLabel} value={value || ''} onChange={(e) => onChange(e.target.value)}>
      <option value="">Pick</option>
      <option value="emp-9">Ravi Kumar</option>
    </select>
  ),
}));

vi.mock('./performanceService.js', () => ({
  performanceService: {
    listCycles: vi.fn(),
    createCycle: vi.fn(),
    updateDeadlines: vi.fn(),
    activateCycle: vi.fn(),
    closeCycle: vi.fn(),
    getCycleSummary: vi.fn(),
    getCycleReviews: vi.fn(),
    assignManager: vi.fn(),
    submitManagerReview: vi.fn(),
  },
}));

const CYCLES = [cycleFixture(), cycleFixture({ id: 'cycle-2', name: 'H1 2027', status: 'DRAFT' })];

describe('PerformanceCyclesScreen (W-106.1)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can.value = true;
    performanceService.listCycles.mockResolvedValue(CYCLES);
  });

  it('lists the cycles with no rating-scale column; Activate only on the draft, Close cycle only on the active', async () => {
    render(<PerformanceCyclesScreen />);

    await screen.findByText('H1 2027');
    const headers = screen.getAllByRole('columnheader').map((h) => h.textContent);
    expect(headers.join(' ')).not.toMatch(/scale/i);
    expect(screen.getAllByRole('button', { name: 'Activate' })).toHaveLength(1);
    expect(screen.getAllByRole('button', { name: 'Close cycle' })).toHaveLength(1);
  });

  it('the new-cycle form has no rating-scale field', async () => {
    render(<PerformanceCyclesScreen />);
    fireEvent.click(await screen.findByRole('button', { name: /New cycle/ }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByLabelText('Name')).toBeTruthy();
    expect(within(dialog).queryByText(/scale/i)).toBeNull();
  });

  it('Edit deadlines sends both deadlines', async () => {
    performanceService.updateDeadlines.mockResolvedValue(cycleFixture());
    render(<PerformanceCyclesScreen />);

    const row = (await screen.findByText('FY 2026 annual')).closest('tr');
    fireEvent.click(within(row).getByRole('button', { name: 'Edit deadlines' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Save deadlines' }));

    await waitFor(() =>
      expect(performanceService.updateDeadlines).toHaveBeenCalledWith('cycle-1', {
        selfReviewDeadline: '2026-11-30',
        managerReviewDeadline: '2026-12-10',
      })
    );
  });

  it('Progress lists the reviews, flags one with no manager, and assigns a manager', async () => {
    performanceService.getCycleSummary.mockResolvedValue(SUMMARY);
    performanceService.getCycleReviews.mockResolvedValue([
      reviewFixture({ id: 'r-1', employeeName: 'Asha Rao' }),
      reviewFixture({
        id: 'r-2',
        employeeName: 'Vikram Shah',
        managerId: null,
        managerName: null,
        status: 'PENDING_MANAGER_REVIEW',
        selfRating: 3,
        canRate: true,
      }),
    ]);
    performanceService.assignManager.mockResolvedValue({});
    render(<PerformanceCyclesScreen />);

    fireEvent.click(await screen.findByRole('button', { name: 'Progress' }));
    const drawer = await screen.findByText('Progress of FY 2026 annual');
    expect(drawer).toBeTruthy();
    expect(await screen.findByText('No manager', { selector: '.ant-tag' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Rate' })).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Assign manager' }));
    fireEvent.change(await screen.findByLabelText('Manager'), { target: { value: 'emp-9' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save manager' }));
    await waitFor(() => expect(performanceService.assignManager).toHaveBeenCalledWith('r-2', 'emp-9'));
  });

  it('a failed load shows the error with Retry, not an empty table', async () => {
    performanceService.listCycles.mockReset();
    performanceService.listCycles.mockRejectedValueOnce({ message: 'Server down' });
    performanceService.listCycles.mockResolvedValueOnce(CYCLES);
    render(<PerformanceCyclesScreen />);

    expect(await screen.findByText('Could not load the review cycles')).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /Retry/ }));
    expect(await screen.findByText('H1 2027')).toBeTruthy();
  });
});
