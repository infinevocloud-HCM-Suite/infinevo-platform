import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import dayjs from 'dayjs';
import { ApplyLeave } from './ApplyLeave.jsx';
import { portalService } from '@shell/portal/portalService.js';
import { leaveTypeService } from '../leave/leaveTypeService.js';
import { leaveRequestService } from '../leave/leaveRequestService.js';
import * as useCanModule from '@shell/screens';

vi.mock('@shell/portal/portalService.js', () => ({
  portalService: {
    getPanels: vi.fn(),
    getProfile: vi.fn(),
  },
}));

vi.mock('../leave/leaveTypeService.js', () => ({
  leaveTypeService: {
    eligible: vi.fn(),
  },
}));

vi.mock('../leave/leaveRequestService.js', () => ({
  leaveRequestService: {
    create: vi.fn(),
    createBatch: vi.fn(),
  },
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn().mockResolvedValue(true),
  errorMsg: vi.fn().mockResolvedValue(true),
}));

describe('ApplyLeave component (W-46.5 §7)', () => {
  const me = { id: 'emp-101', firstName: 'John', lastName: 'Doe' };
  const panelsWithLeave = [{ code: 'profile', title: 'My Profile' }, { code: 'leave', title: 'My Leave' }];
  const eligibleTypes = [
    { id: 'type-cl', code: 'CL', name: 'Casual Leave' },
    { id: 'type-sl', code: 'SL', name: 'Sick Leave' },
  ];

  const defaultValues = {
    leaveTypeId: 'type-cl',
    fromDate: dayjs('2026-10-10'),
    toDate: dayjs('2026-10-12'),
    reason: 'Family trip',
  };

  beforeEach(() => {
    vi.restoreAllMocks();
    portalService.getPanels.mockReset();
    portalService.getProfile.mockReset();
    leaveTypeService.eligible.mockReset();
    leaveRequestService.create.mockReset();
    leaveRequestService.createBatch.mockReset();

    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    portalService.getPanels.mockResolvedValue(panelsWithLeave);
    portalService.getProfile.mockResolvedValue(me);
    leaveTypeService.eligible.mockResolvedValue(eligibleTypes);
  });

  it('renders NotEntitled when caller lacks core.leave.apply', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);

    render(
      <MemoryRouter>
        <ApplyLeave />
      </MemoryRouter>
    );

    expect(screen.getByText(/module not subscribed/i)).toBeDefined();
  });

  it('renders NotEntitled when leave panel is not returned for caller', async () => {
    portalService.getPanels.mockResolvedValue([{ code: 'profile', title: 'My Profile' }]);

    render(
      <MemoryRouter>
        <ApplyLeave />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText(/module not subscribed/i)).toBeDefined();
    });
  });

  it('loads eligible leave types from eligible(me)', async () => {
    render(
      <MemoryRouter>
        <ApplyLeave />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(leaveTypeService.eligible).toHaveBeenCalledWith('emp-101');
    });

    expect(screen.getByText('Apply for Leave')).toBeDefined();
    expect(screen.getByRole('button', { name: /save draft/i })).toBeDefined();
    expect(screen.getByRole('button', { name: /submit/i })).toBeDefined();
  });

  it('Save draft sends submit: false with form values', async () => {
    leaveRequestService.create.mockResolvedValue({ id: 'req-draft-1', status: 'DRAFT' });

    render(
      <MemoryRouter>
        <ApplyLeave initialValues={defaultValues} />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(leaveTypeService.eligible).toHaveBeenCalledWith('emp-101');
    });

    const draftBtn = screen.getByRole('button', { name: /save draft/i });
    fireEvent.click(draftBtn);

    await waitFor(() => {
      expect(leaveRequestService.create).toHaveBeenCalledWith(
        expect.objectContaining({
          leaveTypeId: 'type-cl',
          fromDate: '2026-10-10',
          toDate: '2026-10-12',
          reason: 'Family trip',
          submit: false,
        })
      );
    });
  });

  it('Submit sends submit: true with form values', async () => {
    leaveRequestService.create.mockResolvedValue({ id: 'req-sub-1', status: 'SUBMITTED' });

    render(
      <MemoryRouter>
        <ApplyLeave initialValues={defaultValues} />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(leaveTypeService.eligible).toHaveBeenCalledWith('emp-101');
    });

    const submitBtn = screen.getByRole('button', { name: /submit/i });
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(leaveRequestService.create).toHaveBeenCalledWith(
        expect.objectContaining({
          leaveTypeId: 'type-cl',
          fromDate: '2026-10-10',
          toDate: '2026-10-12',
          reason: 'Family trip',
          submit: true,
        })
      );
    });
  });

  it('balance error or 409 renders the envelope message', async () => {
    const errorResponse = {
      response: {
        status: 409,
        data: {
          code: 'LEAVE_BALANCE_EXCEEDED',
          message: 'Requested leave days exceed available balance (10 remaining)',
        },
      },
    };
    leaveRequestService.create.mockRejectedValue(errorResponse);

    render(
      <MemoryRouter>
        <ApplyLeave initialValues={defaultValues} />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(leaveTypeService.eligible).toHaveBeenCalledWith('emp-101');
    });

    const submitBtn = screen.getByRole('button', { name: /submit/i });
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(screen.getByText('Requested leave days exceed available balance (10 remaining)')).toBeDefined();
    });
  });

  it('renders attachments field for supporting documents', async () => {
    render(
      <MemoryRouter>
        <ApplyLeave />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(leaveTypeService.eligible).toHaveBeenCalled();
    });

    expect(screen.getByText(/supporting documents \/ attachments/i)).toBeDefined();
    expect(screen.getByRole('button', { name: /attach document/i })).toBeDefined();
  });

  it('normalizes documentIds wrapper to an array of UUIDs on submit (BUG-D5-023)', async () => {
    leaveRequestService.create.mockResolvedValue({ id: 'req-sub-doc-1', status: 'SUBMITTED' });

    render(
      <MemoryRouter>
        <ApplyLeave
          initialValues={{
            ...defaultValues,
            leaveTypeId: 'type-sl',
            documentIds: {
              file: { uid: 'rc-upload-1', name: 'medical_cert.pdf', status: 'done', response: { id: 'doc-uuid-1234' } },
              fileList: [
                { uid: 'rc-upload-1', name: 'medical_cert.pdf', status: 'done', response: { id: 'doc-uuid-1234' } },
              ],
            },
          }}
        />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(leaveTypeService.eligible).toHaveBeenCalledWith('emp-101');
    });

    const submitBtn = screen.getByRole('button', { name: /submit/i });
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(leaveRequestService.create).toHaveBeenCalledWith(
        expect.objectContaining({
          leaveTypeId: 'type-sl',
          documentIds: ['doc-uuid-1234'],
          submit: true,
        })
      );
    });
  });

  it('adds and removes leave rows and submits multi-row batch (W-119)', async () => {
    leaveRequestService.createBatch.mockResolvedValue([{ id: 'req-1' }, { id: 'req-2' }]);

    render(
      <MemoryRouter>
        <ApplyLeave
          initialValues={{
            rows: [
              {
                leaveTypeId: 'type-cl',
                fromDate: dayjs('2026-12-07'),
                toDate: dayjs('2026-12-08'),
                reason: 'Casual break',
              },
              {
                leaveTypeId: 'type-sl',
                fromDate: dayjs('2026-12-09'),
                toDate: dayjs('2026-12-09'),
                reason: 'Doctor visit',
              },
            ],
          }}
        />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('leave-row-0')).toBeDefined();
      expect(screen.getByTestId('leave-row-1')).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /add another leave row/i }));
    await waitFor(() => {
      expect(screen.getByTestId('leave-row-2')).toBeDefined();
    });

    fireEvent.click(screen.getByTestId('btn-remove-row-2'));
    await waitFor(() => {
      expect(screen.queryByTestId('leave-row-2')).toBeNull();
    });

    fireEvent.click(screen.getByRole('button', { name: /submit/i }));

    await waitFor(() => {
      expect(leaveRequestService.createBatch).toHaveBeenCalledWith({
        submit: true,
        rows: [
          expect.objectContaining({ leaveTypeId: 'type-cl', fromDate: '2026-12-07', toDate: '2026-12-08', reason: 'Casual break' }),
          expect.objectContaining({ leaveTypeId: 'type-sl', fromDate: '2026-12-09', toDate: '2026-12-09', reason: 'Doctor visit' }),
        ],
      });
      expect(leaveRequestService.create).not.toHaveBeenCalled();
    });
  });

  it('highlights failing row in red when batch returns fieldErrors and clears on edit (W-119)', async () => {
    leaveRequestService.createBatch.mockRejectedValue({
      code: 'VALIDATION_FAILED',
      message: 'One or more leave rows could not be submitted',
      fieldErrors: {
        'rows[1]': 'Requested leave exceeds allowable negative balance limit of 0 days',
      },
    });

    render(
      <MemoryRouter>
        <ApplyLeave
          initialValues={{
            rows: [
              { leaveTypeId: 'type-cl', fromDate: dayjs('2026-12-07'), toDate: dayjs('2026-12-08'), reason: 'Row 1' },
              { leaveTypeId: 'type-sl', fromDate: dayjs('2026-12-09'), toDate: dayjs('2026-12-09'), reason: 'Row 2' },
            ],
          }}
        />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('leave-row-1')).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /submit/i }));

    await waitFor(() => {
      expect(screen.getByTestId('leave-row-error-1')).toBeDefined();
      expect(screen.getByText('Requested leave exceeds allowable negative balance limit of 0 days')).toBeDefined();
    });
    expect(screen.queryByTestId('leave-row-error-0')).toBeNull();

    // Editing Row 2 clears its red error highlight
    const reasonInputs = screen.getAllByPlaceholderText('Enter reason for leave');
    fireEvent.change(reasonInputs[1], { target: { value: 'Updated reason' } });

    await waitFor(() => {
      expect(screen.queryByTestId('leave-row-error-1')).toBeNull();
    });
  });

  it('requires document on Sick Leave exceeding policy day threshold and allows within threshold', async () => {
    leaveTypeService.eligible.mockResolvedValue([
      {
        id: 'type-sl',
        code: 'SL',
        name: 'Sick Leave',
        policy: {
          requiresDocument: true,
          documentRequiredAfterDays: 2,
          includeWeekend: false,
        },
      },
    ]);
    leaveRequestService.create.mockResolvedValue({ id: 'req-sl-1', status: 'PENDING' });

    // 3 weekdays (Mon Oct 12 - Wed Oct 14, 2026) > 2d threshold -> blocked without document
    const { unmount } = render(
      <MemoryRouter>
        <ApplyLeave
          initialValues={{
            leaveTypeId: 'type-sl',
            fromDate: dayjs('2026-10-12'),
            toDate: dayjs('2026-10-14'),
            reason: 'High fever',
          }}
        />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText(/Supporting document required when Sick Leave exceeds 2 day\(s\)/i)).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /submit/i }));

    await waitFor(() => {
      expect(screen.getAllByText(/Supporting document required when Sick Leave exceeds 2 day\(s\)/i).length).toBeGreaterThan(1);
    });
    expect(leaveRequestService.create).not.toHaveBeenCalled();

    unmount();

    // 2 weekdays (Mon Oct 12 - Tue Oct 13, 2026) <= 2d threshold -> submits without document
    render(
      <MemoryRouter>
        <ApplyLeave
          initialValues={{
            leaveTypeId: 'type-sl',
            fromDate: dayjs('2026-10-12'),
            toDate: dayjs('2026-10-13'),
            reason: 'Short rest',
          }}
        />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('leave-row-0')).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /submit/i }));

    await waitFor(() => {
      expect(leaveRequestService.create).toHaveBeenCalledWith(
        expect.objectContaining({
          leaveTypeId: 'type-sl',
          fromDate: '2026-10-12',
          toDate: '2026-10-13',
          submit: true,
        })
      );
    });
  });
});
