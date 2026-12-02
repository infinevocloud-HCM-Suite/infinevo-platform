import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { ExitRecord } from './ExitRecord.jsx';
import { exitService } from './exitService.js';

configure({ asyncUtilTimeout: 20000 });

const can = { value: true };
vi.mock('@shell/screens', () => ({
  useCan: () => can.value,
  NotEntitled: () => <div>Not entitled</div>,
}));

vi.mock('@shared/ui/msgHelper.js', () => ({ successMsg: vi.fn(), errorMsg: vi.fn() }));

vi.mock('./exitService.js', () => ({
  exitService: { record: vi.fn() },
}));

// The picker searches core's employees; here it is a plain box that takes the id.
vi.mock('../../core/leave/EmployeePicker.jsx', () => ({
  // eslint-disable-next-line react/prop-types
  EmployeePicker: ({ value, onChange }) => (
    <input aria-label="Employee" value={value || ''} onChange={(e) => onChange(e.target.value || undefined)} />
  ),
}));

const renderForm = () =>
  render(
    <MemoryRouter initialEntries={['/hrms/exits/new']}>
      <Routes>
        <Route path="/hrms/exits/new" element={<ExitRecord />} />
        <Route path="/hrms/exits/:id" element={<div>Exit page</div>} />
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

async function pickReason(text) {
  fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Reason' }));
  const option = await waitFor(() => {
    const found = [...document.querySelectorAll('.ant-select-item-option')].find((o) => o.textContent === text);
    expect(found).toBeTruthy();
    return found;
  });
  fireEvent.click(option);
}

describe('ExitRecord (W-103.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can.value = true;
  });

  it('a termination asks for the notice date and saves, then opens the exit page', async () => {
    exitService.record.mockResolvedValue({ id: 'exit-9' });
    renderForm();
    fireEvent.change(screen.getByLabelText('Employee'), { target: { value: 'emp-1' } });
    await pickReason('Termination by company');
    pickDate('Notice date', '10 Nov 2026');
    pickDate('Last working day', '10 Dec 2026');
    fireEvent.click(screen.getByRole('button', { name: 'Record exit' }));

    await waitFor(() => expect(screen.getByText('Exit page')).toBeDefined());
    expect(exitService.record).toHaveBeenCalledWith({
      employeeId: 'emp-1',
      reason: 'TERMINATION',
      noticeDate: '2026-11-10',
      lastWorkingDay: '2026-12-10',
      requiredNoticeDays: null,
      note: null,
    });
  });

  it('a death asks for no notice date', async () => {
    renderForm();
    await pickReason('Death');
    expect(screen.queryByPlaceholderText('Notice date')).toBeNull();
  });

  it('nothing is sent until the required fields are filled', async () => {
    renderForm();
    fireEvent.click(screen.getByRole('button', { name: 'Record exit' }));
    await waitFor(() => expect(screen.getByText('Choose the employee who is leaving')).toBeDefined());
    expect(exitService.record).not.toHaveBeenCalled();
  });

  it('a 409 from the server is shown', async () => {
    exitService.record.mockRejectedValue({ status: 409, message: 'An exit is already open for this employee' });
    renderForm();
    fireEvent.change(screen.getByLabelText('Employee'), { target: { value: 'emp-1' } });
    await pickReason('Death');
    pickDate('Last working day', '10 Dec 2026');
    fireEvent.click(screen.getByRole('button', { name: 'Record exit' }));
    await waitFor(() =>
      expect(screen.getByTestId('exit-record-error').textContent).toContain('An exit is already open')
    );
  });

  it('without hrms.exit.manage there is no form', () => {
    can.value = false;
    renderForm();
    expect(screen.getByText('Not entitled')).toBeDefined();
  });
});
