import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import * as useCanModule from '@shell/screens';
import { SettlementStart } from './SettlementStart.jsx';
import { settlementService } from './settlementService.js';
import { draftSettlement } from './settlementFixtures.js';

vi.mock('./settlementService.js', () => ({
  settlementService: { preview: vi.fn(), start: vi.fn() },
}));

// The picker searches core's employees; here it is a plain box that takes the id.
vi.mock('../claims/EmployeeSelect.jsx', () => ({
  // eslint-disable-next-line react/prop-types
  EmployeeSelect: ({ value, onChange }) => (
    <input aria-label="Employee" value={value || ''} onChange={(e) => onChange(e.target.value || undefined)} />
  ),
}));

const renderStart = () =>
  render(
    <MemoryRouter initialEntries={['/payroll/settlements/new']}>
      <Routes>
        <Route path="/payroll/settlements/new" element={<SettlementStart />} />
        <Route path="/payroll/settlements/:id" element={<div>Settlement detail</div>} />
      </Routes>
    </MemoryRouter>
  );

function pickDate(placeholder, text) {
  const input = screen.getByPlaceholderText(placeholder);
  fireEvent.mouseDown(input);
  fireEvent.focus(input);
  fireEvent.change(input, { target: { value: text } });
  fireEvent.keyDown(input, { key: 'Enter', code: 'Enter', keyCode: 13 });
  fireEvent.blur(input);
}

async function pickOption(label, text) {
  fireEvent.mouseDown(screen.getByRole('combobox', { name: label }));
  const option = await waitFor(() => {
    const found = [...document.querySelectorAll('.ant-select-item-option')].find((o) => o.textContent === text);
    expect(found).toBeTruthy();
    return found;
  });
  fireEvent.click(option);
}

async function fillRequired() {
  fireEvent.change(screen.getByLabelText('Employee'), { target: { value: 'emp-1' } });
  pickDate('Last working day', '30 Nov 2026');
  await pickOption('Reason', 'Resignation');
}

const BODY = {
  employeeId: 'emp-1',
  lastWorkingDay: '2026-11-30',
  noticeGivenOn: null,
  reason: 'RESIGNATION',
  requiredNoticeDays: null,
  salaryHeld: false,
};

describe('SettlementStart (W-90.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
  });

  it('offers the five reasons in words and explains the optional fields', async () => {
    renderStart();

    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Reason' }));
    await waitFor(() => expect(document.querySelectorAll('.ant-select-item-option').length).toBe(5));
    expect([...document.querySelectorAll('.ant-select-item-option')].map((o) => o.textContent)).toEqual([
      'Resignation',
      'Retirement',
      'Termination by company',
      'Death',
      'Disablement',
    ]);
    expect(
      screen.getByText(
        'The resignation date, or the day the company gave notice. Leave empty if not known: notice will not be worked out.'
      )
    ).toBeDefined();
    expect(screen.getByText('If off, the normal monthly pay run pays the last month.')).toBeDefined();
    expect(screen.getByPlaceholderText("Uses the employee's notice period")).toBeDefined();
  });

  it('does not call the server until the required fields are filled', async () => {
    renderStart();

    fireEvent.click(screen.getByRole('button', { name: 'Preview' }));

    expect(await screen.findByText('Choose the employee who is leaving')).toBeDefined();
    expect(screen.getByText('Enter the last working day')).toBeDefined();
    expect(settlementService.preview).not.toHaveBeenCalled();
  });

  it('Preview shows the drafted lines, notes and totals without saving', async () => {
    settlementService.preview.mockResolvedValue(draftSettlement({ id: null }));
    renderStart();
    await fillRequired();

    fireEvent.click(screen.getByRole('button', { name: 'Preview' }));

    await waitFor(() => expect(settlementService.preview).toHaveBeenCalledWith(BODY));
    const preview = await screen.findByTestId('settlement-preview');
    expect(preview.textContent).toContain('Leave encashment');
    expect(preview.textContent).toContain('No notice pay is due.');
    expect(preview.textContent).toContain('Net payable');
    expect(preview.textContent).toContain('₹ 2,05,000.00');
    // Read-only: no edit action in a preview.
    expect(screen.queryByRole('button', { name: /^Edit/ })).toBeNull();
    expect(settlementService.start).not.toHaveBeenCalled();
  });

  it('shows the server field errors on the fields', async () => {
    settlementService.start.mockRejectedValue({
      status: 400,
      code: 'VALIDATION_FAILED',
      message: 'Validation failed',
      fieldErrors: { lastWorkingDay: 'must be on or after the joining date (2027-01-01)' },
    });
    renderStart();
    await fillRequired();

    fireEvent.click(screen.getByRole('button', { name: 'Start settlement' }));

    expect(
      await screen.findByText('Last working day must be on or after the joining date (1 Jan 2027)')
    ).toBeDefined();
    expect(screen.queryByText('Settlement detail')).toBeNull();
  });

  it('shows a 409 as an alert', async () => {
    settlementService.start.mockRejectedValue({
      status: 409,
      code: 'CONFLICT',
      message: 'This employee already has a settlement in progress',
      fieldErrors: {},
    });
    renderStart();
    await fillRequired();

    fireEvent.click(screen.getByRole('button', { name: 'Start settlement' }));

    const alert = await screen.findByTestId('settlement-start-error');
    expect(alert.textContent).toContain('This employee already has a settlement in progress');
  });

  it('Start settlement saves and opens the settlement', async () => {
    settlementService.start.mockResolvedValue(draftSettlement({ id: 's-new' }));
    renderStart();
    await fillRequired();
    fireEvent.click(screen.getByRole('switch'));

    fireEvent.click(screen.getByRole('button', { name: 'Start settlement' }));

    await waitFor(() => expect(settlementService.start).toHaveBeenCalledWith({ ...BODY, salaryHeld: true }));
    expect(await screen.findByText('Settlement detail')).toBeDefined();
  });

  it('without payroll.settlement.manage there is no form', () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    renderStart();

    expect(screen.getByText('You do not have permission to start a settlement.')).toBeDefined();
    expect(screen.queryByRole('button', { name: 'Start settlement' })).toBeNull();
  });
});
