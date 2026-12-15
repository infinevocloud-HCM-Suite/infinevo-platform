import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { EmployeeSelect } from './EmployeeSelect.jsx';
import { claimService } from './claimService.js';

vi.mock('./claimService.js', () => ({
  claimService: { searchEmployees: vi.fn(), getEmployee: vi.fn() },
}));

const ASHA = { id: 'e1', firstName: 'Asha', lastName: 'Rao', employeeNumber: 'E01' };
const RAVI = { id: 'e-deep', firstName: 'Ravi', lastName: 'Kumar', employeeNumber: 'E77' };

const shownText = () => document.querySelector('.ant-select-selection-item')?.textContent;

describe('EmployeeSelect', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    claimService.searchEmployees.mockResolvedValue([ASHA]);
  });

  it('a value outside the first search page is read by id and shown by name, not as the raw id', async () => {
    claimService.getEmployee.mockResolvedValue(RAVI);
    render(<EmployeeSelect value="e-deep" onChange={() => {}} ariaLabel="Employee" />);

    await waitFor(() => expect(shownText()).toBe('E77 — Ravi Kumar'));
    expect(claimService.getEmployee).toHaveBeenCalledWith('e-deep');
    expect(claimService.getEmployee).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('e-deep')).toBeNull();
  });

  it('a failed read by id leaves the box as it was', async () => {
    claimService.getEmployee.mockRejectedValue(new Error('404'));
    render(<EmployeeSelect value="e-deep" onChange={() => {}} ariaLabel="Employee" />);

    await waitFor(() => expect(claimService.getEmployee).toHaveBeenCalledWith('e-deep'));
    await waitFor(() => expect(claimService.searchEmployees).toHaveBeenCalled());
    expect(shownText()).toBe('e-deep');
  });

  it('with no value nothing is read by id', async () => {
    render(<EmployeeSelect onChange={() => {}} ariaLabel="Employee" />);

    await waitFor(() => expect(claimService.searchEmployees).toHaveBeenCalledWith(''));
    expect(claimService.getEmployee).not.toHaveBeenCalled();
  });

  it('forwards employmentNature when specified', async () => {
    render(<EmployeeSelect onChange={() => {}} ariaLabel="Person" employmentNature="NON_EMPLOYEE" />);

    await waitFor(() =>
      expect(claimService.searchEmployees).toHaveBeenCalledWith('', { employmentNature: 'NON_EMPLOYEE' }),
    );
  });
});
