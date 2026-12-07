import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import * as useCanModule from '@shell/screens';
import { SettingsIndexRedirect, SettingsLayout, SETTINGS_MENU_ITEMS, selectedSettingsKey } from './SettingsLayout.jsx';

function LocationProbe() {
  return <div data-testid="location">{useLocation().pathname}</div>;
}

describe('SettingsLayout component (W-47.1b §5, §5a, §7)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockImplementation((code) => code === 'payroll.settings.manage');
  });

  it('renders all six menu items including the sixth Tax declaration entry', () => {
    render(
      <MemoryRouter initialEntries={['/payroll/settings/pay-schedule']}>
        <SettingsLayout>
          <div>Settings Content</div>
        </SettingsLayout>
      </MemoryRouter>
    );

    expect(screen.getByText('Payroll Settings')).toBeDefined();
    expect(screen.getByText('Settings Content')).toBeDefined();

    // Verify all 6 menu entries
    expect(screen.getByRole('menuitem', { name: /pay schedule/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /epf/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /esi/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /professional tax/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /(^|\s)tds$/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /flexible benefit plan/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /tax declaration/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /form 16/i })).toBeDefined();
    // W-90.4: leave and notice day rates and the gratuity wage.
    expect(screen.getByRole('menuitem', { name: /final settlement/i })).toBeDefined();
  });

  it('D-141: TDS sits right after Professional Tax and before the Flexible Benefit Plan', () => {
    const keys = SETTINGS_MENU_ITEMS.map((item) => item.key);
    const tds = keys.indexOf('/payroll/settings/tds');
    expect(tds).toBe(keys.indexOf('/payroll/settings/professional-tax') + 1);
    expect(keys[tds + 1]).toBe('/payroll/settings/fbp');
    expect(SETTINGS_MENU_ITEMS[tds].label).toBe('TDS');
  });

  it('TDS is one item: the old TDS deductor and TDS rates items are gone', () => {
    const keys = SETTINGS_MENU_ITEMS.map((item) => item.key);
    expect(keys).not.toContain('/payroll/settings/tds-deductor');
    expect(keys).not.toContain('/payroll/settings/tds-rates');
    expect(SETTINGS_MENU_ITEMS.filter((item) => /tds/i.test(item.label))).toHaveLength(1);
  });

  it('the TDS sections select the TDS item', () => {
    expect(selectedSettingsKey(SETTINGS_MENU_ITEMS, '/payroll/settings/tds')).toBe('/payroll/settings/tds');
    expect(selectedSettingsKey(SETTINGS_MENU_ITEMS, '/payroll/settings/tds/deductor')).toBe('/payroll/settings/tds');
    expect(selectedSettingsKey(SETTINGS_MENU_ITEMS, '/payroll/settings/tds/rates')).toBe('/payroll/settings/tds');
  });

  it('a settings manager sees the TDS item among the rest', () => {
    render(
      <MemoryRouter initialEntries={['/payroll/settings/tds/rates']}>
        <SettingsLayout>
          <div>Rates</div>
        </SettingsLayout>
      </MemoryRouter>
    );
    expect(screen.getByRole('menuitem', { name: /(^|\s)tds$/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /pay schedule/i })).toBeDefined();
  });

  it('W-125.5: without payroll.settings.manage only TDS is shown', () => {
    useCanModule.useCan.mockImplementation((code) => code === 'payroll.tds_rate.manage');
    render(
      <MemoryRouter initialEntries={['/payroll/settings/tds/rates']}>
        <SettingsLayout>
          <div>Rates</div>
        </SettingsLayout>
      </MemoryRouter>
    );
    const items = screen.getAllByRole('menuitem');
    expect(items).toHaveLength(1);
    expect(items[0].textContent).toMatch(/^TDS$/);
    expect(screen.getByText('Rates')).toBeDefined();
  });

  const landing = () =>
    render(
      <MemoryRouter initialEntries={['/payroll/settings']}>
        <Routes>
          <Route path="/payroll/settings" element={<SettingsIndexRedirect />} />
          <Route path="*" element={<LocationProbe />} />
        </Routes>
      </MemoryRouter>
    );

  it('D-64: /payroll/settings opens a settings manager on the pay schedule', () => {
    landing();
    expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/pay-schedule');
  });

  it('HR (TDS rates only) lands on TDS, Consultant rates', () => {
    useCanModule.useCan.mockImplementation((code) => code === 'payroll.tds_rate.manage');
    landing();
    expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/tds/rates');
  });

  it('HR typing another settings path lands on Consultant rates and that screen never mounts (no 403 read)', () => {
    useCanModule.useCan.mockImplementation((code) => code === 'payroll.tds_rate.manage');
    const PaySchedule = vi.fn(() => <div>Pay schedule</div>);
    for (const path of ['/payroll/settings/pay-schedule', '/payroll/settings/epf', '/payroll/settings/bank-files']) {
      const { unmount } = render(
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route
              path="/payroll/settings/:screen"
              element={
                <SettingsLayout>
                  <PaySchedule />
                </SettingsLayout>
              }
            />
            <Route path="/payroll/settings/tds/rates" element={<LocationProbe />} />
          </Routes>
        </MemoryRouter>
      );
      expect(screen.getByTestId('location').textContent).toBe('/payroll/settings/tds/rates');
      unmount();
    }
    expect(PaySchedule).not.toHaveBeenCalled();
  });

  it('a settings manager on another settings path stays there', () => {
    render(
      <MemoryRouter initialEntries={['/payroll/settings/pay-schedule']}>
        <SettingsLayout>
          <div>Pay schedule</div>
        </SettingsLayout>
      </MemoryRouter>
    );
    expect(screen.getByText('Pay schedule')).toBeDefined();
  });
});
