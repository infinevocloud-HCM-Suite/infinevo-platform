/* eslint-disable react/prop-types */
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { HrmsChartsSection, projectBarColor } from './HrmsChartsSection.jsx';
import { employeeReply, managerReply, managerWithoutLeavePermissionReply } from './dashboardFixture.js';
import { useCan } from '@shell/screens';

const mockNavigate = vi.fn();

vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual('react-router-dom');
  return { ...actual, useNavigate: () => mockNavigate };
});

vi.mock('@shell/screens', () => ({
  useCan: vi.fn(() => false),
}));

vi.mock('@core/leave/leaveBalanceService.js', () => ({
  leaveBalanceService: { mine: vi.fn().mockResolvedValue([]) },
}));

vi.mock('recharts', () => ({
  ResponsiveContainer: ({ children }) => <div data-testid="responsive-container">{children}</div>,
  BarChart: ({ data, children, onClick }) => (
    <div
      data-testid="bar-chart"
      onClick={() => data?.length && onClick?.({ activePayload: [{ payload: data[0] }] })}
    >
      {data?.map((d) => (
        <span key={d.name || d.label}>{d.name || d.label}</span>
      ))}
      {children}
    </div>
  ),
  Bar: ({ children, name }) => (
    <span data-testid={`bar-${name}`}>
      {name}
      {children}
    </span>
  ),
  PieChart: ({ children }) => <div data-testid="pie-chart">{children}</div>,
  Pie: ({ data, onClick, children }) => (
    <div data-testid="pie" onClick={() => onClick?.()}>
      {data?.map((d) => (
        <span key={d.name}>{d.name}</span>
      ))}
      {children}
    </div>
  ),
  Cell: ({ fill }) => <span data-testid="chart-cell" data-fill={fill} />,
  XAxis: () => null,
  YAxis: () => null,
  CartesianGrid: () => null,
  Tooltip: () => null,
  Legend: () => null,
}));

const renderCharts = (reply) =>
  render(
    <MemoryRouter>
      <HrmsChartsSection me={reply.me} team={reply.team} asOf={reply.as_of} />
    </MemoryRouter>,
  );

describe('HrmsChartsSection (W-122)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useCan.mockReturnValue(false);
  });

  it('renders employee charts (no Team charts) and handles click-through routes', () => {
    renderCharts(employeeReply());

    expect(screen.getByTestId('chart-today-hours')).toBeDefined();
    expect(screen.getByText('Full day: 9 h')).toBeDefined();
    expect(screen.getByTestId('chart-tasks-donut')).toBeDefined();
    expect(screen.getByText('3 overdue')).toBeDefined();
    expect(screen.getByTestId('chart-timesheet-bars')).toBeDefined();
    expect(screen.getByTestId('chart-my-projects')).toBeDefined();
    expect(screen.queryByTestId('charts-team-section')).toBeNull();
    expect(screen.queryByTestId('chart-team-today')).toBeNull();

    fireEvent.click(within(screen.getByTestId('chart-today-hours')).getByTestId('pie'));
    expect(mockNavigate).toHaveBeenCalledWith('/hrms/attendance');

    fireEvent.click(within(screen.getByTestId('chart-tasks-donut')).getByTestId('pie'));
    expect(mockNavigate).toHaveBeenCalledWith('/hrms/my-work');

    fireEvent.click(within(screen.getByTestId('chart-timesheet-bars')).getByTestId('bar-chart'));
    expect(mockNavigate).toHaveBeenCalledWith('/hrms/timesheets/week/2026-09-21');

    fireEvent.click(within(screen.getByTestId('chart-my-projects')).getByTestId('bar-chart'));
    expect(mockNavigate).toHaveBeenCalledWith('/hrms/my-work');
  });

  it('adds Team today (4 segments, non-clickable) and Managed projects for managerReply', () => {
    const { container } = renderCharts(managerReply());

    const teamToday = screen.getByTestId('chart-team-today');
    expect(within(teamToday).getByText('Clocked in')).toBeDefined();
    expect(within(teamToday).getByText('WFH')).toBeDefined();
    expect(within(teamToday).getByText('On leave')).toBeDefined();
    expect(within(teamToday).getByText('Not clocked in')).toBeDefined();
    expect(container.textContent).not.toMatch(/absent/i);

    fireEvent.click(within(teamToday).getByTestId('pie'));
    expect(mockNavigate).not.toHaveBeenCalled();

    fireEvent.click(within(screen.getByTestId('chart-managed-projects')).getByTestId('bar-chart'));
    expect(mockNavigate).toHaveBeenCalledWith('/hrms/projects/p-2');
  });

  it('renders only two Team today segments when away counts are null', () => {
    renderCharts(managerWithoutLeavePermissionReply());

    const teamToday = screen.getByTestId('chart-team-today');
    expect(within(teamToday).getByText('Clocked in')).toBeDefined();
    expect(within(teamToday).getByText('Not clocked in')).toBeDefined();
    expect(within(teamToday).queryByText('WFH')).toBeNull();
    expect(within(teamToday).queryByText('On leave')).toBeNull();
  });

  it('hides charts whose blocks are null', () => {
    const reply = managerReply();
    reply.me.today = null;
    reply.me.tasks = null;
    reply.team.reports = null;
    renderCharts(reply);

    expect(screen.queryByTestId('chart-today-hours')).toBeNull();
    expect(screen.queryByTestId('chart-tasks-donut')).toBeNull();
    expect(screen.queryByTestId('chart-team-today')).toBeNull();
    expect(screen.getByTestId('chart-timesheet-bars')).toBeDefined();
    expect(screen.getByTestId('chart-managed-projects')).toBeDefined();
  });

  it('uses danger token for overdue project bars, warning for due within 7 days, positive otherwise', () => {
    const colors = { positive: 'green-tok', warning: 'amber-tok', danger: 'red-tok' };
    expect(projectBarColor('2026-10-01', 50, '2026-10-04', colors)).toBe('red-tok');
    expect(projectBarColor('2026-10-01', 100, '2026-10-04', colors)).toBe('green-tok');
    expect(projectBarColor('2026-10-10', 80, '2026-10-04', colors)).toBe('amber-tok');
    expect(projectBarColor('2026-10-11', 80, '2026-10-04', colors)).toBe('amber-tok');
    expect(projectBarColor('2026-10-12', 80, '2026-10-04', colors)).toBe('green-tok');
    expect(projectBarColor(null, 20, '2026-10-04', colors)).toBe('green-tok');
  });
});
