/* eslint-disable react/prop-types */
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, within } from '@testing-library/react';
import { MemoryRouter, Routes, Route } from 'react-router-dom';
import { PayrollChartsGrid } from './PayrollChartsGrid.jsx';
import { dashboardFixture } from './dashboardFixture.js';

const mockNavigate = vi.fn();

vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual('react-router-dom');
  return { ...actual, useNavigate: () => mockNavigate };
});

vi.mock('recharts', () => ({
  ResponsiveContainer: ({ children }) => <div data-testid="responsive-container">{children}</div>,
  BarChart: ({ data, children, onClick }) => (
    <div
      data-testid="bar-chart"
      onClick={() => data?.length && onClick?.({ activePayload: [{ payload: data[data.length - 1] }] })}
    >
      {children}
    </div>
  ),
  Bar: ({ name }) => <span data-testid={`bar-${name}`}>{name}</span>,
  LineChart: ({ data, children, onClick }) => (
    <div
      data-testid="line-chart"
      onClick={() => data?.length && onClick?.({ activePayload: [{ payload: data[data.length - 1] }] })}
    >
      {children}
    </div>
  ),
  Line: ({ name }) => <span data-testid={`line-${name}`}>{name}</span>,
  PieChart: ({ children }) => <div data-testid="pie-chart">{children}</div>,
  Pie: ({ data, onClick, children }) => (
    <div data-testid="pie" onClick={onClick}>
      {data?.map((d) => (
        <span key={d.name}>{d.name}</span>
      ))}
      {children}
    </div>
  ),
  Cell: () => null,
  XAxis: () => null,
  YAxis: () => null,
  CartesianGrid: () => null,
  Tooltip: () => null,
  Legend: () => null,
}));

function renderGrid(props = {}) {
  const fixture = dashboardFixture();
  return render(
    <MemoryRouter initialEntries={['/payroll/dashboard']}>
      <Routes>
        <Route
          path="/payroll/dashboard"
          element={
            <PayrollChartsGrid
              months={fixture.months}
              statutory={fixture.statutory}
              employees={fixture.employees}
              fy={2026}
              {...props}
            />
          }
        />
      </Routes>
    </MemoryRouter>
  );
}

describe('PayrollChartsGrid (W-121)', () => {
  beforeEach(() => {
    mockNavigate.mockReset();
  });

  it('renders all 4 chart cards from dashboardFixture and shows skipped reasons', () => {
    renderGrid();

    expect(screen.getByTestId('chart-monthly-payroll')).toBeDefined();
    expect(screen.getByTestId('chart-net-pay-trend')).toBeDefined();
    expect(screen.getByText('Statutory, PAID runs, FY 2026-27')).toBeDefined();
    expect(screen.getByTestId('chart-included-skipped')).toBeDefined();
    expect(screen.getByText('No bank details: 2')).toBeDefined();
    // ESI is 0 in fixture so omitted from statutory slices
    const donut = screen.getByTestId('chart-statutory-donut');
    expect(within(donut).queryByText('ESI')).toBeNull();
    expect(within(donut).getByText('EPF')).toBeDefined();
  });

  it('shows empty state when statutory deductions are all zero', () => {
    renderGrid({
      statutory: {
        epf: { employee: 0, employer: 0 },
        esi: { employee: 0, employer: 0 },
        professional_tax: { employee: 0 },
        tds: { employee: 0 },
      },
    });

    expect(screen.getByText('No statutory deductions yet')).toBeDefined();
  });

  it('navigates to /payroll/runs/run-9 when clicking bar chart or ring, and does not navigate on statutory donut', () => {
    renderGrid();

    fireEvent.click(within(screen.getByTestId('chart-monthly-payroll')).getByTestId('bar-chart'));
    expect(mockNavigate).toHaveBeenCalledWith('/payroll/runs/run-9');

    mockNavigate.mockReset();
    fireEvent.click(within(screen.getByTestId('chart-included-skipped')).getByTestId('pie'));
    expect(mockNavigate).toHaveBeenCalledWith('/payroll/runs/run-9');

    mockNavigate.mockReset();
    fireEvent.click(within(screen.getByTestId('chart-statutory-donut')).getByTestId('pie'));
    expect(mockNavigate).not.toHaveBeenCalled();
  });

  it('W-126.3: hides money charts and shows only Included vs skipped when canViewAmounts is false', () => {
    renderGrid({ canViewAmounts: false });

    expect(screen.getByTestId('chart-included-skipped')).toBeDefined();
    expect(screen.queryByTestId('chart-monthly-payroll')).toBeNull();
    expect(screen.queryByTestId('chart-net-pay-trend')).toBeNull();
    expect(screen.queryByTestId('chart-statutory-donut')).toBeNull();
  });
});
