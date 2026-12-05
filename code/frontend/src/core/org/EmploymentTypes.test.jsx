import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { EmploymentTypes } from './EmploymentTypes.jsx';
import { employmentTypeService } from './employmentTypeService.js';
import * as useCanModule from '@shell/screens';

vi.mock('./employmentTypeService.js', async () => {
  const actual = await vi.importActual('./employmentTypeService.js');
  return {
    ...actual,
    employmentTypeService: {
      list: vi.fn(),
      update: vi.fn(),
      remove: vi.fn(),
      makeDefault: vi.fn(),
    },
  };
});

// The real helper opens SweetAlert2, whose timers outlive the test and throw once jsdom is gone.
vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

const TYPES = [
  {
    id: 'et-1',
    code: 'PERMANENT',
    name: 'Permanent',
    nature: 'EMPLOYEE',
    natureLabel: 'Employee',
    paidBySalary: true,
    defaultType: true,
    active: true,
    employeeCount: 42,
  },
  {
    id: 'et-2',
    code: 'CONSULTANT',
    name: 'Consultant',
    nature: 'NON_EMPLOYEE',
    natureLabel: 'Not an employee',
    paidBySalary: false,
    defaultType: false,
    active: true,
    employeeCount: 3,
  },
  {
    id: 'et-3',
    code: 'PROBATION',
    name: 'Probation',
    nature: 'EMPLOYEE',
    natureLabel: 'Employee',
    paidBySalary: true,
    defaultType: false,
    active: false,
    employeeCount: 0,
  },
];

const renderList = () =>
  render(
    <MemoryRouter>
      <EmploymentTypes />
    </MemoryRouter>
  );

describe('EmploymentTypes component', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    employmentTypeService.list.mockResolvedValue(TYPES);
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
  });

  it('lists code, name, nature, the default tag and how many employees hold each type', async () => {
    renderList();

    await waitFor(() => expect(screen.getByText('Permanent')).toBeDefined());
    expect(employmentTypeService.list).toHaveBeenCalledWith(false);
    expect(screen.getByText('CONSULTANT')).toBeDefined();
    expect(document.getElementById('tag-nature-et-1').textContent).toBe('Employee');
    expect(document.getElementById('tag-nature-et-2').textContent).toBe('Not an employee');
    expect(document.getElementById('tag-default-et-1')).toBeTruthy();
    expect(document.getElementById('tag-default-et-2')).toBeNull();
    expect(document.getElementById('text-in-use-et-1').textContent).toBe('42');
    expect(document.getElementById('text-in-use-et-2').textContent).toBe('3');
  });

  it('offers Make default only on a non-default active type, and locks the default', async () => {
    renderList();
    await waitFor(() => expect(screen.getByText('Permanent')).toBeDefined());

    expect(document.getElementById('btn-default-et-1')).toBeNull();
    expect(document.getElementById('btn-default-et-2')).toBeTruthy();
    expect(document.getElementById('btn-default-et-3')).toBeNull();
    expect(document.getElementById('btn-delete-type-et-1').disabled).toBe(true);
    expect(document.getElementById('switch-active-et-1').disabled).toBe(true);
    expect(document.getElementById('btn-delete-type-et-2').disabled).toBe(false);
  });

  it('Make default calls POST /{id}/default and reloads the list', async () => {
    employmentTypeService.makeDefault.mockResolvedValueOnce({});
    renderList();
    await waitFor(() => expect(document.getElementById('btn-default-et-2')).toBeTruthy());

    fireEvent.click(document.getElementById('btn-default-et-2'));

    await waitFor(() => {
      expect(employmentTypeService.makeDefault).toHaveBeenCalledWith('et-2');
      expect(employmentTypeService.list).toHaveBeenCalledTimes(2);
    });
  });

  it('toggling active sends the four form fields, never the default flag', async () => {
    employmentTypeService.update.mockResolvedValueOnce({});
    renderList();
    await waitFor(() => expect(document.getElementById('switch-active-et-3')).toBeTruthy());

    fireEvent.click(document.getElementById('switch-active-et-3'));

    await waitFor(() =>
      expect(employmentTypeService.update).toHaveBeenCalledWith('et-3', {
        code: 'PROBATION',
        name: 'Probation',
        nature: 'EMPLOYEE',
        active: true,
      })
    );
  });

  it('a type in use answers 409 on delete and offers to deactivate it instead', async () => {
    employmentTypeService.remove.mockRejectedValueOnce({
      status: 409,
      code: 'CONFLICT',
      message: 'Employment type CONSULTANT is held by 3 employees.',
    });
    employmentTypeService.update.mockResolvedValueOnce({});
    renderList();
    await waitFor(() => expect(screen.getByText('Consultant')).toBeDefined());

    fireEvent.click(document.getElementById('btn-delete-type-et-2'));
    await waitFor(() => fireEvent.click(screen.getByText('Yes')));

    await waitFor(() => {
      expect(screen.getByText('Employment type CONSULTANT is held by 3 employees.')).toBeDefined();
      expect(document.getElementById('btn-deactivate-instead')).toBeTruthy();
    });
    fireEvent.click(document.getElementById('btn-deactivate-instead'));

    await waitFor(() =>
      expect(employmentTypeService.update).toHaveBeenCalledWith(
        'et-2',
        expect.objectContaining({ code: 'CONSULTANT', active: false })
      )
    );
  });

  it('hides New, Make default and Edit without core.org.manage', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    renderList();
    await waitFor(() => expect(screen.getByText('Permanent')).toBeDefined());

    expect(document.getElementById('btn-new-type')).toBeNull();
    expect(document.getElementById('btn-default-et-2')).toBeNull();
    expect(document.getElementById('btn-edit-type-et-2')).toBeNull();
  });
});
