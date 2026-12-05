import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Routes, Route } from 'react-router-dom';
import { EmploymentTypeForm } from './EmploymentTypeForm.jsx';
import { employmentTypeService } from './employmentTypeService.js';
import * as useCanModule from '@shell/screens';

vi.mock('./employmentTypeService.js', async () => {
  const actual = await vi.importActual('./employmentTypeService.js');
  return {
    ...actual,
    employmentTypeService: {
      get: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
    },
  };
});

// The real helper opens SweetAlert2, whose timers outlive the test and throw once jsdom is gone.
vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

const CONTRACT = {
  id: 'et-2',
  code: 'CONTRACT',
  name: 'Contract',
  nature: 'EMPLOYEE',
  natureLabel: 'Employee',
  defaultType: false,
  active: true,
  employeeCount: 5,
};

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/org/employment-types/new" element={<EmploymentTypeForm />} />
        <Route path="/org/employment-types/:id/edit" element={<EmploymentTypeForm />} />
        <Route path="/org/employment-types" element={<div>Types List</div>} />
      </Routes>
    </MemoryRouter>
  );
}

/** Opens the nature select and picks the option with this label. */
async function pickNature(label) {
  fireEvent.mouseDown(document.getElementById('select-nature'));
  const option = await waitFor(() => {
    const found = Array.from(document.querySelectorAll('.ant-select-item-option')).find(
      (el) => el.getAttribute('title') === label
    );
    if (!found) throw new Error(`option ${label} not rendered yet`);
    return found;
  });
  fireEvent.click(option);
}

describe('EmploymentTypeForm component', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
  });

  it('renders NotEntitled without core.org.manage', () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    renderAt('/org/employment-types/new');
    expect(screen.getByText('Module Not Subscribed')).toBeDefined();
  });

  it('blocks submission when code and name are missing', async () => {
    renderAt('/org/employment-types/new');
    fireEvent.click(document.getElementById('btn-submit-type'));

    await waitFor(() => {
      expect(screen.getByText('Type code is required')).toBeDefined();
      expect(screen.getByText('Type name is required')).toBeDefined();
    });
    expect(employmentTypeService.create).not.toHaveBeenCalled();
  });

  it('shows one help line per nature', async () => {
    renderAt('/org/employment-types/new');
    const help = () => document.getElementById('text-nature-help').textContent;

    expect(help()).toBe('Paid by salary payroll.');
    await pickNature('Apprentice');
    await waitFor(() => expect(help()).toBe('Paid by salary payroll; PF and ESI are usually off.'));
    await pickNature('Not an employee');
    await waitFor(() => expect(help()).toBe('Kept out of salary payroll; paid by bills.'));
    await pickNature('Non-executive director');
    await waitFor(() => expect(help()).toBe('Kept out of salary payroll; paid sitting fees.'));
  });

  it('creates a type with code, name, nature and active', async () => {
    employmentTypeService.create.mockResolvedValueOnce({ id: 'et-new' });
    renderAt('/org/employment-types/new');

    fireEvent.change(document.getElementById('input-code'), { target: { value: 'fixed_term' } });
    fireEvent.change(document.getElementById('input-name'), { target: { value: 'Fixed-term' } });
    fireEvent.click(document.getElementById('btn-submit-type'));

    await waitFor(() => {
      expect(employmentTypeService.create).toHaveBeenCalledWith({
        code: 'FIXED_TERM',
        name: 'Fixed-term',
        nature: 'EMPLOYEE',
        active: true,
      });
      expect(screen.getByText('Types List')).toBeDefined();
    });
  });

  it('on edit the code is read-only and a rename saves without a confirm', async () => {
    employmentTypeService.get.mockResolvedValueOnce(CONTRACT);
    employmentTypeService.update.mockResolvedValueOnce({});
    renderAt('/org/employment-types/et-2/edit');

    await waitFor(() => expect(screen.getByDisplayValue('Contract')).toBeDefined());
    expect(employmentTypeService.get).toHaveBeenCalledWith('et-2');
    expect(document.getElementById('input-code').disabled).toBe(true);
    expect(document.getElementById('text-holders').textContent).toContain('5 employee(s)');

    fireEvent.change(document.getElementById('input-name'), { target: { value: 'Contractual' } });
    fireEvent.click(document.getElementById('btn-submit-type'));

    await waitFor(() =>
      expect(employmentTypeService.update).toHaveBeenCalledWith('et-2', {
        code: 'CONTRACT',
        name: 'Contractual',
        nature: 'EMPLOYEE',
        active: true,
      })
    );
    expect(document.getElementById('text-nature-confirm')).toBeNull();
  });

  it('a nature change on a type employees hold asks first, naming how many move', async () => {
    employmentTypeService.get.mockResolvedValueOnce(CONTRACT);
    employmentTypeService.update.mockResolvedValueOnce({});
    renderAt('/org/employment-types/et-2/edit');
    await waitFor(() => expect(screen.getByDisplayValue('Contract')).toBeDefined());

    await pickNature('Not an employee');
    fireEvent.click(document.getElementById('btn-submit-type'));

    await waitFor(() =>
      expect(document.getElementById('text-nature-confirm').textContent).toContain(
        '5 employees will move to Not an employee'
      )
    );
    expect(employmentTypeService.update).not.toHaveBeenCalled();

    fireEvent.click(document.getElementById('btn-nature-confirm'));
    await waitFor(() =>
      expect(employmentTypeService.update).toHaveBeenCalledWith(
        'et-2',
        expect.objectContaining({ code: 'CONTRACT', nature: 'NON_EMPLOYEE' })
      )
    );
  });

  it('cancelling the nature confirm saves nothing', async () => {
    employmentTypeService.get.mockResolvedValueOnce(CONTRACT);
    renderAt('/org/employment-types/et-2/edit');
    await waitFor(() => expect(screen.getByDisplayValue('Contract')).toBeDefined());

    await pickNature('Apprentice');
    fireEvent.click(document.getElementById('btn-submit-type'));
    await waitFor(() => expect(document.getElementById('btn-nature-cancel')).toBeTruthy());
    fireEvent.click(document.getElementById('btn-nature-cancel'));

    await waitFor(() => expect(screen.getByDisplayValue('Contract')).toBeDefined());
    expect(employmentTypeService.update).not.toHaveBeenCalled();
  });

  it('renders NotFound when the type is not in the list', async () => {
    employmentTypeService.get.mockResolvedValueOnce(null);
    renderAt('/org/employment-types/missing/edit');

    await waitFor(() => expect(screen.getByText('404')).toBeDefined());
  });
});
