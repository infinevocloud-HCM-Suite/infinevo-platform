import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import { ChallanAllocationDrawer, changesByRun, deductionChanges } from './ChallanAllocationDrawer';
import { form24QService } from './form24QService';

vi.mock('./form24QService', () => ({
  form24QService: { candidates: vi.fn(), allocate: vi.fn(), deductionCandidates: vi.fn(), allocateDeductions: vi.fn() },
}));

const challan = { id: 'c1', bsrCode: '0510304', challanSerialNo: '12', allocatableAmount: '1500.00', filed: false };
const candidates = [
  { payRunId: 'r1', period: '2026-10', employeeId: 'e1', employeeNumber: 'E-1', employeeName: 'Asha', tdsDeducted: '1000.00', allocatedElsewhere: '0', allocatedHere: '0' },
  { payRunId: 'r2', period: '2026-11', employeeId: 'e1', employeeNumber: 'E-1', employeeName: 'Asha', tdsDeducted: '1000.00', allocatedElsewhere: '400.00', allocatedHere: '0' },
];

describe('ChallanAllocationDrawer (W-89)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    form24QService.candidates.mockResolvedValue(candidates);
    form24QService.allocate.mockResolvedValue({});
  });

  it('sends only the changed amounts, lowered ones before raised ones', () => {
    expect(changesByRun(candidates, { 'r1:e1': 1000, 'r2:e1': 0 })).toEqual([['r1', [{ employeeId: 'e1', amount: 1000 }]]]);
    const moved = [
      { ...candidates[0], allocatedHere: '0' },
      { ...candidates[1], allocatedHere: '600.00' },
    ];
    expect(changesByRun(moved, { 'r1:e1': 600, 'r2:e1': 0 })).toEqual([
      ['r2', [{ employeeId: 'e1', amount: 0 }]],
      ['r1', [{ employeeId: 'e1', amount: 600 }]],
    ]);
  });

  it('"Fill remaining" covers open TDS in order up to the challan\'s tax, then saves one call per run', async () => {
    const onSaved = vi.fn();
    const onClose = vi.fn();
    render(<ChallanAllocationDrawer open challan={challan} onClose={onClose} onSaved={onSaved} />);
    await waitFor(() => expect(screen.getByText('2026-11')).toBeDefined());

    fireEvent.click(screen.getByTestId('btn-fill-remaining'));
    // 1000 for October, then 500 of November's 600 open: the challan's 1500 is used up.
    await waitFor(() => expect(screen.getByTestId('allocation-left').textContent).toMatch(/0\.00/));

    fireEvent.click(screen.getByTestId('btn-save-allocation'));
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(form24QService.allocate).toHaveBeenCalledWith('c1', 'r1', [{ employeeId: 'e1', amount: 1000 }]);
    expect(form24QService.allocate).toHaveBeenCalledWith('c1', 'r2', [{ employeeId: 'e1', amount: 500 }]);
    expect(onClose).toHaveBeenCalled();
  });

  it('shows the server\'s refusal and stays open', async () => {
    form24QService.allocate.mockRejectedValue({ message: 'more than the challan' });
    const onClose = vi.fn();
    render(<ChallanAllocationDrawer open challan={challan} onClose={onClose} />);
    await waitFor(() => expect(screen.getByText('2026-10')).toBeDefined());
    fireEvent.click(screen.getByTestId('btn-fill-remaining'));
    fireEvent.click(screen.getByTestId('btn-save-allocation'));
    await waitFor(() => expect(screen.getByText('more than the challan')).toBeDefined());
    expect(onClose).not.toHaveBeenCalled();
  });

  describe('Form 140 challan (W-125.10)', () => {
    const challan140 = { ...challan, id: 'c140', form: '140', allocatableAmount: '7000.00' };
    const deductions = [
      { deductionId: 'd1', billId: 'b1', invoiceNumber: 'INV-1', payeeId: 'p1', payeeName: 'Ravi Consulting', kindCode: 'PROF', kindName: 'Professional fees', deductionDate: '2026-10-05', amount: '50000.00', tdsDeducted: '5000.00', allocatedElsewhere: '0', allocatedHere: '0', remaining: '5000.00' },
      { deductionId: 'd2', billId: 'b2', invoiceNumber: 'INV-2', payeeId: 'p2', payeeName: 'Build Co', kindCode: 'CONT', kindName: 'Contract work', deductionDate: '2026-11-10', amount: '300000.00', tdsDeducted: '6000.00', allocatedElsewhere: '1000.00', allocatedHere: '0', remaining: '5000.00' },
    ];

    beforeEach(() => {
      form24QService.deductionCandidates.mockResolvedValue(deductions);
      form24QService.allocateDeductions.mockResolvedValue({});
    });

    it('lists the quarter\'s deductions instead of pay runs', async () => {
      render(<ChallanAllocationDrawer open challan={challan140} onClose={vi.fn()} />);
      await waitFor(() => expect(screen.getByText('Ravi Consulting')).toBeDefined());
      expect(form24QService.deductionCandidates).toHaveBeenCalledWith('c140');
      expect(form24QService.candidates).not.toHaveBeenCalled();
      expect(screen.getByText('INV-2')).toBeDefined();
      expect(screen.getByText('Bill no.')).toBeDefined();
      expect(screen.getByText('Other challans')).toBeDefined();
      expect(screen.queryByText('Month')).toBeNull();
    });

    it('"Fill remaining" covers open TDS up to the challan\'s tax, and Save sends one request', async () => {
      const onSaved = vi.fn();
      const onClose = vi.fn();
      render(<ChallanAllocationDrawer open challan={challan140} onClose={onClose} onSaved={onSaved} />);
      await waitFor(() => expect(screen.getByText('Build Co')).toBeDefined());
      fireEvent.click(screen.getByTestId('btn-fill-remaining'));
      // 5000 for INV-1, then 2000 of INV-2's 5000 open: the challan's 7000 is used up.
      await waitFor(() => expect(screen.getByTestId('allocation-left').textContent).toMatch(/0\.00/));
      fireEvent.click(screen.getByTestId('btn-save-allocation'));
      await waitFor(() => expect(onSaved).toHaveBeenCalled());
      expect(form24QService.allocateDeductions).toHaveBeenCalledTimes(1);
      expect(form24QService.allocateDeductions).toHaveBeenCalledWith('c140', [
        { deductionId: 'd1', amount: 5000 },
        { deductionId: 'd2', amount: 2000 },
      ]);
      expect(form24QService.allocate).not.toHaveBeenCalled();
      expect(onClose).toHaveBeenCalled();
    });

    it('sends only changed deductions, lowered ones first', () => {
      const had = [
        { ...deductions[0], allocatedHere: '3000.00' },
        { ...deductions[1], allocatedHere: '0' },
      ];
      expect(deductionChanges(had, { d1: 0, d2: 3000 })).toEqual([
        { deductionId: 'd1', amount: 0 },
        { deductionId: 'd2', amount: 3000 },
      ]);
      expect(deductionChanges(had, { d1: 3000, d2: 0 })).toEqual([]);
    });
  });
});
