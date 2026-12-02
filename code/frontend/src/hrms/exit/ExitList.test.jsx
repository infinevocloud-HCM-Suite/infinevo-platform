import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { ExitList } from './ExitList.jsx';
import { exitService } from './exitService.js';

configure({ asyncUtilTimeout: 20000 });

const can = { value: true };
vi.mock('@shell/screens', () => ({
  useCan: () => can.value,
}));

vi.mock('./exitService.js', () => ({
  exitService: { list: vi.fn() },
}));

const ROWS = [
  {
    id: 'exit-1',
    employeeId: 'emp-1',
    employeeName: 'Asha Rao',
    employeeNumber: 'E-001',
    reason: 'RESIGNATION',
    status: 'CONFIRMED',
    lastWorkingDay: '2026-12-10',
    clearanceDone: 3,
    clearanceTotal: 6,
    dueToBeMarkedAsLeft: true,
    settlementStatus: 'DRAFT',
  },
  {
    id: 'exit-2',
    employeeId: 'emp-2',
    employeeName: 'Vikram Shah',
    employeeNumber: 'E-002',
    reason: 'TERMINATION',
    status: 'WAITING_HR',
    lastWorkingDay: '2026-12-31',
    clearanceDone: 0,
    clearanceTotal: 0,
    dueToBeMarkedAsLeft: false,
    settlementStatus: null,
  },
];

const renderList = () =>
  render(
    <MemoryRouter initialEntries={['/hrms/exits']}>
      <Routes>
        <Route path="/hrms/exits" element={<ExitList />} />
        <Route path="/hrms/exits/new" element={<div>Record form</div>} />
        <Route path="/hrms/exits/:id" element={<div>Exit page</div>} />
      </Routes>
    </MemoryRouter>
  );

describe('ExitList (W-103.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can.value = true;
    exitService.list.mockResolvedValue(ROWS);
  });

  it('lists open exits with the stage, the clearance count, the settlement and who is due', async () => {
    renderList();
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
    expect(exitService.list).toHaveBeenCalledWith('open');
    expect(screen.getByText('Confirmed')).toBeDefined();
    expect(screen.getByText('Waiting for HR')).toBeDefined();
    expect(screen.getByText('3 of 6')).toBeDefined();
    expect(screen.getByText('Draft')).toBeDefined();
    expect(screen.getByText('Due to be marked as left', { selector: '.ant-typography' })).toBeDefined();
    expect(screen.getByText('Termination by company')).toBeDefined();
  });

  it('the due filter asks the server for who is due to be marked as left', async () => {
    renderList();
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
    fireEvent.click(screen.getByText('Due to be marked as left', { selector: '.ant-segmented-item-label' }));
    await waitFor(() => expect(exitService.list).toHaveBeenLastCalledWith('due'));
  });

  it('a row opens the exit page; Record an exit opens the form for HR', async () => {
    renderList();
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
    fireEvent.click(screen.getByText('Record an exit'));
    await waitFor(() => expect(screen.getByText('Record form')).toBeDefined());
  });

  it('opens the exit page from its row', async () => {
    renderList();
    await waitFor(() => expect(screen.getByText('Vikram Shah')).toBeDefined());
    fireEvent.click(screen.getByText('Vikram Shah'));
    await waitFor(() => expect(screen.getByText('Exit page')).toBeDefined());
  });

  it('a manager without manage sees no Record button', async () => {
    can.value = false;
    renderList();
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
    expect(screen.queryByText('Record an exit')).toBeNull();
  });

  it('a failed read shows the error with Retry', async () => {
    exitService.list.mockRejectedValueOnce({ status: 500, message: 'Busy' });
    renderList();
    await waitFor(() => expect(screen.getByText('Could not load the exits')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: /retry/i }));
    await waitFor(() => expect(screen.getByText('Asha Rao')).toBeDefined());
  });
});
