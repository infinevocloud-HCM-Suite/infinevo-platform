import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { LeaveTypes } from './LeaveTypes.jsx';
import { leaveTypeService } from './leaveTypeService.js';
import * as useCanModule from '@shell/screens';

vi.mock('./leaveTypeService.js', () => ({
  leaveTypeService: {
    list: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    savePolicy: vi.fn(),
  },
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

describe('LeaveTypes component', () => {
  const mockTypes = [
    {
      id: 'type-1',
      name: 'Casual Leave',
      code: 'CL',
      isPaid: true,
      unit: 'DAYS',
      allowHalfDay: true,
      isActive: true,
      policy: {
        annualDays: 12,
        exceedBalanceMode: 'markAsLOP',
      },
    },
    {
      id: 'type-2',
      name: 'Sick Leave',
      code: 'SL',
      isPaid: false,
      unit: 'DAYS',
      allowHalfDay: false,
      isActive: true,
      policy: null,
    },
  ];

  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    leaveTypeService.list.mockResolvedValue(mockTypes);
  });

  it('renders leave types table with headers and data', async () => {
    render(<LeaveTypes />);

    await waitFor(() => {
      expect(screen.getByText('Casual Leave')).toBeDefined();
      expect(screen.getByText('CL')).toBeDefined();
      expect(screen.getByText('Sick Leave')).toBeDefined();
      expect(screen.getByText('SL')).toBeDefined();
      expect(screen.getAllByText('Paid').length).toBeGreaterThan(0);
      expect(screen.getByText('Unpaid')).toBeDefined();
      // D-70: the wire value markAsLOP, shown as its label in red.
      expect(screen.getByText('Mark as LOP').closest('.ant-tag').className).toMatch(/red/);
      expect(screen.getByText('Not configured')).toBeDefined();
    });
  });

  it('opens create leave type drawer when clicking Add Leave Type', async () => {
    render(<LeaveTypes />);

    await waitFor(() => {
      expect(screen.getByText('Casual Leave')).toBeDefined();
    });

    const addButton = screen.getByRole('button', { name: /Add Leave Type/i });
    fireEvent.click(addButton);

    await waitFor(() => {
      expect(screen.getByRole('dialog', { name: /Add Leave Type/i })).toBeDefined();
      expect(screen.getByPlaceholderText(/e.g. Annual Leave, Sick Leave/i)).toBeDefined();
    });
  });

  // D-90: the server requires validFrom; the form must not let it stay blank.
  it('refuses to save a leave type without Valid From', async () => {
    render(<LeaveTypes />);
    await waitFor(() => {
      expect(screen.getByText('Casual Leave')).toBeDefined();
    });
    fireEvent.click(screen.getByRole('button', { name: /Add Leave Type/i }));
    const dialog = await screen.findByRole('dialog', { name: /Add Leave Type/i });

    fireEvent.click(within(dialog).getByRole('button', { name: /Create|Save/i }));

    await waitFor(() => {
      expect(screen.getByText('Valid From is required')).toBeDefined();
    });
    expect(leaveTypeService.create).not.toHaveBeenCalled();
  });

  // D-86: LeaveUnit has DAYS only; the form must not offer Hours.
  it('offers Days as the only unit', async () => {
    render(<LeaveTypes />);
    await waitFor(() => {
      expect(screen.getByText('Casual Leave')).toBeDefined();
    });
    fireEvent.click(screen.getByRole('button', { name: /Add Leave Type/i }));
    const dialog = await screen.findByRole('dialog', { name: /Add Leave Type/i });
    const unit = within(dialog).getByLabelText('Unit');
    fireEvent.mouseDown(unit);
    await waitFor(() => expect(document.querySelectorAll('.ant-select-item-option').length).toBeGreaterThan(0));
    const options = [...document.querySelectorAll('.ant-select-item-option')].map((o) => o.textContent);
    expect(options).toContain('Days');
    expect(options).not.toContain('Hours');
  });

  // W-90.1: the "can be encashed on exit" flag shows in the list and is sent on save.
  it('shows the encashable flag and sends it when it is switched off', async () => {
    leaveTypeService.list.mockResolvedValue([
      {
        id: 'type-3',
        name: 'Earned Leave',
        code: 'EL',
        isPaid: true,
        unit: 'DAYS',
        allowHalfDay: true,
        isActive: true,
        encashable: true,
        validFrom: '2026-01-01',
        policy: null,
      },
      { ...mockTypes[1], validFrom: '2026-01-01' },
    ]);
    leaveTypeService.update.mockResolvedValue({});
    render(<LeaveTypes />);

    await waitFor(() => {
      expect(screen.getByText('Earned Leave')).toBeDefined();
    });
    // One type is flagged; the other, sent without the flag, reads as not encashable.
    expect(screen.getAllByText('Encashable', { selector: '.ant-tag' })).toHaveLength(1);
    expect(screen.getAllByText('Not encashable')).toHaveLength(1);

    fireEvent.click(screen.getAllByRole('button', { name: /Edit/i })[0]);
    const dialog = await screen.findByRole('dialog', { name: /Edit Leave Type/i });
    const flag = within(dialog).getByLabelText('Can Be Encashed on Exit');
    expect(flag.getAttribute('aria-checked')).toBe('true');

    fireEvent.click(flag);
    fireEvent.click(within(dialog).getByRole('button', { name: /Save/i }));

    await waitFor(() => {
      expect(leaveTypeService.update).toHaveBeenCalledWith(
        'type-3',
        expect.objectContaining({ code: 'EL', encashable: false }),
      );
    });
  });

  it('shows Sick Leave document threshold tag in policy summary', async () => {
    leaveTypeService.list.mockResolvedValue([
      {
        id: 'type-2',
        name: 'Sick Leave',
        code: 'SL',
        isPaid: true,
        unit: 'DAYS',
        allowHalfDay: true,
        isActive: true,
        policy: {
          annualDays: 12,
          exceedBalanceMode: 'noLimit',
          requiresDocument: true,
          documentRequiredAfterDays: 2,
        },
      },
    ]);

    render(<LeaveTypes />);

    await waitFor(() => {
      expect(screen.getByText('Doc > 2d')).toBeDefined();
    });
  });

  it('shows only active leave types by default and switches between Active, Inactive, and All', async () => {
    leaveTypeService.list.mockResolvedValue([
      ...mockTypes,
      {
        id: 'type-legacy',
        name: 'Legacy Leave',
        code: 'LEG',
        isPaid: true,
        unit: 'DAYS',
        allowHalfDay: false,
        isActive: false,
        policy: null,
      },
    ]);

    render(<LeaveTypes />);

    await waitFor(() => {
      expect(screen.getByText('Casual Leave')).toBeDefined();
      expect(screen.getByText('Sick Leave')).toBeDefined();
    });
    expect(screen.queryByText('Legacy Leave')).toBeNull();
    expect(screen.getByText('2 leave types')).toBeDefined();

    fireEvent.click(screen.getByText('Inactive'));
    await waitFor(() => {
      expect(screen.getByText('Legacy Leave')).toBeDefined();
      expect(screen.queryByText('Casual Leave')).toBeNull();
      expect(screen.getByText('1 leave types')).toBeDefined();
    });

    fireEvent.click(screen.getByText('All'));
    await waitFor(() => {
      expect(screen.getByText('Casual Leave')).toBeDefined();
      expect(screen.getByText('Legacy Leave')).toBeDefined();
      expect(screen.getByText('3 leave types')).toBeDefined();
    });
  });

  it('filters leave types by name or code search', async () => {
    leaveTypeService.list.mockResolvedValue([
      ...mockTypes,
      {
        id: 'type-legacy',
        name: 'Legacy Leave',
        code: 'LEG',
        isPaid: true,
        unit: 'DAYS',
        allowHalfDay: false,
        isActive: false,
        policy: null,
      },
    ]);

    render(<LeaveTypes />);

    await waitFor(() => {
      expect(screen.getByText('Casual Leave')).toBeDefined();
    });

    const searchInput = screen.getByPlaceholderText('Search by name or code...');

    // Search by code (case-insensitive)
    fireEvent.change(searchInput, { target: { value: 'sl' } });
    await waitFor(() => {
      expect(screen.getByText('Sick Leave')).toBeDefined();
      expect(screen.queryByText('Casual Leave')).toBeNull();
      expect(screen.getByText('1 leave types')).toBeDefined();
    });

    // Search by name across all statuses
    fireEvent.click(screen.getByText('All'));
    fireEvent.change(searchInput, { target: { value: 'legacy' } });
    await waitFor(() => {
      expect(screen.getByText('Legacy Leave')).toBeDefined();
      expect(screen.queryByText('Sick Leave')).toBeNull();
      expect(screen.getByText('1 leave types')).toBeDefined();
    });
  });

  it('displays Min <N>d worked tag in Policy Summary when configured (W-130)', async () => {
    leaveTypeService.list.mockResolvedValue([
      {
        id: 'type-el',
        name: 'Earned Leave',
        code: 'EL',
        isPaid: true,
        unit: 'DAYS',
        allowHalfDay: true,
        isActive: true,
        policy: {
          annualDays: 12,
          exceedBalanceMode: 'noLimit',
          minDaysWorkedForAccrual: 20,
        },
      },
    ]);

    render(<LeaveTypes />);

    await waitFor(() => {
      expect(screen.getByText('Min 20d worked')).toBeDefined();
    });
  });
});
