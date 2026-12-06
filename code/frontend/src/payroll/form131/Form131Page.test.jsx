import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { Form131Page } from './Form131Page';
import { form131Service } from './form131Service';
import * as useCanModule from '@shell/screens';

vi.mock('./form131Service', () => ({
  form131Service: { payees: vi.fn(), statement: vi.fn() },
}));

const list = (over = {}) => ({
  financialYear: '2026-2027',
  quarter: 'Q3',
  dueDate: '2027-02-15',
  filed: true,
  tokenNumber: 'TKN-881',
  filedOn: '2027-01-20',
  deductorSet: true,
  payees: [
    {
      payeeId: 'p1',
      name: 'Acme Consulting LLP',
      panStatus: 'VALID',
      deductions: 2,
      amountPaid: '50000.00',
      tdsDeducted: '5000.00',
      tdsDeposited: '5000.00',
      notCovered: '0.00',
      final: true,
    },
    {
      payeeId: 'p2',
      name: 'Bharat Builders',
      panStatus: 'MISSING',
      deductions: 1,
      amountPaid: '10000.00',
      tdsDeducted: '2000.00',
      tdsDeposited: '1500.00',
      notCovered: '500.00',
      final: false,
    },
  ],
  ...over,
});

const renderPage = () =>
  render(
    <MemoryRouter>
      <Form131Page />
    </MemoryRouter>,
  );

const pickOption = async (testId, label) => {
  const select = screen.getByTestId(testId);
  fireEvent.mouseDown(select.querySelector('.ant-select-selector') || select);
  const option = await screen.findByTitle(label);
  fireEvent.click(option);
};

describe('Form131Page (W-125.11)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    form131Service.payees.mockResolvedValue(list());
  });

  it('lists the payees with TDS, and the quarter filed status, token and due date', async () => {
    renderPage();
    expect(await screen.findByText('Acme Consulting LLP')).toBeTruthy();
    expect(screen.getByText('Bharat Builders')).toBeTruthy();
    expect(screen.getByText('TKN-881')).toBeTruthy();
    expect(screen.getByText('Filed')).toBeTruthy();
    expect(screen.getAllByText('Covered')).toHaveLength(2); // column header and the tag
    expect(screen.getByText(/Not covered/)).toBeTruthy();
    expect(screen.getByText('Final')).toBeTruthy();
    expect(screen.getByText('Draft')).toBeTruthy();
  });

  it('reloads the list when the quarter changes', async () => {
    renderPage();
    await screen.findByText('Acme Consulting LLP');
    const firstQuarter = form131Service.payees.mock.calls[0][1];
    const other = firstQuarter === 'Q1' ? 'Q2 (Jul–Sep)' : 'Q1 (Apr–Jun)';
    await pickOption('form131-quarter', other);
    await waitFor(() => expect(form131Service.payees).toHaveBeenCalledTimes(2));
    expect(form131Service.payees.mock.calls[1][1]).toBe(other.slice(0, 2));
  });

  it('says to set the TDS deductor first, with a link, on 409', async () => {
    form131Service.payees.mockRejectedValueOnce({ status: 409, code: 'CONFLICT', message: 'No deductor' });
    renderPage();
    const alert = await screen.findByTestId('form131-deductor-not-set');
    expect(alert.textContent).toContain('Set the TDS deductor first');
    expect(alert.querySelector('a').getAttribute('href')).toBe('/payroll/settings/tds-deductor');
  });

  it('leaves the deductor link out for a role that cannot manage tax settings', async () => {
    useCanModule.useCan.mockReturnValue(false);
    form131Service.payees.mockRejectedValueOnce({ status: 409, code: 'CONFLICT', message: 'No deductor' });
    renderPage();
    const alert = await screen.findByTestId('form131-deductor-not-set');
    expect(alert.textContent).toContain('Set the TDS deductor first');
    expect(alert.querySelector('a')).toBeNull();
  });

  it('opens the payee statement on click', async () => {
    form131Service.statement.mockResolvedValue({
      title: 'FORM NO. 131',
      financialYear: '2026-2027',
      quarter: 'Q3',
      final: true,
      draftReasons: [],
      deductor: { name: 'Infinevo Test Co' },
      deductee: { name: 'Acme Consulting LLP', pan: 'ABCDE1234F' },
      summary: {},
      rows: [],
    });
    renderPage();
    fireEvent.click(await screen.findByText('Acme Consulting LLP'));
    expect(await screen.findByTestId('form131-statement')).toBeTruthy();
    expect(form131Service.statement.mock.calls[0][2]).toBe('p1');
  });
});
