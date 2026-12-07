import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { MemoryRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import * as useCanModule from '@shell/screens';
import { TdsSettingsTabs, TDS_SECTIONS, visibleTdsSections } from './TdsSettingsTabs.jsx';

vi.mock('./TdsScreen.jsx', () => ({ TdsScreen: () => <div data-testid="salary-tds">salary</div> }));
vi.mock('./TdsDeductorSettings.jsx', () => ({ TdsDeductorSettings: () => <div data-testid="deductor">deductor</div> }));
vi.mock('./TdsRatesScreen.jsx', () => ({ TdsRatesScreen: () => <div data-testid="consultant-rates">rates</div> }));

function LocationProbe() {
  return <div data-testid="location">{useLocation().pathname}</div>;
}

const renderAt = (path) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        {['/payroll/settings/tds', '/payroll/settings/tds/deductor', '/payroll/settings/tds/rates'].map((p) => (
          <Route key={p} path={p} element={<><TdsSettingsTabs /><LocationProbe /></>} />
        ))}
        {/* the old paths, as payroll/index.js redirects them */}
        <Route path="/payroll/settings/tds-deductor" element={<Navigate to="/payroll/settings/tds/deductor" replace />} />
        <Route path="/payroll/settings/tds-rates" element={<Navigate to="/payroll/settings/tds/rates" replace />} />
      </Routes>
    </MemoryRouter>
  );

const officer = (code) => code === 'payroll.settings.manage' || code === 'payroll.tds_rate.manage';
const hr = (code) => code === 'payroll.tds_rate.manage';

describe('TdsSettingsTabs: Payroll settings → TDS', () => {
  beforeEach(() => {
    vi.spyOn(useCanModule, 'useCan').mockImplementation(officer);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('has the three sections in order, at their own paths', () => {
    expect(TDS_SECTIONS.map((s) => [s.label, s.key])).toEqual([
      ['Salary TDS', '/payroll/settings/tds'],
      ['Deductor', '/payroll/settings/tds/deductor'],
      ['Consultant rates', '/payroll/settings/tds/rates'],
    ]);
    expect(visibleTdsSections(true)).toHaveLength(3);
    expect(visibleTdsSections(false).map((s) => s.label)).toEqual(['Consultant rates']);
  });

  it('an officer sees all three tabs and lands on Salary TDS', () => {
    renderAt('/payroll/settings/tds');
    expect(screen.getAllByRole('tab').map((t) => t.textContent)).toEqual(['Salary TDS', 'Deductor', 'Consultant rates']);
    expect(screen.getByTestId('salary-tds')).toBeDefined();
    expect(screen.queryByTestId('consultant-rates')).toBeNull();
  });

  it('each path opens its section, and a tab click changes the path', () => {
    renderAt('/payroll/settings/tds/deductor');
    expect(screen.getByTestId('deductor')).toBeDefined();
    fireEvent.click(screen.getByRole('tab', { name: 'Consultant rates' }));
    expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/tds/rates');
    expect(screen.getByTestId('consultant-rates')).toBeDefined();
  });

  it('HR sees only Consultant rates and lands on it from the TDS tab', () => {
    useCanModule.useCan.mockImplementation(hr);
    renderAt('/payroll/settings/tds');
    expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/tds/rates');
    expect(screen.getAllByRole('tab').map((t) => t.textContent)).toEqual(['Consultant rates']);
    expect(screen.getByTestId('consultant-rates')).toBeDefined();
    expect(screen.queryByTestId('salary-tds')).toBeNull();
  });

  it('HR typing the deductor path lands on Consultant rates', () => {
    useCanModule.useCan.mockImplementation(hr);
    renderAt('/payroll/settings/tds/deductor');
    expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/tds/rates');
    expect(screen.queryByTestId('deductor')).toBeNull();
  });

  it('the old TDS deductor and TDS rates paths open their sections', () => {
    renderAt('/payroll/settings/tds-deductor');
    expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/tds/deductor');
    expect(screen.getByTestId('deductor')).toBeDefined();
  });

  it('the old TDS rates path opens Consultant rates for HR', () => {
    useCanModule.useCan.mockImplementation(hr);
    renderAt('/payroll/settings/tds-rates');
    expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/tds/rates');
    expect(screen.getByTestId('consultant-rates')).toBeDefined();
  });
});
