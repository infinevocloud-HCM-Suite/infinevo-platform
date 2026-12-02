import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import { MemoryRouter, Routes, Route, useLocation } from 'react-router-dom';
import dayjs from 'dayjs';
import { NavigationProvider } from '../../navigation/useNavigation.js';
import { MyHome } from './MyHome.jsx';
import { portalService } from '../portalService.js';
import { holidayService } from '../../../core/holiday/holidayService.js';
import { onboardingService } from '../../../core/onboarding/onboardingService.js';
import { attendanceService } from '../../../hrms/attendance/attendanceService.js';

const ALL = ['profile', 'leave', 'wfh', 'payslips', 'timesheet', 'onboarding'].map((code) => ({ code, title: code }));
const PROFILE_ONLY = [{ code: 'profile', title: 'My Profile' }];

const day = (offset) => dayjs().add(offset, 'day').format('YYYY-MM-DD');

function Where() {
  const location = useLocation();
  return <div data-testid="where">{location.pathname}</div>;
}

function renderHome({ panels = ALL, actions = [], modules = [], items = [] } = {}) {
  return render(
    <NavigationProvider value={{ items, actions, modules, loading: false, error: null }}>
      <MemoryRouter initialEntries={['/me']}>
        <Routes>
          <Route path="/me" element={<MyHome panels={panels} />} />
          <Route path="*" element={<Where />} />
        </Routes>
      </MemoryRouter>
    </NavigationProvider>
  );
}

function mockAll() {
  return {
    profile: vi.spyOn(portalService, 'getProfile').mockResolvedValue({ id: 'e1', firstName: 'Asha', lastName: 'Rao', workLocationId: 'loc-pune' }),
    balances: vi.spyOn(portalService, 'getLeaveBalances').mockResolvedValue([
      { leaveTypeId: 'cl', consumedDays: 2, remainingDays: 8, pendingDays: 1, availableDays: 7 },
      { leaveTypeId: 'x', consumedDays: 0, remainingDays: 4, pendingDays: 0, availableDays: 4, expired: true },
    ]),
    leaveRequests: vi.spyOn(portalService, 'getLeaveRequests').mockImplementation(async (params) =>
      params?.status === 'PENDING'
        ? { content: [{ id: 'lr-2', leaveTypeName: 'Casual Leave', fromDate: day(20), toDate: day(21), status: 'PENDING' }] }
        : {
            content: [
              { id: 'lr-old', leaveTypeName: 'Sick Leave', fromDate: day(-10), toDate: day(-9), status: 'APPROVED' },
              { id: 'lr-next', leaveTypeName: 'Earned Leave', fromDate: day(5), toDate: day(6), status: 'APPROVED' },
            ],
          }
    ),
    wfhBalance: vi.spyOn(portalService, 'getWfhBalance').mockResolvedValue({ entitledDays: 12, availableDays: 9 }),
    wfhRequests: vi.spyOn(portalService, 'getWfhRequests').mockResolvedValue([
      { id: 'w-1', fromDate: day(3), toDate: day(3), status: 'PENDING' },
      { id: 'w-2', fromDate: day(1), toDate: day(1), status: 'APPROVED' },
    ]),
    payslips: vi.spyOn(portalService, 'getPayslips').mockResolvedValue({
      content: [{ payrun_id: 'pr-9', period: '2026-11', net_pay: '54321.00', paid_on: '2026-11-30' }],
      totalElements: 1,
    }),
    timesheet: vi.spyOn(portalService, 'getTimesheet').mockResolvedValue({ status: 'success', message: 'ok', data: null }),
    holidays: vi.spyOn(holidayService, 'between').mockResolvedValue([
      { id: 'h1', name: 'New Year', from: day(30), to: day(30) },
      { id: 'h2', name: 'Republic Day', from: day(55), to: day(55) },
      { id: 'h3', name: 'Christmas', from: day(10), to: day(10) },
      { id: 'h4', name: 'Holi', from: day(80), to: day(80) },
    ]),
    onboarding: vi.spyOn(onboardingService, 'getMyProgress').mockResolvedValue({
      tasks: [
        { id: 't1', status: 'COMPLETED' },
        { id: 't2', status: 'PENDING' },
      ],
    }),
    today: vi.spyOn(attendanceService, 'today').mockResolvedValue({ date: day(0), sessions: [], workedMinutes: 0 }),
  };
}

describe('MyHome (W-123 §8)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('greets the employee by name and fills every block the held panels allow', async () => {
    const calls = mockAll();
    renderHome({ actions: ['core.holiday.read', 'hrms.attendance.mark'], modules: ['HRMS'] });

    expect(await screen.findByText('Hello, Asha Rao')).toBeDefined();
    expect(screen.getByTestId('home-clock')).toBeDefined();
    await waitFor(() => expect(calls.today).toHaveBeenCalled());

    // Leave tile: 7 available (the expired balance is left out), 1 pending - the leaveTotals rule.
    const leaveTile = await screen.findByTestId('home-tile-leave');
    await waitFor(() => expect(within(leaveTile).getByText('7')).toBeDefined());
    expect(within(leaveTile).getByText('1 days pending')).toBeDefined();
    await waitFor(() => expect(within(screen.getByTestId('home-tile-wfh')).getByText('9')).toBeDefined());
    await waitFor(() => expect(within(screen.getByTestId('home-tile-payslip')).getByText('Nov 2026')).toBeDefined());

    // Coming up: the first three holidays by date, and approved leave that has not ended.
    await waitFor(() => expect(screen.getAllByTestId('home-holiday')).toHaveLength(3));
    expect(screen.getAllByTestId('home-holiday').map((el) => el.textContent)).toEqual([
      expect.stringContaining('Christmas'),
      expect.stringContaining('New Year'),
      expect.stringContaining('Republic Day'),
    ]);
    // The employee's own work location is sent, or the default calendar would answer.
    expect(calls.holidays).toHaveBeenCalledWith({ workLocationId: 'loc-pune', from: day(0), to: day(90) });
    const upcoming = await screen.findAllByTestId('home-upcoming-leave');
    expect(upcoming).toHaveLength(1);
    expect(upcoming[0].textContent).toContain('Earned Leave');

    // To do: a task still waiting on the employee is the reminder.
    expect(await screen.findByText('Finish your onboarding tasks')).toBeDefined();
    expect(calls.payslips).toHaveBeenCalledWith(0, 1);
    expect(calls.leaveRequests).toHaveBeenCalledWith({ status: 'PENDING' });
    expect(calls.leaveRequests).toHaveBeenCalledWith({ status: 'APPROVED' });
  });

  it('draws no block, and makes no call, for a panel the user does not hold', async () => {
    const calls = mockAll();
    renderHome({ panels: PROFILE_ONLY });

    expect(await screen.findByText('Hello, Asha Rao')).toBeDefined();
    for (const id of ['home-tile-leave', 'home-tile-wfh', 'home-tile-payslip', 'home-pending', 'home-todo', 'home-coming-up', 'home-clock']) {
      expect(screen.queryByTestId(id), id).toBeNull();
    }
    expect(screen.queryByTestId('home-quick-actions')).toBeNull();
    expect(calls.profile).toHaveBeenCalledTimes(1);
    for (const key of ['balances', 'leaveRequests', 'wfhBalance', 'wfhRequests', 'payslips', 'timesheet', 'holidays', 'onboarding', 'today']) {
      expect(calls[key], key).not.toHaveBeenCalled();
    }
  });

  it('drops the onboarding reminder once every task is completed, waived or submitted', async () => {
    const calls = mockAll();
    calls.onboarding.mockResolvedValue({
      tasks: [
        { id: 't1', status: 'COMPLETED' },
        { id: 't2', status: 'WAIVED' },
        { id: 't3', status: 'SUBMITTED' },
      ],
    });
    renderHome({ actions: ['core.holiday.read'], modules: [] });

    await waitFor(() => expect(calls.onboarding).toHaveBeenCalled());
    expect(await screen.findByText('Hello, Asha Rao')).toBeDefined();
    await waitFor(() => expect(screen.queryByText('Finish your onboarding tasks')).toBeNull());
  });

  it('makes no holiday call without core.holiday.read', async () => {
    const calls = mockAll();
    renderHome({ actions: [] });

    expect(await screen.findByText('Hello, Asha Rao')).toBeDefined();
    await waitFor(() => expect(screen.getAllByTestId('home-upcoming-leave')).toHaveLength(1));
    expect(calls.holidays).not.toHaveBeenCalled();
    expect(screen.queryByTestId('home-holiday')).toBeNull();
  });

  it('lists pending leave and WFH in one list, oldest start date first', async () => {
    mockAll();
    renderHome();

    const pending = await screen.findByTestId('home-pending');
    await waitFor(() => expect(within(pending).getAllByTestId('home-pending-row')).toHaveLength(2));
    const rows = within(pending).getAllByTestId('home-pending-row');
    expect(rows[0].textContent).toContain('WFH');
    expect(rows[1].textContent).toContain('Casual Leave');

    fireEvent.click(rows[1]);
    expect(screen.getByTestId('where').textContent).toBe('/me/leave/requests/lr-2');
  });

  it('shows Regularize only when the navigation feed holds its path', async () => {
    mockAll();
    const { unmount } = renderHome({ panels: PROFILE_ONLY });
    expect(await screen.findByText('Hello, Asha Rao')).toBeDefined();
    expect(screen.queryByRole('button', { name: /regularize/i })).toBeNull();
    unmount();

    renderHome({
      panels: PROFILE_ONLY,
      items: [{ key: 'hrms', children: [{ key: 'hrms.regularizations', path: '/hrms/regularizations' }] }],
    });
    fireEvent.click(await screen.findByRole('button', { name: /regularize/i }));
    expect(screen.getByTestId('where').textContent).toBe('/hrms/regularizations');
  });

  it("reads a null timesheet as Start this week's timesheet, a draft as Submit", async () => {
    mockAll();
    const { unmount } = renderHome();
    expect(await screen.findByText("Start this week's timesheet")).toBeDefined();
    unmount();

    vi.spyOn(portalService, 'getTimesheet').mockResolvedValue({ status: 'success', data: { id: 't1', status: 'DRAFT' } });
    renderHome();
    expect(await screen.findByText("Submit this week's timesheet")).toBeDefined();
  });

  it('keeps the other blocks standing when one call fails', async () => {
    mockAll();
    vi.spyOn(portalService, 'getLeaveBalances').mockRejectedValue({ message: 'Balances down' });
    renderHome();

    expect(await screen.findByTestId('home-tile-leave-error')).toBeDefined();
    expect(screen.getByText('Balances down')).toBeDefined();
    await waitFor(() => expect(within(screen.getByTestId('home-tile-wfh')).getByText('9')).toBeDefined());
    await waitFor(() => expect(within(screen.getByTestId('home-tile-payslip')).getByText('Nov 2026')).toBeDefined());
    expect(screen.getByText('Hello, Asha Rao')).toBeDefined();
  });

  it.each([
    ['Apply leave', /apply leave/i, '/me/leave/apply'],
    ['Apply WFH', /apply wfh/i, '/me/wfh/apply'],
    ['View payslip', /view payslip/i, '/me/payslips/pr-9'],
  ])('quick action %s opens its screen', async (_label, name, path) => {
    mockAll();
    renderHome();

    fireEvent.click(await screen.findByRole('button', { name }));
    expect(screen.getByTestId('where').textContent).toBe(path);
  });
});
