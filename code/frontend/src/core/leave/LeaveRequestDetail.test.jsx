import dayjs from 'dayjs';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { LeaveRequestDetail } from './LeaveRequestDetail.jsx';
import { leaveRequestService } from './leaveRequestService.js';
import { leaveTypeService } from './leaveTypeService.js';
import { employeeService } from '../employee/employeeService.js';
import { approvalService } from '../approvals/approvalService.js';
import { portalService } from '@shell/portal/portalService.js';
import * as useCanModule from '@shell/screens';

vi.mock('@shell/portal/portalService.js', () => ({
  portalService: {
    getProfile: vi.fn(),
  },
}));

vi.mock('./leaveRequestService.js', () => ({
  leaveRequestService: {
    get: vi.fn(),
    withdraw: vi.fn(),
    cancel: vi.fn(),
  },
}));

vi.mock('./leaveTypeService.js', () => ({
  leaveTypeService: {
    get: vi.fn(),
    list: vi.fn(),
    eligible: vi.fn(),
  },
}));

vi.mock('../employee/employeeService.js', () => ({
  employeeService: {
    get: vi.fn(),
  },
}));

vi.mock('../approvals/approvalService.js', () => ({
  approvalService: {
    history: vi.fn(),
    reassign: vi.fn(),
  },
}));

vi.mock('../approvals/useEmployeeSearch.js', () => ({
  useEmployeeSearch: () => ({
    options: [{ value: 'emp-aman', label: 'P026 - Aman Kumar Sinha' }],
    loading: false,
    error: null,
    search: vi.fn(),
  }),
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

describe('LeaveRequestDetail component', () => {
  const mockRequest = {
    id: 'req-1',
    employeeId: 'emp-1',
    leaveTypeId: 'type-1',
    fromDate: '2026-10-10',
    toDate: '2026-10-12',
    workingDays: 3,
    status: 'APPROVED',
    reason: 'Family emergency',
    onBehalf: false,
    approvalInstanceId: 'inst-1',
    createdAt: '2026-10-01T10:00:00Z',
    decidedAt: '2026-10-02T12:00:00Z',
  };

  const mockEmployee = {
    id: 'emp-1',
    firstName: 'Charlie',
    lastName: 'Brown',
    employeeNumber: 'EMP009',
  };

  const mockLeaveType = {
    id: 'type-1',
    name: 'Casual Leave',
    code: 'CL',
  };

  // D-71: shaped like ApprovalHistoryResponse - the steps are ApprovalHistoryStepResponse records,
  // stepIndex 0-based, decision APPROVED | REJECTED | null (pending), assigneeName nullable.
  const mockHistory = {
    instanceId: 'inst-1',
    flowType: 'LEAVE',
    status: 'IN_PROGRESS',
    subjectTable: 'leave_request',
    subjectId: 'req-1',
    subjectEmployeeId: 'emp-1',
    startedAt: '2026-10-01T10:00:00Z',
    completedAt: null,
    steps: [
      {
        stepId: 'step-1',
        stepIndex: 0,
        itemRef: null,
        approverKind: 'REPORTING_MANAGER',
        assigneeEmployeeId: 'emp-mgr',
        assigneeName: 'Manager Dave',
        delegatedFromEmployeeId: null,
        escalatedFromEmployeeId: null,
        reassignedFromEmployeeId: null,
        reassignReason: null,
        decision: 'APPROVED',
        comment: 'Approved as requested',
        approvedAmount: null,
        decidedAt: '2026-10-02T12:00:00Z',
        createdAt: '2026-10-01T10:00:00Z',
      },
      {
        stepId: 'step-2',
        stepIndex: 1,
        itemRef: null,
        approverKind: 'ROLE',
        assigneeEmployeeId: null,
        assigneeName: null,
        delegatedFromEmployeeId: null,
        escalatedFromEmployeeId: null,
        reassignedFromEmployeeId: null,
        reassignReason: null,
        decision: null,
        comment: null,
        approvedAmount: null,
        decidedAt: null,
        createdAt: '2026-10-02T12:00:00Z',
      },
    ],
  };

  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    leaveRequestService.get.mockResolvedValue(mockRequest);
    employeeService.get.mockResolvedValue(mockEmployee);
    leaveTypeService.get.mockResolvedValue(mockLeaveType);
    leaveTypeService.list.mockResolvedValue([mockLeaveType]);
    approvalService.history.mockResolvedValue(mockHistory);
    portalService.getProfile.mockResolvedValue(null);
  });

  it('renders request details, employee, leave type and approval trail', async () => {
    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Charlie Brown (EMP009)')).toBeDefined();
      expect(screen.getByText('Casual Leave (CL)')).toBeDefined();
      expect(screen.getByText('Family emergency')).toBeDefined();
      expect(screen.getByText(/Approved as requested/i)).toBeDefined();
    });
  });

  it('D-71: renders each approval step from the fields the server sends', async () => {
    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

    const decided = dayjs('2026-10-02T12:00:00Z').format('D MMM YYYY, HH:mm');
    await waitFor(() => {
      expect(screen.getByText('Step 1 — Approved')).toBeDefined();
    });
    expect(screen.getByText(`by Manager Dave · ${decided}`)).toBeDefined();
    expect(screen.getByText('Step 2 — Pending')).toBeDefined();
    expect(screen.getByText('Awaiting decision')).toBeDefined();
    const dots = document.querySelectorAll('.ant-timeline-item-head');
    expect(dots[0].className).toMatch(/green/);
    expect(dots[1].className).toMatch(/blue/);
  });

  const renderDetail = () =>
    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

  it('an admin reassigns a pending leave to another approver', async () => {
    leaveRequestService.get.mockResolvedValue({ ...mockRequest, status: 'PENDING', decidedAt: null });
    approvalService.reassign.mockResolvedValueOnce({});

    renderDetail();

    const btn = await screen.findByTestId('btn-leave-reassign');
    fireEvent.click(btn);
    await waitFor(() => expect(screen.getByRole('dialog', { name: /Reassign approver/i })).toBeDefined());

    fireEvent.mouseDown(screen.getByRole('combobox'));
    fireEvent.click(await screen.findByText('P026 - Aman Kumar Sinha'));
    fireEvent.change(screen.getByPlaceholderText(/Back to reporting manager/i), {
      target: { value: 'Back to reporting manager' },
    });
    fireEvent.click(screen.getByRole('button', { name: /^Reassign$/ }));

    await waitFor(() =>
      expect(approvalService.reassign).toHaveBeenCalledWith('inst-1', {
        employeeId: 'emp-aman',
        reason: 'Back to reporting manager',
      })
    );
  });

  it('no reassign without core.approval.manage, nor once the leave is decided', async () => {
    leaveRequestService.get.mockResolvedValue({ ...mockRequest, status: 'PENDING', decidedAt: null });
    vi.spyOn(useCanModule, 'useCan').mockImplementation((code) => code !== 'core.approval.manage');
    const { unmount } = renderDetail();
    await waitFor(() => expect(screen.getByText('Leave Request Details')).toBeDefined());
    expect(screen.queryByTestId('btn-leave-reassign')).toBeNull();
    unmount();

    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    leaveRequestService.get.mockResolvedValue(mockRequest); // APPROVED
    renderDetail();
    await waitFor(() => expect(screen.getByRole('button', { name: /Cancel Leave/i })).toBeDefined());
    expect(screen.queryByTestId('btn-leave-reassign')).toBeNull();
  });

  it('allows cancelling an approved leave with a reason', async () => {
    leaveRequestService.cancel.mockResolvedValueOnce({ id: 'req-1', status: 'CANCELLED' });

    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Cancel Leave/i })).toBeDefined();
    });

    const cancelBtn = screen.getByRole('button', { name: /Cancel Leave/i });
    fireEvent.click(cancelBtn);

    await waitFor(() => {
      expect(screen.getByRole('dialog', { name: /Cancel Approved Leave/i })).toBeDefined();
    });

    const confirmBtn = screen.getByRole('button', { name: /Confirm Cancellation/i });
    fireEvent.click(confirmBtn);

    await waitFor(() => {
      expect(leaveRequestService.cancel).toHaveBeenCalledWith('req-1', '');
    });
  });

  it('D-72: a manager from /approvals sees the request even when the side calls are refused, and goes back to /approvals', async () => {
    // A manager holds core.leave.read_team and core.approval.decide, not core.leave.read or manage.
    vi.spyOn(useCanModule, 'useCan').mockImplementation(
      (code) => code === 'core.leave.read_team' || code === 'core.approval.decide'
    );
    const forbidden = Object.assign(new Error('Forbidden'), { response: { status: 403 } });
    employeeService.get.mockRejectedValue(forbidden);
    leaveTypeService.list.mockRejectedValue(forbidden);
    leaveTypeService.eligible.mockRejectedValue(forbidden);
    approvalService.history.mockRejectedValue(forbidden);

    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
          <Route path="/approvals" element={<div>Approvals inbox</div>} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => expect(screen.getByText('Family emergency')).toBeDefined());
    expect(screen.queryByRole('button', { name: /Cancel Leave/i })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /Back/i }));
    await waitFor(() => expect(screen.getByText('Approvals inbox')).toBeDefined());
  });

  it('D-54: does NOT show Withdraw button when Admin/HR views a pending employee leave request', async () => {
    const pendingReq = { ...mockRequest, status: 'PENDING', employeeId: 'emp-1' };
    leaveRequestService.get.mockResolvedValue(pendingReq);
    // Caller is admin or manager whose employeeId is not the applicant's emp-1
    portalService.getProfile.mockResolvedValue({ id: 'emp-admin' });

    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Charlie Brown (EMP009)')).toBeDefined();
    });

    expect(screen.queryByRole('button', { name: /Withdraw/i })).toBeNull();
  });

  it('D-54: shows Withdraw button when applicant views their own pending leave request', async () => {
    const pendingReq = { ...mockRequest, status: 'PENDING', employeeId: 'emp-1' };
    leaveRequestService.get.mockResolvedValue(pendingReq);
    leaveRequestService.withdraw.mockResolvedValue({ id: 'req-1', status: 'WITHDRAWN' });
    // Caller is the applicant employee (emp-1)
    portalService.getProfile.mockResolvedValue({ id: 'emp-1' });

    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Withdraw/i })).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /Withdraw/i }));

    await waitFor(() => {
      expect(screen.getByRole('dialog', { name: /Withdraw Leave Request/i })).toBeDefined();
    });

    // The modal's confirm button
    const confirmBtn = document.querySelector('.ant-modal-footer button.ant-btn-dangerous');
    fireEvent.click(confirmBtn);

    await waitFor(() => {
      expect(leaveRequestService.withdraw).toHaveBeenCalledWith('req-1', '');
    });
  });

  it('displays employee name and number from portal profile when employeeService.get fails with 403', async () => {
    const selfReq = {
      ...mockRequest,
      employeeId: 'emp-self',
      employeeName: 'Krushna Sonalkar',
    };
    leaveRequestService.get.mockResolvedValue(selfReq);
    employeeService.get.mockRejectedValue(new Error('Request failed with status code 403'));
    portalService.getProfile.mockResolvedValue({
      id: 'emp-self',
      firstName: 'Krushna',
      lastName: 'Sonalkar',
      employeeNumber: 'ITC-0045',
    });

    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Krushna Sonalkar (ITC-0045)')).toBeDefined();
    });
  });

  it('falls back to request.employeeName when employeeService.get fails and profile is unavailable', async () => {
    const reporteeReq = {
      ...mockRequest,
      employeeId: 'emp-other-uuid',
      employeeName: 'Asha Rao',
    };
    leaveRequestService.get.mockResolvedValue(reporteeReq);
    employeeService.get.mockRejectedValue(new Error('Request failed with status code 403'));
    portalService.getProfile.mockResolvedValue({
      id: 'emp-manager',
      firstName: 'Manager',
      lastName: 'User',
      employeeNumber: 'MGR001',
    });

    render(
      <MemoryRouter initialEntries={['/leave/requests/req-1']}>
        <Routes>
          <Route path="/leave/requests/:id" element={<LeaveRequestDetail />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Asha Rao')).toBeDefined();
    });
  });

  it('renders Pending by <Role Name> when a pending approval step is assigned to a role', async () => {
    approvalService.history.mockResolvedValueOnce({
      steps: [
        {
          stepId: 'step-role-1',
          stepIndex: 0,
          decision: null,
          assigneeName: null,
          assigneeRoleName: 'HR',
          decidedAt: null,
          comment: null,
        },
      ],
    });

    renderDetail();

    expect(await screen.findByText('Step 1 — Pending')).toBeDefined();
    expect(screen.getByText('Pending by HR')).toBeDefined();
  });
});

