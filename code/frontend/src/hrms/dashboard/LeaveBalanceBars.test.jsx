/* eslint-disable react/prop-types */
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { LeaveBalanceBars } from './LeaveBalanceBars.jsx';
import { leaveBalanceService } from '@core/leave/leaveBalanceService.js';
import { useCan } from '@shell/screens';

const mockNavigate = vi.fn();

vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual('react-router-dom');
  return { ...actual, useNavigate: () => mockNavigate };
});

vi.mock('@shell/screens', () => ({
  useCan: vi.fn(),
}));

vi.mock('@core/leave/leaveBalanceService.js', () => ({
  leaveBalanceService: { mine: vi.fn() },
}));

vi.mock('recharts', () => ({
  ResponsiveContainer: ({ children }) => <div data-testid="responsive-container">{children}</div>,
  BarChart: ({ data, children, onClick }) => (
    <div data-testid="leave-bar-chart" onClick={() => onClick?.()}>
      {data?.map((d) => (
        <span key={d.name}>{d.name}</span>
      ))}
      {children}
    </div>
  ),
  Bar: ({ name }) => <span data-testid={`leave-bar-${name}`}>{name}</span>,
  XAxis: () => null,
  YAxis: () => null,
  CartesianGrid: () => null,
  Tooltip: () => null,
  Legend: () => null,
}));

const renderChart = () =>
  render(
    <MemoryRouter>
      <LeaveBalanceBars />
    </MemoryRouter>,
  );

describe('LeaveBalanceBars (W-122)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('makes no leave call and renders nothing when core.leave.read_own is missing', () => {
    useCan.mockReturnValue(false);
    const { container } = renderChart();

    expect(leaveBalanceService.mine).not.toHaveBeenCalled();
    expect(container.firstChild).toBeNull();
  });

  it('filters out expired leave types and navigates to /me/leave on click', async () => {
    useCan.mockReturnValue(true);
    leaveBalanceService.mine.mockResolvedValue([
      {
        leaveTypeCode: 'CL',
        leaveTypeName: 'Casual Leave',
        consumedDays: 3,
        remainingDays: 9,
        expired: false,
      },
      {
        leaveTypeCode: 'OLD',
        leaveTypeName: 'Expired Leave',
        consumedDays: 1,
        remainingDays: 4,
        expired: true,
      },
    ]);

    renderChart();

    expect(await screen.findByText('Casual Leave')).toBeDefined();
    expect(screen.queryByText('Expired Leave')).toBeNull();

    fireEvent.click(screen.getByTestId('leave-bar-chart'));
    expect(mockNavigate).toHaveBeenCalledWith('/me/leave');
  });

  it('hides only this chart when the leave call fails', async () => {
    useCan.mockReturnValue(true);
    leaveBalanceService.mine.mockRejectedValue(new Error('network down'));

    const { container } = renderChart();

    await waitFor(() => expect(leaveBalanceService.mine).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.queryByTestId('chart-leave-balances')).toBeNull());
    expect(container.firstChild).toBeNull();
  });
});
