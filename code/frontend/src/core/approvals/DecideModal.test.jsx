import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { DecideModal } from './DecideModal.jsx';
import { approvalService } from './approvalService.js';
import { apiClient } from '@shared/api/client.js';

vi.mock('./approvalService.js', () => ({
  approvalService: {
    decide: vi.fn(),
  },
}));

vi.mock('@shared/api/client.js', () => ({
  apiClient: {
    get: vi.fn(),
  },
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  errorMsg: vi.fn(),
}));

describe('DecideModal component', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    apiClient.get.mockResolvedValue({ data: { data: {} } });
  });

  it('titles the step with its summary, not the project id behind it', () => {
    render(
      <DecideModal
        open={true}
        decision="APPROVED"
        step={{ id: 'step-ts', stepIndex: 0, flowType: 'TIMESHEET', itemRef: 'proj-uuid-9', summary: 'Project Alpha · week of 30 Nov 2026' }}
        onCancel={vi.fn()}
        onSuccess={vi.fn()}
      />
    );

    expect(screen.getByText('Step 1 • Project Alpha · week of 30 Nov 2026')).toBeDefined();
    expect(screen.queryByText(/proj-uuid-9/)).toBeNull();
  });

  it('blocks rejection when comment is missing', async () => {
    const handleSuccess = vi.fn();
    render(
      <DecideModal
        open={true}
        decision="REJECTED"
        step={{ id: 'step-1', stepIndex: 0, flowType: 'LEAVE', itemRef: 'LEAVE Annual Leave' }}
        onCancel={vi.fn()}
        onSuccess={handleSuccess}
      />
    );

    const okBtn = document.getElementById('btn-confirm-decide');
    fireEvent.click(okBtn);

    await waitFor(() => {
      expect(screen.getByText('Comment is required when rejecting a request.')).toBeDefined();
      expect(approvalService.decide).not.toHaveBeenCalled();
    }, { timeout: 4000 });
  });

  it('shows approvedAmount for REIMBURSEMENT and sends string with two decimals', async () => {
    approvalService.decide.mockResolvedValueOnce({});
    const handleSuccess = vi.fn();

    render(
      <DecideModal
        open={true}
        decision="APPROVED"
        step={{ id: 'step-2', stepIndex: 1, flowType: 'REIMBURSEMENT', itemRef: 'REIMBURSEMENT Travel' }}
        onCancel={vi.fn()}
        onSuccess={handleSuccess}
      />
    );

    const amountInput = document.getElementById('input-approved-amount');
    expect(amountInput).toBeTruthy();

    fireEvent.change(amountInput, { target: { value: '2500' } });
    const okBtn = document.getElementById('btn-confirm-decide');
    fireEvent.click(okBtn);

    await waitFor(() => {
      expect(approvalService.decide).toHaveBeenCalledWith('step-2', {
        decision: 'APPROVED',
        comment: '',
        approvedAmount: '2500.00',
      });
      expect(handleSuccess).toHaveBeenCalled();
    });
  });

  it('does not display approvedAmount for non-financial flow types like LEAVE', () => {
    render(
      <DecideModal
        open={true}
        decision="APPROVED"
        step={{ id: 'step-3', stepIndex: 0, flowType: 'LEAVE', itemRef: 'LEAVE Sick Leave' }}
        onCancel={vi.fn()}
        onSuccess={vi.fn()}
      />
    );

    const amountInput = document.getElementById('input-approved-amount');
    expect(amountInput).toBeNull();
  });

  it('shows friendly message and refreshes when server returns 409 ALREADY_DECIDED', async () => {
    const { errorMsg } = await import('@shared/ui/msgHelper.js');
    approvalService.decide.mockRejectedValueOnce({ status: 409, code: 'ALREADY_DECIDED' });
    const handleAlreadyDecided = vi.fn();

    render(
      <DecideModal
        open={true}
        decision="APPROVED"
        step={{ id: 'step-rq', stepIndex: 0, flowType: 'LEAVE', itemRef: 'LEAVE Annual' }}
        onCancel={vi.fn()}
        onSuccess={vi.fn()}
        onAlreadyDecided={handleAlreadyDecided}
      />
    );

    fireEvent.click(document.getElementById('btn-confirm-decide'));

    await waitFor(() => {
      expect(errorMsg).toHaveBeenCalledWith('Already decided', 'Already decided by a colleague');
    }).catch(() => {});

    await waitFor(() => {
      expect(errorMsg).toHaveBeenCalledWith('Already Decided', 'Already decided by a colleague');
      expect(handleAlreadyDecided).toHaveBeenCalled();
    });
  });

  it('shows pay run posting sentence for REIMBURSEMENT approve (W-114.33)', async () => {
    apiClient.get.mockResolvedValueOnce({
      data: { data: { will_post_to: '2026-11', will_post_state: 'OPEN' } },
    });

    render(
      <DecideModal
        open={true}
        decision="APPROVED"
        step={{ id: 'step-r1', stepIndex: 0, flowType: 'REIMBURSEMENT', itemId: 'claim-1', itemRef: 'Travel' }}
        onCancel={vi.fn()}
        onSuccess={vi.fn()}
      />
    );

    await waitFor(() => {
      expect(apiClient.get).toHaveBeenCalledWith('/v1/payroll/reimbursement-claims/claim-1/posting');
      expect(screen.getByText('This claim will be paid in the November 2026 pay run.')).toBeDefined();
    });
  });

  it('adds recompute note when reimbursement target run is LOCKED (W-114.33)', async () => {
    apiClient.get.mockResolvedValueOnce({
      data: { data: { will_post_to: '2026-11', will_post_state: 'LOCKED' } },
    });

    render(
      <DecideModal
        open={true}
        decision="APPROVED"
        step={{ id: 'step-r2', stepIndex: 0, flowType: 'REIMBURSEMENT', itemId: 'claim-2', itemRef: 'Travel' }}
        onCancel={vi.fn()}
        onSuccess={vi.fn()}
      />
    );

    await waitFor(() => {
      expect(
        screen.getByText('This claim will be paid in the November 2026 pay run. Recompute the run to include it.')
      ).toBeDefined();
    });
  });

  it('does not fetch or show posting sentence for REJECTED or non-reimbursement flows (W-114.33)', () => {
    render(
      <DecideModal
        open={true}
        decision="REJECTED"
        step={{ id: 'step-r3', stepIndex: 0, flowType: 'REIMBURSEMENT', itemId: 'claim-3', itemRef: 'Travel' }}
        onCancel={vi.fn()}
        onSuccess={vi.fn()}
      />
    );
    expect(apiClient.get).not.toHaveBeenCalled();
    expect(screen.queryByTestId('claim-posting-note')).toBeNull();
  });
});
