import { describe, it, expect } from 'vitest';
import { Navigate } from 'react-router-dom';
import { routes, reducers, portalPanels, employeeTabs } from './index.js';
import payrunReducer from './payrun/payrunSlice.js';
import taxReducer from './tax/taxSlice.js';
import salaryReducer from './salary/salarySlice.js';
import settingsReducer from './settings/settingsSlice.js';

describe('payroll module entry (W-45 §5, W-47.1a §5, W-47.1b §5, §5a, W-47.2 §5, W-47.3 §5, W-47.4 §5, W-47.6 §5)', () => {
  it('registers the dashboard, pay run, settings, officer tax declaration, salary component, prior payroll, claim and deduction routes as elements', () => {
    expect(routes.map((r) => r.path)).toEqual([
      '/payroll/dashboard',
      '/payroll/runs',
      '/payroll/runs/new-off-cycle',
      '/payroll/runs/:id',
      '/payroll/settlements',
      '/payroll/settlements/new',
      '/payroll/settlements/:id',
      '/payroll/settings',
      '/payroll/settings/pay-schedule',
      '/payroll/settings/epf',
      '/payroll/settings/esi',
      '/payroll/settings/professional-tax',
      '/payroll/settings/tds',
      '/payroll/settings/final-settlement',
      '/payroll/settings/bank-files',
      '/payroll/settings/guided-setup',
      '/payroll/settings/fbp',
      '/payroll/settings/tax-declaration',
      '/payroll/settings/tax-declaration/:year',
      '/employees/:employeeId/tax-declaration/:fy',
      '/payroll/components',
      '/payroll/prior-payroll',
      '/payroll/claims',
      '/payroll/claims/:id',
      '/payroll/deductions',
      '/payroll/proof-of-investment',
      '/payroll/proof-of-investment/:proofId',
      '/payroll/tax/recalc-failures',
      '/payroll/tax/form-16',
      '/payroll/tax/form-131',
      '/payroll/form-16',
      '/payroll/settings/form-16',
      '/payroll/tax/tds-return',
      '/payroll/settings/tds-deductor',
      '/payroll/settings/tds-rates',
      '/payroll/payees',
      '/payroll/payee-bills',
    ]);
    routes.forEach((r) => expect(r.element).toBeTruthy());
  });

  it('D-64: /payroll/settings — the menu item path — redirects to the pay schedule screen', () => {
    const settings = routes.find((r) => r.path === '/payroll/settings');
    expect(settings.element.type).toBe(Navigate);
    expect(settings.element.props).toEqual({ to: '/payroll/settings/pay-schedule', replace: true });
  });

  it('W-47 / Defect #10: /payroll/form-16 and /payroll/settings/form-16 redirect to /payroll/tax/form-16', () => {
    const form16Alias = routes.find((r) => r.path === '/payroll/form-16');
    expect(form16Alias.element.type).toBe(Navigate);
    expect(form16Alias.element.props).toEqual({ to: '/payroll/tax/form-16', replace: true });
    expect(form16Alias.mountWith).toEqual(['/payroll/runs', '/payroll/dashboard', '/payroll/settings']);

    const settingsForm16 = routes.find((r) => r.path === '/payroll/settings/form-16');
    expect(settingsForm16.element.type).toBe(Navigate);
    expect(settingsForm16.element.props).toEqual({ to: '/payroll/tax/form-16', replace: true });
    expect(settingsForm16.mountWith).toEqual(['/payroll/runs', '/payroll/dashboard', '/payroll/settings']);

    const mainForm16 = routes.find((r) => r.path === '/payroll/tax/form-16');
    expect(mainForm16.mountWith).toEqual(['/payroll/runs', '/payroll/dashboard', '/payroll/settings']);
  });

  it('W-89: the quarterly TDS return is its own payroll screen, and the deductor is a settings page', () => {
    expect(routes.find((r) => r.path === '/payroll/tax/tds-return')).toBeTruthy();
    const deductor = routes.find((r) => r.path === '/payroll/settings/tds-deductor');
    expect(deductor.element.props.children).toBeTruthy();
  });

  it('W-125.11: Form 131 is its own payroll screen next to Form 16, outside the settings layout', () => {
    const paths = routes.map((r) => r.path);
    expect(paths.indexOf('/payroll/tax/form-131')).toBe(paths.indexOf('/payroll/tax/form-16') + 1);
    const form131 = routes.find((r) => r.path === '/payroll/tax/form-131');
    expect(form131.element).toBeTruthy();
    expect(form131.element.props.children).toBeUndefined();
  });

  it('W-125.6: Payees is its own payroll screen, outside the settings layout', () => {
    const payees = routes.find((r) => r.path === '/payroll/payees');
    expect(payees).toBeTruthy();
    expect(payees.element).toBeTruthy();
    expect(payees.element.props.children).toBeUndefined();
  });

  it('W-125.7: Payee bills is its own payroll screen, outside the settings layout', () => {
    const bills = routes.find((r) => r.path === '/payroll/payee-bills');
    expect(bills).toBeTruthy();
    expect(bills.element).toBeTruthy();
    expect(bills.element.props.children).toBeUndefined();
  });

  it('W-125.5: TDS rates is a settings page inside the settings layout', () => {
    const rates = routes.find((r) => r.path === '/payroll/settings/tds-rates');
    expect(rates.element.props.children).toBeTruthy();
  });

  it('registers the payrun, tax, salary, and settings slices', () => {
    expect(reducers).toEqual({
      payrun: payrunReducer,
      tax: taxReducer,
      salary: salaryReducer,
      settings: settingsReducer,
    });
  });

  it('offers the taxDeclaration, claims, fbp and settlement portal panels as components', () => {
    expect(portalPanels.map((p) => p.code)).toEqual(['taxDeclaration', 'claims', 'fbp', 'settlement']);
    portalPanels.forEach((p) => {
      expect(p.component).toBeTruthy();
      expect(p).not.toHaveProperty('element');
    });
  });

  it('exports employeeTabs for shell composition with Salary, FBP, and Tax declaration tabs', () => {
    expect(employeeTabs).toHaveLength(3);

    expect(employeeTabs[0].key).toBe('salary');
    expect(employeeTabs[0].label).toBe('Salary');
    expect(employeeTabs[0].action).toBe('payroll.salary.read');
    expect(employeeTabs[0].component).toBeTruthy();
    expect(typeof employeeTabs[0].render).toBe('function');

    expect(employeeTabs[1].key).toBe('fbp');
    expect(employeeTabs[1].label).toBe('FBP');
    expect(employeeTabs[1].action).toBe('payroll.fbp.read');
    expect(employeeTabs[1].component).toBeTruthy();
    expect(typeof employeeTabs[1].render).toBe('function');

    expect(employeeTabs[2].key).toBe('tax-declaration');
    expect(employeeTabs[2].label).toBe('Tax declaration');
    expect(employeeTabs[2].action).toBe('payroll.tax_declaration.read');
    expect(employeeTabs[2].component).toBeTruthy();
    expect(typeof employeeTabs[2].render).toBe('function');
  });
});
