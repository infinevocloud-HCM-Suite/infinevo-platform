import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/react';
import { HrmsKpiRow } from './HrmsKpiRow.jsx';
import { employeeReply, managerReply } from './dashboardFixture.js';

describe('HrmsKpiRow (W-122)', () => {
  it('renders 4 employee KPI tiles including Active projects when team is null', () => {
    const reply = employeeReply();
    render(<HrmsKpiRow me={reply.me} team={reply.team} />);

    expect(screen.getByTestId('kpi-today-hours')).toBeDefined();
    expect(screen.getByText('2:05')).toBeDefined();
    expect(screen.getByText(/Full day: 9 h/)).toBeDefined();
    expect(screen.getByTestId('kpi-open-tasks')).toBeDefined();
    expect(screen.getByText('3 overdue')).toBeDefined();
    expect(screen.getByTestId('kpi-timesheet')).toBeDefined();
    expect(screen.getByTestId('kpi-active-projects')).toBeDefined();
    expect(screen.queryByTestId('kpi-team-clocked-in')).toBeNull();
  });

  it('renders Team clocked in in place of Active projects for a manager and never says absent', () => {
    const reply = managerReply();
    const { container } = render(<HrmsKpiRow me={reply.me} team={reply.team} />);

    expect(screen.getByTestId('kpi-team-clocked-in')).toBeDefined();
    expect(screen.getByText('4 / 6')).toBeDefined();
    expect(screen.getByText('1 not clocked in')).toBeDefined();
    expect(screen.queryByTestId('kpi-active-projects')).toBeNull();
    expect(container.textContent).not.toMatch(/absent/i);
  });

  it('hides null blocks cleanly', () => {
    const reply = managerReply();
    reply.me = null;
    reply.team.projects = null;
    render(<HrmsKpiRow me={reply.me} team={reply.team} />);

    expect(screen.queryByTestId('kpi-today-hours')).toBeNull();
    expect(screen.queryByTestId('kpi-open-tasks')).toBeNull();
    expect(screen.queryByTestId('kpi-timesheet')).toBeNull();
    expect(screen.getByTestId('kpi-team-clocked-in')).toBeDefined();
  });
});
