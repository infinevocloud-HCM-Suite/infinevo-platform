import { describe, it, expect } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import { PayrollKpiRow } from './PayrollKpiRow.jsx';
import { dashboardFixture } from './dashboardFixture.js';

describe('PayrollKpiRow (W-121)', () => {
  it('renders all four tiles with period captions, MoM arrow, and tax beside deductions (never added)', () => {
    const fixture = dashboardFixture();
    render(<PayrollKpiRow months={fixture.months} employees={fixture.employees} />);

    const netTile = screen.getByTestId('kpi-net-pay');
    expect(within(netTile).getByText('₹ 11,40,952.50')).toBeDefined();
    expect(within(netTile).getByText('↑ 3.3% vs Aug 2026')).toBeDefined();
    expect(within(netTile).getByText('Sep 2026 · Computed')).toBeDefined();

    const grossTile = screen.getByTestId('kpi-gross');
    expect(within(grossTile).getByText('₹ 12,38,952.50')).toBeDefined();
    expect(within(grossTile).getByText('Sep 2026 · Computed')).toBeDefined();

    const dedTile = screen.getByTestId('kpi-deductions');
    expect(within(dedTile).getByText('₹ 98,000.00')).toBeDefined();
    expect(within(dedTile).getByText(/of which tax/)).toBeDefined();
    expect(within(dedTile).getByText('₹ 41,000.00')).toBeDefined();
    // Deductions + tax would be 1,39,000.00 — must never appear
    expect(within(dedTile).queryByText('₹ 1,39,000.00')).toBeNull();

    const empTile = screen.getByTestId('kpi-employees');
    expect(within(empTile).getByText('40 paid · 2 skipped')).toBeDefined();
    expect(within(empTile).getByText('42 active today')).toBeDefined();
    expect(within(empTile).getByText('Sep 2026')).toBeDefined();
  });

  it('hides the MoM arrow when only one regular run exists', () => {
    const fixture = dashboardFixture();
    render(<PayrollKpiRow months={[fixture.months[0]]} employees={fixture.employees} />);

    expect(screen.queryByText(/vs /)).toBeNull();
  });

  it('W-126.3: hides money tiles when canViewAmounts is false while keeping Employees tile', () => {
    const fixture = dashboardFixture();
    render(<PayrollKpiRow months={fixture.months} employees={fixture.employees} canViewAmounts={false} />);

    expect(screen.getByTestId('kpi-employees')).toBeDefined();
    expect(screen.queryByTestId('kpi-net-pay')).toBeNull();
    expect(screen.queryByTestId('kpi-gross')).toBeNull();
    expect(screen.queryByTestId('kpi-deductions')).toBeNull();
  });
});
