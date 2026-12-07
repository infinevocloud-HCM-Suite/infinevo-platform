import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { MemoryRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { PayeesAndBillsPage, PAYEE_TABS, payeeTabKey } from './PayeesAndBillsPage.jsx';

vi.mock('./PayeesPage.jsx', () => ({ PayeesPage: () => <div data-testid="payees-tab">payees</div> }));
vi.mock('../payeebills/PayeeBillsPage.jsx', () => ({ PayeeBillsPage: () => <div data-testid="bills-tab">bills</div> }));
vi.mock('../payeebills/TdsDeductionsTab.jsx', () => ({
  TdsDeductionsTab: () => <div data-testid="deductions-tab">deductions</div>,
}));

function LocationProbe() {
  return <div data-testid="location">{useLocation().pathname}</div>;
}

const renderAt = (path) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        {PAYEE_TABS.map((t) => (
          <Route key={t.key} path={t.key} element={<><PayeesAndBillsPage /><LocationProbe /></>} />
        ))}
        {/* the old path, as payroll/index.js redirects it */}
        <Route path="/payroll/payee-bills" element={<Navigate to="/payroll/payees/bills" replace />} />
      </Routes>
    </MemoryRouter>
  );

describe('PayeesAndBillsPage', () => {
  it('maps each path to its tab, the Payees tab for anything else', () => {
    expect(payeeTabKey('/payroll/payees')).toBe('/payroll/payees');
    expect(payeeTabKey('/payroll/payees/')).toBe('/payroll/payees');
    expect(payeeTabKey('/payroll/payees/bills')).toBe('/payroll/payees/bills');
    expect(payeeTabKey('/payroll/payees/tds-deductions')).toBe('/payroll/payees/tds-deductions');
    expect(payeeTabKey('/payroll/payees/other')).toBe('/payroll/payees');
  });

  it('one header and three tabs; the page path opens Payees', () => {
    renderAt('/payroll/payees');
    expect(screen.getAllByRole('heading').map((h) => h.textContent)).toEqual(['Payees and bills']);
    expect(screen.getAllByRole('tab').map((t) => t.textContent)).toEqual(['Payees', 'Bills', 'TDS deductions']);
    expect(screen.getByTestId('payees-tab')).toBeDefined();
    expect(screen.queryByTestId('bills-tab')).toBeNull();
  });

  it('the bills and deductions paths open their tabs', () => {
    renderAt('/payroll/payees/bills');
    expect(screen.getByTestId('bills-tab')).toBeDefined();
    fireEvent.click(screen.getByRole('tab', { name: 'TDS deductions' }));
    expect(screen.getByTestId('location').textContent).toBe('/payroll/payees/tds-deductions');
    expect(screen.getByTestId('deductions-tab')).toBeDefined();
    fireEvent.click(screen.getByRole('tab', { name: 'Payees' }));
    expect(screen.getByTestId('location').textContent).toBe('/payroll/payees');
  });

  it('the old Payee bills path opens the Bills tab', () => {
    renderAt('/payroll/payee-bills');
    expect(screen.getByTestId('location').textContent).toBe('/payroll/payees/bills');
    expect(screen.getByTestId('bills-tab')).toBeDefined();
  });
});
