import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import { Inbox } from './Inbox.jsx';
import { approvalService } from './approvalService.js';
import approvalReducer from './approvalSlice.js';
import * as useCanModule from '@shell/screens';

vi.mock('./approvalService.js', () => ({
  approvalService: {
    pending: vi.fn(),
    decide: vi.fn(),
    bulkDecide: vi.fn(),
  },
}));

const mockNavigate = vi.fn();
vi.mock('react-router-dom', async (importOriginal) => ({
  ...(await importOriginal()),
  useNavigate: () => mockNavigate,
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

describe('Inbox component', () => {
  let store;

  beforeEach(() => {
    vi.clearAllMocks();
    store = configureStore({
      reducer: {
        approvals: approvalReducer,
      },
    });

    approvalService.pending.mockResolvedValue({
      content: [
        {
          id: 'step-101',
          instanceId: 'inst-1',
          stepIndex: 0,
          totalSteps: 2,
          itemRef: null,
          approverKind: 'REPORTING_MANAGER',
          assigneeEmployeeId: 'emp-mgr-1',
          delegatedFromEmployeeId: null,
          escalatedFromEmployeeId: null,
          reassignedFromEmployeeId: null,
          reassignReason: null,
          decision: null,
          comment: null,
          approvedAmount: null,
          decidedAt: null,
          createdAt: '2026-09-29T10:00:00Z',
          flowType: 'LEAVE',
          subjectEmployeeId: 'emp-1',
          subjectEmployeeName: 'Alice Smith',
          itemId: 'item-leave-1',
          summary: 'Annual Leave (3 days)',
        },
        {
          id: 'step-102',
          instanceId: 'inst-2',
          stepIndex: 1,
          totalSteps: 3,
          itemRef: null,
          approverKind: 'ROLE',
          assigneeEmployeeId: 'emp-hr-1',
          delegatedFromEmployeeId: null,
          escalatedFromEmployeeId: null,
          reassignedFromEmployeeId: null,
          reassignReason: null,
          decision: null,
          comment: null,
          approvedAmount: null,
          decidedAt: null,
          createdAt: '2026-09-29T11:00:00Z',
          flowType: 'REIMBURSEMENT',
          subjectEmployeeId: 'emp-2',
          subjectEmployeeName: null,
          itemId: 'item-reimb-2',
          summary: 'Travel Expense',
        },
      ],
      totalElements: 2,
    });

    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    vi.spyOn(useCanModule, 'useHasModule').mockReturnValue(true);
  });

  it('"View Item" opens the subject with the inbox as its origin, so the item can link back (W-48.5 §5)', async () => {
    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );
    await waitFor(() => expect(document.getElementById('btn-view-item-step-101')).toBeTruthy(), { timeout: 5000 });
    fireEvent.click(document.getElementById('btn-view-item-step-101'));
    expect(mockNavigate).toHaveBeenCalledWith('/leave/requests/item-leave-1', {
      state: { from: '/approvals?focus=step-101' },
    });
  });

  it('renders rows across two flow types, names the subject from the response, displays steps and sets pendingCount', async () => {
    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(
      () => {
        expect(screen.getByText('Annual Leave (3 days)')).toBeDefined();
        expect(screen.getByText('Travel Expense')).toBeDefined();
        expect(screen.getByText('Employee: Alice Smith')).toBeDefined();
        // No name in the response: the id is shown, and no employee endpoint is called for it.
        expect(screen.getByText('Employee ID: emp-2')).toBeDefined();
        expect(screen.getByText('Step 1 of 2')).toBeDefined();
        expect(screen.getByText('Step 2 of 3')).toBeDefined();
      },
      { timeout: 5000 }
    );

    expect(store.getState().approvals.pendingCount).toBe(2);
  });

  it('filters by employee name, loading the largest page so no match is missed', async () => {
    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );
    await waitFor(() => expect(screen.getByText('Employee: Alice Smith')).toBeDefined(), { timeout: 5000 });
    expect(approvalService.pending).toHaveBeenLastCalledWith(0, 15);

    fireEvent.change(screen.getByPlaceholderText('Search employee name'), { target: { value: 'alice' } });

    await waitFor(() => expect(approvalService.pending).toHaveBeenLastCalledWith(0, 100));
    await waitFor(() => {
      expect(screen.getByText('Employee: Alice Smith')).toBeDefined();
      expect(screen.queryByText('Employee ID: emp-2')).toBeNull();
    });
  });

  it('shows every assigned row to a Payroll-only tenant - the modules narrow the filter, never the rows', async () => {
    vi.spyOn(useCanModule, 'useHasModule').mockImplementation((module) => module === 'PAYROLL');

    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => {
      expect(screen.getByText('Annual Leave (3 days)')).toBeDefined();
      expect(screen.getByText('Travel Expense')).toBeDefined();
    });
    expect(store.getState().approvals.pendingCount).toBe(2);
  });

  it('approves a request and decrements pendingCount', async () => {
    approvalService.pending
      .mockResolvedValueOnce({
        content: [
          {
            id: 'step-101',
            instanceId: 'inst-1',
            stepIndex: 0,
            itemRef: null,
            approverKind: 'REPORTING_MANAGER',
            assigneeEmployeeId: 'emp-mgr-1',
            delegatedFromEmployeeId: null,
            escalatedFromEmployeeId: null,
            reassignedFromEmployeeId: null,
            reassignReason: null,
            decision: null,
            comment: null,
            approvedAmount: null,
            decidedAt: null,
            createdAt: '2026-09-29T10:00:00Z',
            flowType: 'LEAVE',
            subjectEmployeeId: 'emp-1',
            itemId: 'item-leave-1',
            summary: 'Annual Leave (3 days)',
          },
        ],
        totalElements: 2,
      })
      .mockResolvedValueOnce({
        content: [],
        totalElements: 1,
      });

    approvalService.decide.mockResolvedValueOnce({});

    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => {
      expect(screen.getByText('Annual Leave (3 days)')).toBeDefined();
    });

    const approveBtn = document.getElementById('btn-approve-step-101');
    fireEvent.click(approveBtn);

    await waitFor(() => {
      const confirmBtn = document.getElementById('btn-confirm-decide');
      expect(confirmBtn).toBeTruthy();
      fireEvent.click(confirmBtn);
    });

    await waitFor(() => {
      expect(approvalService.decide).toHaveBeenCalledWith('step-101', {
        decision: 'APPROVED',
        comment: '',
      });
      expect(store.getState().approvals.pendingCount).toBe(1);
    });
  });

  it('blocks rejection when comment is missing in decide modal', async () => {
    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => {
      expect(screen.getByText('Annual Leave (3 days)')).toBeDefined();
    });

    const rejectBtn = document.getElementById('btn-reject-step-101');
    fireEvent.click(rejectBtn);

    await waitFor(() => {
      const confirmBtn = document.getElementById('btn-confirm-decide');
      fireEvent.click(confirmBtn);
    });

    await waitFor(() => {
      expect(screen.getByText('Comment is required when rejecting a request.')).toBeDefined();
      expect(approvalService.decide).not.toHaveBeenCalled();
    });
  });

  it('renders NotEntitled when user lacks core.approval.decide permission', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);

    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => {
      expect(screen.getByText('Module Not Subscribed')).toBeDefined();
    });
    expect(approvalService.pending).not.toHaveBeenCalled();
  });

  it('disables selection checkboxes for REIMBURSEMENT, PAY_RUN, and null flowType while enabling LEAVE', async () => {
    approvalService.pending.mockResolvedValue({
      content: [
        {
          id: 'step-leave',
          instanceId: 'inst-1',
          stepIndex: 0,
          totalSteps: 1,
          flowType: 'LEAVE',
          subjectEmployeeId: 'emp-1',
          subjectEmployeeName: 'Alice Smith',
          summary: 'Leave Request',
          createdAt: '2026-09-29T10:00:00Z',
        },
        {
          id: 'step-reimb',
          instanceId: 'inst-2',
          stepIndex: 0,
          totalSteps: 1,
          flowType: 'REIMBURSEMENT',
          subjectEmployeeId: 'emp-2',
          subjectEmployeeName: 'Bob Jones',
          summary: 'Travel Claim',
          createdAt: '2026-09-29T10:05:00Z',
        },
        {
          id: 'step-payrun',
          instanceId: 'inst-3',
          stepIndex: 0,
          totalSteps: 1,
          flowType: 'PAY_RUN',
          subjectEmployeeId: 'emp-3',
          subjectEmployeeName: 'Carol White',
          summary: 'Nov Pay Run',
          createdAt: '2026-09-29T10:10:00Z',
        },
        {
          id: 'step-none',
          instanceId: 'inst-4',
          stepIndex: 0,
          totalSteps: 1,
          flowType: null,
          subjectEmployeeId: 'emp-4',
          subjectEmployeeName: 'Dave Brown',
          summary: 'Unknown Flow',
          createdAt: '2026-09-29T10:15:00Z',
        },
      ],
      totalElements: 4,
    });

    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => expect(screen.getByText('Leave Request')).toBeDefined());

    const checkboxes = document.querySelectorAll('tbody .ant-checkbox-input');
    expect(checkboxes.length).toBe(4);
    expect(checkboxes[0].disabled).toBe(false);
    expect(checkboxes[1].disabled).toBe(true);
    expect(checkboxes[2].disabled).toBe(true);
    expect(checkboxes[3].disabled).toBe(true);
  });

  it('W-103: an EXIT row reads "Resignation", links to the exit page, and cannot be picked for a bulk decision', async () => {
    approvalService.pending.mockResolvedValue({
      content: [
        {
          id: 'step-exit',
          instanceId: 'inst-9',
          stepIndex: 0,
          totalSteps: 1,
          flowType: 'EXIT',
          itemId: 'exit-9',
          subjectEmployeeId: 'emp-9',
          subjectEmployeeName: 'Asha Rao',
          summary: 'Resignation of Asha Rao',
          createdAt: '2026-11-10T10:00:00Z',
        },
      ],
      totalElements: 1,
    });

    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => expect(screen.getByText('Resignation of Asha Rao')).toBeDefined());
    expect(screen.getByText('Resignation', { selector: '.ant-tag' })).toBeDefined();
    const checkboxes = document.querySelectorAll('tbody .ant-checkbox-input');
    expect(checkboxes.length).toBe(1);
    expect(checkboxes[0].disabled).toBe(true);
  });

  it('reveals bulk toolbar, enforces comment on bulk reject, and submits bulkDecide on approve', async () => {
    approvalService.pending.mockResolvedValue({
      content: [
        {
          id: 'step-1',
          instanceId: 'inst-1',
          stepIndex: 0,
          totalSteps: 1,
          flowType: 'LEAVE',
          subjectEmployeeId: 'emp-1',
          subjectEmployeeName: 'Alice Smith',
          summary: 'Annual Leave',
          createdAt: '2026-09-29T10:00:00Z',
        },
        {
          id: 'step-2',
          instanceId: 'inst-2',
          stepIndex: 0,
          totalSteps: 1,
          flowType: 'WORK_FROM_HOME',
          subjectEmployeeId: 'emp-2',
          subjectEmployeeName: 'Bob Jones',
          summary: 'WFH Friday',
          createdAt: '2026-09-29T11:00:00Z',
        },
      ],
      totalElements: 2,
    });
    approvalService.bulkDecide.mockResolvedValue({ decidedCount: 2, decision: 'APPROVED' });

    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => expect(screen.getByText('Annual Leave')).toBeDefined());

    const checkboxes = document.querySelectorAll('tbody .ant-checkbox-input');
    fireEvent.click(checkboxes[0]);
    fireEvent.click(checkboxes[1]);

    await waitFor(() => {
      expect(document.getElementById('bulk-actions-toolbar')).toBeTruthy();
      expect(screen.getByText('Approve Selected (2)')).toBeDefined();
      expect(screen.getByText('Reject Selected (2)')).toBeDefined();
    });

    // Open Reject modal and verify comment validation
    fireEvent.click(document.getElementById('btn-bulk-reject'));
    await waitFor(() => expect(document.getElementById('btn-confirm-bulk-decide')).toBeTruthy());
    fireEvent.click(document.getElementById('btn-confirm-bulk-decide'));

    await waitFor(() => {
      expect(screen.getByText('Comment is required when rejecting.')).toBeDefined();
      expect(approvalService.bulkDecide).not.toHaveBeenCalled();
    });

    // Cancel and open Approve modal
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    fireEvent.click(document.getElementById('btn-bulk-approve'));

    await waitFor(() => expect(document.getElementById('input-bulk-decide-comment')).toBeTruthy());
    fireEvent.change(document.getElementById('input-bulk-decide-comment'), {
      target: { value: 'Sprint batch approved' },
    });
    fireEvent.click(document.getElementById('btn-confirm-bulk-decide'));

    await waitFor(() => {
      expect(approvalService.bulkDecide).toHaveBeenCalledWith({
        stepIds: ['step-1', 'step-2'],
        decision: 'APPROVED',
        comment: 'Sprint batch approved',
      });
    });

    await waitFor(() => {
      expect(approvalService.pending).toHaveBeenCalledTimes(2);
      expect(document.getElementById('bulk-actions-toolbar')).toBeNull();
    });
  });

  it('disables bulk buttons and shows "Select 50 or fewer" when more than 50 rows are ticked', async () => {
    const fiftyOneRows = Array.from({ length: 51 }, (_, idx) => ({
      id: `step-${idx + 1}`,
      instanceId: `inst-${idx + 1}`,
      stepIndex: 0,
      totalSteps: 1,
      flowType: 'LEAVE',
      subjectEmployeeId: `emp-${idx + 1}`,
      subjectEmployeeName: `Employee ${idx + 1}`,
      summary: `Leave ${idx + 1}`,
      createdAt: '2026-09-29T10:00:00Z',
    }));

    approvalService.pending.mockResolvedValue({
      content: fiftyOneRows,
      totalElements: 51,
    });

    render(
      <Provider store={store}>
        <MemoryRouter>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => expect(screen.getByText('Leave 1')).toBeDefined());

    // Select-all checkbox in table header selects all 15 rows on page 1 by default;
    // switch flow filter so Inbox loads all 51 rows and select all via header checkbox after changing pageSize?
    // Even simpler: filter by name 'Employee' to trigger FILTER_LOAD_SIZE (all 51 rows), or click header select-all on page 1?
    // Wait: default pageSize is 15, so let's filter by name 'Employee' or use pageSize. Let's type 'Employee' in search box!
    fireEvent.change(document.getElementById('input-employee-filter'), {
      target: { value: 'Employee' },
    });

    await waitFor(() => expect(approvalService.pending).toHaveBeenCalledWith(0, 100));

    // Change page size isn't needed if we select all across pages? No, AntD header checkbox selects current page.
    // Wait: let's click pagination size or check if 51 rows fit on page 1? Default pageSize is 15.
    // Let's open page-size selector and pick 100 / page, or check 15 rows? No, 51 rows need pageSize >= 51.
    // In AntD Table, pagination options include 10, 20, 50, 100. Let's select 100 / page!
    const sizeChanger = document.querySelector('.ant-pagination-options-size-changer');
    expect(sizeChanger).toBeTruthy();
    fireEvent.mouseDown(sizeChanger.querySelector('.ant-select-selector'));
    await waitFor(() => expect(screen.getByText('100 / page')).toBeDefined());
    fireEvent.click(screen.getByText('100 / page'));

    await waitFor(() => expect(screen.getByText('Leave 51')).toBeDefined());

    const headerCheckbox = document.querySelector('thead .ant-checkbox-input');
    fireEvent.click(headerCheckbox);

    await waitFor(() => {
      expect(screen.getByText('51 selected')).toBeDefined();
      expect(screen.getByText('Select 50 or fewer')).toBeDefined();
      expect(document.getElementById('btn-bulk-approve').disabled).toBe(true);
      expect(document.getElementById('btn-bulk-reject').disabled).toBe(true);
    });
  });

  it('D-164: restores search, flowType, page, and focused row from URL, and forwards them on View Item', async () => {
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={['/approvals?q=Alice&flowType=LEAVE&page=1&focus=step-101']}>
          <Inbox />
        </MemoryRouter>
      </Provider>
    );

    await waitFor(() => expect(approvalService.pending).toHaveBeenCalledWith(0, 100));
    const row = await screen.findByTestId('approval-row-step-101');
    expect(row.className).toContain('row-focused');
    expect(document.getElementById('input-employee-filter').value).toBe('Alice');
    expect(screen.queryByText('Travel Expense')).toBeNull();

    fireEvent.click(document.getElementById('btn-view-item-step-101'));
    expect(mockNavigate).toHaveBeenCalledWith('/leave/requests/item-leave-1', {
      state: { from: '/approvals?q=Alice&flowType=LEAVE&focus=step-101' },
    });
  });
});
