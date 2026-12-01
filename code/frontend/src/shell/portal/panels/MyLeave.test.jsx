import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import { MyLeave } from './MyLeave.jsx';
import { portalService } from '../portalService.js';

// The payloads below are the server's own shapes: a Spring page for leave requests
// (LeaveRequestResponse rows under `content`) and a plain list of LeaveBalanceResponse. The
// documents panel is core's MyDocumentsPanel now (W-73.5), tested beside it. A panel that reads any other field name shows an empty
// table and zero balances while looking finished.
describe('Portal panels read the fields the server sends (W-25)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('MyLeave shows the requests in a page and the remaining days of each balance', async () => {
    vi.spyOn(portalService, 'getLeaveRequests').mockResolvedValue({
      content: [
        {
          id: 'req-1',
          leaveTypeId: 'type-cl',
          fromDate: '2026-10-05',
          toDate: '2026-10-06',
          workingDays: 2,
          reason: 'Family function',
          status: 'APPROVED',
        },
      ],
      totalElements: 1,
    });
    vi.spyOn(portalService, 'getLeaveBalances').mockResolvedValue([
      {
        leaveTypeId: 'type-cl',
        leaveTypeCode: 'CL',
        leaveTypeName: 'Casual Leave',
        entitlementDays: 12,
        consumedDays: 2,
        remainingDays: 10,
      },
    ]);

    render(<MyLeave />);

    await waitFor(() => {
      expect(screen.getByText('Family function')).toBeDefined();
    });
    expect(screen.getByText('2 day(s)')).toBeDefined();
    expect(screen.getByText('Approved')).toBeDefined();
    expect(screen.queryByText('APPROVED')).toBeNull();
    // Dates read as dates, never the ISO string (D-78).
    expect(screen.getByText('5 Oct 2026')).toBeDefined();
    expect(screen.queryByText('2026-10-05')).toBeNull();
    // The balance card and the request row both name the type, from the balance.
    expect(screen.getAllByText('Casual Leave').length).toBe(2);
    expect(screen.getAllByText('10').length).toBeGreaterThanOrEqual(1);
    // Each balance is an equal-height card with a meter of days used out of the total (D-53).
    expect(screen.getByText('Used: 2 of 12 days')).toBeDefined();
    const card = screen.getByTestId('leave-balance-card');
    expect(card.style.height).toBe('100%');
    const meter = card.querySelector('.ant-progress');
    expect(meter).not.toBeNull();
    expect(meter.getAttribute('aria-valuenow')).toBe('17');
  });

  it('D-158 / W-77.2: MyLeave hides expired leave balances until Expired Leave button is clicked and lists them last', async () => {
    vi.spyOn(portalService, 'getLeaveRequests').mockResolvedValue({ content: [], totalElements: 0 });
    vi.spyOn(portalService, 'getLeaveBalances').mockResolvedValue([
      { leaveTypeId: 'type-co', leaveTypeName: 'Comp Off', consumedDays: 0, remainingDays: 13, expired: true },
      { leaveTypeId: 'type-cl', leaveTypeName: 'Casual Leave', consumedDays: 1, remainingDays: 7, expired: false },
    ]);

    render(<MyLeave />);

    await waitFor(() => expect(screen.getAllByTestId('leave-balance-card')).toHaveLength(1));
    expect(screen.getByTestId('leave-balance-card').textContent).toContain('Casual Leave');
    expect(screen.queryByText('Comp Off')).toBeNull();
    expect(screen.queryByText('Expired')).toBeNull();

    const expiredBtn = screen.getByRole('button', { name: /Expired Leave/i });
    expect(expiredBtn.getAttribute('aria-pressed')).toBe('false');
    fireEvent.click(expiredBtn);

    await waitFor(() => expect(screen.getAllByTestId('leave-balance-card')).toHaveLength(2));
    const [first, second] = screen.getAllByTestId('leave-balance-card');
    expect(first.textContent).toContain('Casual Leave');
    expect(first.textContent).toContain('days available');
    expect(first.textContent).not.toContain('Expired');
    expect(second.textContent).toContain('Comp Off');
    expect(second.textContent).toContain('Expired');
    expect(second.textContent).toContain('days (expired)');

    const hideBtn = screen.getByRole('button', { name: /Hide Expired Leave/i });
    expect(hideBtn.getAttribute('aria-pressed')).toBe('true');
    fireEvent.click(hideBtn);

    await waitFor(() => expect(screen.getAllByTestId('leave-balance-card')).toHaveLength(1));
    expect(screen.queryByText('Comp Off')).toBeNull();
  });

  it('D-158: MyLeave hides Expired Leave button when no balances are expired and handles all-expired balances', async () => {
    vi.spyOn(portalService, 'getLeaveRequests').mockResolvedValue({ content: [], totalElements: 0 });
    const balSpy = vi.spyOn(portalService, 'getLeaveBalances').mockResolvedValue([
      { leaveTypeId: 'type-cl', leaveTypeName: 'Casual Leave', remainingDays: 10, expired: false },
    ]);

    const { unmount } = render(<MyLeave />);
    await waitFor(() => expect(screen.getByTestId('leave-balance-card')).toBeDefined());
    expect(screen.queryByRole('button', { name: /Expired Leave/i })).toBeNull();
    unmount();

    balSpy.mockResolvedValue([
      { leaveTypeId: 'type-old', leaveTypeName: 'Old Carryover', remainingDays: 4, expired: true },
    ]);
    render(<MyLeave />);

    await waitFor(() => expect(screen.getByTestId('no-active-leave-balances')).toBeDefined());
    expect(screen.queryAllByTestId('leave-balance-card')).toHaveLength(0);

    fireEvent.click(screen.getByRole('button', { name: /Expired Leave/i }));
    await waitFor(() => expect(screen.getAllByTestId('leave-balance-card')).toHaveLength(1));
    expect(screen.getByTestId('leave-balance-card').textContent).toContain('Old Carryover');
  });

  it('D-138: MyLeave displays available days deducting pending requests and displays pending badge', async () => {
    vi.spyOn(portalService, 'getLeaveRequests').mockResolvedValue({ content: [], totalElements: 0 });
    vi.spyOn(portalService, 'getLeaveBalances').mockResolvedValue([
      {
        leaveTypeId: 'type-cl',
        leaveTypeName: 'Casual Leave',
        entitlementDays: 12,
        consumedDays: 0,
        remainingDays: 12,
        pendingDays: 3,
        availableDays: 9,
        expired: false,
      },
    ]);

    render(<MyLeave />);

    await waitFor(() => expect(screen.getByTestId('leave-balance-card')).toBeDefined());
    expect(screen.getAllByText('9').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('3 pending')).toBeDefined();
  });

  it('D-139: MyLeave renders Leave Balance button navigating to /me/leave-balance', async () => {
    const handleNavigate = vi.fn();
    vi.spyOn(portalService, 'getLeaveRequests').mockResolvedValue({ content: [], totalElements: 0 });
    vi.spyOn(portalService, 'getLeaveBalances').mockResolvedValue([
      { leaveTypeId: 'type-cl', leaveTypeName: 'Casual Leave', remainingDays: 10 },
    ]);

    render(<MyLeave onNavigate={handleNavigate} />);

    await waitFor(() => expect(screen.getByText('Leave Balance')).toBeDefined());
    fireEvent.click(screen.getByText('Leave Balance'));
    expect(handleNavigate).toHaveBeenCalledWith('/me/leave-balance');
  });

  it('D-141: MyLeave renders Total Leave Allocation and Total Remaining (Active) summary cards', async () => {
    vi.spyOn(portalService, 'getLeaveRequests').mockResolvedValue({ content: [], totalElements: 0 });
    vi.spyOn(portalService, 'getLeaveBalances').mockResolvedValue([
      { leaveTypeId: 't-sl', leaveTypeName: 'Sick Leave', consumedDays: 1, remainingDays: 2, expired: false },
      { leaveTypeId: 't-cl', leaveTypeName: 'Casual Leave', consumedDays: 4, remainingDays: 0, expired: false },
      { leaveTypeId: 't-el', leaveTypeName: 'Earned Leave', consumedDays: 0, remainingDays: 6, expired: false },
      { leaveTypeId: 't-co', leaveTypeName: 'Comp Off', consumedDays: 5, remainingDays: 3, pendingDays: 3, availableDays: 0, expired: false },
      { leaveTypeId: 't-pl', leaveTypeName: 'PL Probationary', consumedDays: 3, remainingDays: 3, expired: true },
    ]);

    render(<MyLeave />);

    await waitFor(() => expect(screen.getByTestId('total-leave-allocation-card')).toBeDefined());
    const allocCard = screen.getByTestId('total-leave-allocation-card');
    expect(allocCard.textContent).toContain('Total Leave Allocation');
    expect(allocCard.textContent).toContain('27');

    const remCard = screen.getByTestId('total-remaining-active-card');
    expect(remCard.textContent).toContain('Total Remaining (Active)');
    expect(remCard.textContent).toContain('8');
  });
});
