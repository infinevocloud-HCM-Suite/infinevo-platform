import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import * as useCanModule from '@shell/screens';
import { SettingsLayout, SETTINGS_MENU_ITEMS, selectedSettingsKey } from './SettingsLayout.jsx';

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
    expect(screen.getByRole('menuitem', { name: /tds deductor/i })).toBeDefined();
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

  it('W-125.5: TDS rates sits right after TDS deductor', () => {
    const keys = SETTINGS_MENU_ITEMS.map((item) => item.key);
    const deductor = keys.indexOf('/payroll/settings/tds-deductor');
    expect(keys[deductor + 1]).toBe('/payroll/settings/tds-rates');
    expect(SETTINGS_MENU_ITEMS[deductor + 1].label).toBe('TDS rates');
  });

  it('W-125.5: the TDS rates path selects its own item, not TDS', () => {
    expect(selectedSettingsKey(SETTINGS_MENU_ITEMS, '/payroll/settings/tds-rates')).toBe('/payroll/settings/tds-rates');
    expect(selectedSettingsKey(SETTINGS_MENU_ITEMS, '/payroll/settings/tds')).toBe('/payroll/settings/tds');
    expect(selectedSettingsKey(SETTINGS_MENU_ITEMS, '/payroll/settings/tds-deductor')).toBe(
      '/payroll/settings/tds-deductor'
    );
  });

  it('W-125.5: a settings manager sees the TDS rates item among the rest', () => {
    render(
      <MemoryRouter initialEntries={['/payroll/settings/tds-rates']}>
        <SettingsLayout>
          <div>Rates</div>
        </SettingsLayout>
      </MemoryRouter>
    );
    expect(screen.getByRole('menuitem', { name: /tds rates/i })).toBeDefined();
    expect(screen.getByRole('menuitem', { name: /pay schedule/i })).toBeDefined();
  });

  it('W-125.5: without payroll.settings.manage only TDS rates is shown', () => {
    useCanModule.useCan.mockImplementation((code) => code === 'payroll.tds_rate.manage');
    render(
      <MemoryRouter initialEntries={['/payroll/settings/tds-rates']}>
        <SettingsLayout>
          <div>Rates</div>
        </SettingsLayout>
      </MemoryRouter>
    );
    const items = screen.getAllByRole('menuitem');
    expect(items).toHaveLength(1);
    expect(items[0].textContent).toMatch(/TDS rates/);
    expect(screen.getByText('Rates')).toBeDefined();
  });
});
