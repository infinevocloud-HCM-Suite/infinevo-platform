import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { PolicyForm } from './PolicyForm.jsx';
import { leaveTypeService } from './leaveTypeService.js';

vi.mock('./leaveTypeService.js', () => ({
  leaveTypeService: {
    savePolicy: vi.fn(),
  },
}));

vi.mock('../org/departmentService.js', () => ({
  departmentService: { list: vi.fn().mockResolvedValue([]) },
}));
vi.mock('../org/designationService.js', () => ({
  designationService: { list: vi.fn().mockResolvedValue([]) },
}));
vi.mock('../org/workLocationService.js', () => ({
  workLocationService: { list: vi.fn().mockResolvedValue([]) },
}));

vi.mock('../employee/employeeService.js', () => ({
  employeeService: {
    list: vi.fn().mockResolvedValue({ content: [] }),
    get: vi.fn().mockResolvedValue({ id: 'emp-7', firstName: 'Asha', lastName: 'Rao', employeeNumber: 'P007' }),
  },
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

describe('PolicyForm component', () => {
  // D-70: the wire values LeavePolicyResponse sends - the enums' @JsonValue (AccrualFrequency,
  // ResetFrequency, ExceedBalanceMode), not their Java constant names.
  const dummyLeaveType = {
    id: 'type-1',
    name: 'Annual Leave',
    code: 'AL',
    policy: {
      annualDays: 15,
      accrualEnabled: true,
      accrualFrequency: 'monthly',
      accrualUnits: 1.25,
      resetEnabled: true,
      resetFrequency: 'yearly',
      carryForwardEnabled: true,
      carryForwardCap: 5,
      carryForwardExpiresAfterMonths: 3,
      exceedBalanceMode: 'yearEndLimit',
      exceedBalanceLimitDays: 10,
      gender: 'ALL',
      eligibility: [],
    },
  };

  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('reveals negative balance limit field when the server says yearEndLimit', async () => {
    const { rerender } = render(<PolicyForm leaveType={dummyLeaveType} />);

    // Since exceedBalanceMode is yearEndLimit initially, the limit field must be present
    await waitFor(() => {
      expect(screen.getByText(/Negative Balance Limit/i)).toBeDefined();
    });

    // When mode is noLimit, the field should not be in document
    const noLimitLeaveType = {
      ...dummyLeaveType,
      policy: {
        ...dummyLeaveType.policy,
        exceedBalanceMode: 'noLimit',
        exceedBalanceLimitDays: null,
      },
    };
    rerender(<PolicyForm leaveType={noLimitLeaveType} />);

    await waitFor(() => {
      expect(screen.queryByText(/Negative Balance Limit/i)).toBeNull();
    });
  });

  it('submits form and calls leaveTypeService.savePolicy, keeping the yearEndLimit limit', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    const onSuccess = vi.fn();

    render(<PolicyForm leaveType={dummyLeaveType} onSuccess={onSuccess} />);

    const saveButton = screen.getByRole('button', { name: /Save Policy/i });
    fireEvent.click(saveButton);

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-1',
        expect.objectContaining({
          annualDays: 15,
          exceedBalanceMode: 'yearEndLimit',
          exceedBalanceLimitDays: 10,
          accrualFrequency: 'monthly',
          resetFrequency: 'yearly',
        })
      );
      expect(onSuccess).toHaveBeenCalled();
    });
  });

  it('defaults a new policy to the wire values', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    render(<PolicyForm leaveType={{ id: 'type-2', name: 'Sick', code: 'SL', policy: null }} />);

    fireEvent.click(screen.getByRole('button', { name: /Save Policy/i }));

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-2',
        expect.objectContaining({ exceedBalanceMode: 'noLimit', resetFrequency: 'yearly' })
      );
    });
  });

  // D-55: a new policy sends no date and the server starts it from the current leave year. A fixed
  // default of 1 January would be refused by an April-cycle tenant from April to December.
  it('sends no effective date for a new policy, so the server picks the current leave year', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    render(<PolicyForm leaveType={{ id: 'type-2', name: 'Sick', code: 'SL', policy: null }} />);

    fireEvent.click(screen.getByRole('button', { name: /Save Policy/i }));

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-2',
        expect.objectContaining({ effectiveFrom: null })
      );
    });
  });

  it('does not send a stored date back on edit; shows it beside the field instead', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    render(
      <PolicyForm
        leaveType={{
          ...dummyLeaveType,
          policy: { ...dummyLeaveType.policy, exceedBalanceMode: 'noLimit', exceedBalanceLimitDays: null, effectiveFrom: '2026-04-01' },
        }}
      />
    );

    expect(screen.getByText(/Current policy effective from 1 Apr 2026/)).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: /Save Policy/i }));

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-1',
        expect.objectContaining({ effectiveFrom: null })
      );
    });
  });

  it('renders past-booking limit field and submits its value', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    const policyWithPastBooking = {
      ...dummyLeaveType,
      policy: {
        ...dummyLeaveType.policy,
        pastBookingLimitDays: 15,
      },
    };

    render(<PolicyForm leaveType={policyWithPastBooking} />);

    await waitFor(() => {
      expect(screen.getByText(/Past-Booking Limit/i)).toBeDefined();
    });

    const saveButton = screen.getByRole('button', { name: /Save Policy/i });
    fireEvent.click(saveButton);

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-1',
        expect.objectContaining({
          pastBookingLimitDays: 15,
        })
      );
    });
  });

  it('names the employees a policy is limited to and sends them back as employee rows (W-79.1)', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    const limited = {
      ...dummyLeaveType,
      policy: { ...dummyLeaveType.policy, eligibility: [{ dimension: 'employee', valueId: 'emp-7' }] },
    };

    render(<PolicyForm leaveType={limited} />);

    await waitFor(() => expect(screen.getByText('Asha Rao (P007)')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: /Save Policy/i }));

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-1',
        expect.objectContaining({ eligibility: [{ dimension: 'employee', valueId: 'emp-7' }] })
      );
    });
  });

  it('does not show Sick Leave document options for non-Sick leave types', () => {
    render(<PolicyForm leaveType={dummyLeaveType} />);
    expect(screen.queryByText(/Sick Leave Document Rules/i)).toBeNull();
    expect(screen.queryByTestId('requires-document-switch')).toBeNull();
  });

  it('shows document threshold buttons for Sick Leave and saves selected > 2d threshold', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    render(<PolicyForm leaveType={{ id: 'type-sl', name: 'Sick Leave', code: 'SL', policy: null }} />);

    expect(screen.getByText(/Sick Leave Document Rules/i)).toBeDefined();
    fireEvent.click(screen.getByTestId('requires-document-switch'));

    await waitFor(() => {
      expect(screen.getByTestId('doc-threshold-options')).toBeDefined();
    });

    fireEvent.click(screen.getByText('More than 2d'));
    fireEvent.click(screen.getByRole('button', { name: /Save Policy/i }));

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-sl',
        expect.objectContaining({
          requiresDocument: true,
          documentRequiredAfterDays: 2,
        })
      );
    });
  });

  it('hydrates existing Sick Leave policy with custom threshold and allows editing', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    const existingSl = {
      id: 'type-sl',
      name: 'Sick Leave',
      code: 'SL',
      policy: {
        ...dummyLeaveType.policy,
        requiresDocument: true,
        documentRequiredAfterDays: 6,
      },
    };

    render(<PolicyForm leaveType={existingSl} />);

    await waitFor(() => {
      expect(screen.getByTestId('custom-document-days')).toBeDefined();
    });
    expect(screen.getByTestId('custom-document-days').value).toBe('6');

    fireEvent.change(screen.getByTestId('custom-document-days'), { target: { value: '5' } });
    fireEvent.click(screen.getByRole('button', { name: /Save Policy/i }));

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-sl',
        expect.objectContaining({
          requiresDocument: true,
          documentRequiredAfterDays: 5,
        })
      );
    });
  });

  it('configures EL worked-days accrual with timesheet presets and validates half < full hours (W-130)', async () => {
    leaveTypeService.savePolicy.mockResolvedValueOnce({ success: true });
    const elType = {
      id: 'type-el',
      name: 'Earned Leave',
      code: 'EL',
      policy: {
        ...dummyLeaveType.policy,
        minDaysWorkedForAccrual: 20,
        workedDaysSource: 'timesheet',
        accrualCountHolidaysWeekends: false,
        timesheetFullDayHours: 8,
        timesheetHalfDayHours: 4,
      },
    };

    render(<PolicyForm leaveType={elType} />);

    await waitFor(() => {
      expect(screen.getByText(/Minimum Days Worked/i)).toBeDefined();
      expect(screen.getByText(/1 Day Hours/i)).toBeDefined();
      expect(screen.getByText(/Half Day Hours/i)).toBeDefined();
    });

    fireEvent.click(screen.getByRole('button', { name: /Save Policy/i }));

    await waitFor(() => {
      expect(leaveTypeService.savePolicy).toHaveBeenCalledWith(
        'type-el',
        expect.objectContaining({
          minDaysWorkedForAccrual: 20,
          workedDaysSource: 'timesheet',
          accrualCountHolidaysWeekends: false,
          timesheetFullDayHours: 8,
          timesheetHalfDayHours: 4,
        })
      );
    });
  });
});
