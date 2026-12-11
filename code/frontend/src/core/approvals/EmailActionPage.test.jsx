import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { EmailActionPage } from './EmailActionPage.jsx';
import { emailActionService } from './emailActionService.js';

vi.mock('./emailActionService.js', () => ({
  emailActionService: {
    preview: vi.fn(),
    confirm: vi.fn(),
  },
}));

describe('EmailActionPage', () => {
  const originalLocation = window.location;

  beforeEach(() => {
    vi.clearAllMocks();
    delete window.location;
    window.location = {
      ...originalLocation,
      pathname: '/approvals/email-action',
      search: '?token=signed-token-abc',
    };
    vi.spyOn(window.history, 'replaceState').mockImplementation(() => {});
  });

  afterEach(() => {
    window.location = originalLocation;
  });

  it('strips token from URL, renders leave details, and confirms approval', async () => {
    emailActionService.preview.mockResolvedValueOnce({
      status: 'READY',
      action: 'APPROVE',
      message: 'Confirm below to approve this request.',
      requesterName: 'Rahul Sharma',
      subjectTypeLabel: 'Casual Leave',
      fromDate: '15 Dec 2026',
      toDate: '17 Dec 2026',
      daysCount: '3 working days',
      reason: 'Family function',
      flowType: 'LEAVE',
    });
    emailActionService.confirm.mockResolvedValueOnce({
      status: 'COMPLETED',
      decision: 'APPROVED',
      instanceStatus: 'PENDING',
      message: 'Request approved. Moved to the next approver.',
    });

    render(<EmailActionPage />);

    expect(window.history.replaceState).toHaveBeenCalledWith({}, document.title, '/approvals/email-action');

    await waitFor(() => {
      expect(screen.getByText('Confirm Leave Approval')).toBeDefined();
      expect(screen.getByText('Rahul Sharma')).toBeDefined();
      expect(screen.getByText('Casual Leave')).toBeDefined();
    });

    fireEvent.change(document.getElementById('input-email-action-comment'), {
      target: { value: 'Approved from mail' },
    });
    fireEvent.click(document.getElementById('btn-confirm-email-action'));

    await waitFor(() => {
      expect(emailActionService.confirm).toHaveBeenCalledWith('signed-token-abc', 'Approved from mail');
      expect(screen.getByText('Leave Approved')).toBeDefined();
    });
  });

  it('requires a reason before confirming rejection', async () => {
    emailActionService.preview.mockResolvedValueOnce({
      status: 'READY',
      action: 'REJECT',
      message: 'Please provide a reason and confirm to reject this request.',
      requesterName: 'Rahul Sharma',
      subjectTypeLabel: 'Casual Leave',
      fromDate: '15 Dec 2026',
      toDate: '17 Dec 2026',
      daysCount: '3 working days',
      reason: 'Family function',
      flowType: 'LEAVE',
    });
    emailActionService.confirm.mockResolvedValueOnce({
      status: 'COMPLETED',
      decision: 'REJECTED',
      instanceStatus: 'REJECTED',
      message: 'Request rejected.',
    });

    render(<EmailActionPage />);

    await waitFor(() => {
      expect(screen.getByText('Confirm Leave Rejection')).toBeDefined();
    });

    fireEvent.click(document.getElementById('btn-confirm-email-action'));
    expect(emailActionService.confirm).not.toHaveBeenCalled();
    expect(screen.getByText('Please enter a reason when rejecting this request.')).toBeDefined();

    fireEvent.change(document.getElementById('input-email-action-comment'), {
      target: { value: 'Team sprint release' },
    });
    fireEvent.click(document.getElementById('btn-confirm-email-action'));

    await waitFor(() => {
      expect(emailActionService.confirm).toHaveBeenCalledWith('signed-token-abc', 'Team sprint release');
      expect(screen.getByText('Leave Rejected')).toBeDefined();
    });
  });

  it('shows unavailable banner when step has already escalated', async () => {
    emailActionService.preview.mockResolvedValueOnce({
      status: 'ESCALATED',
      action: 'APPROVE',
      message: 'This approval step has already been escalated or reassigned and can no longer be acted on from this link.',
      requesterName: 'Rahul Sharma',
      subjectTypeLabel: 'Casual Leave',
      fromDate: '15 Dec 2026',
      toDate: '17 Dec 2026',
      daysCount: '3 working days',
      reason: 'Family function',
      flowType: 'LEAVE',
    });

    render(<EmailActionPage />);

    await waitFor(() => {
      expect(screen.getByText('Action no longer available')).toBeDefined();
      expect(document.getElementById('btn-confirm-email-action')).toBeNull();
    });
  });

  it('shows error screen when token verification fails', async () => {
    emailActionService.preview.mockRejectedValueOnce(new Error('This approval link is invalid or has expired.'));

    render(<EmailActionPage />);

    await waitFor(() => {
      expect(screen.getByText('Approval link unavailable')).toBeDefined();
      expect(screen.getByText('This approval link is invalid or has expired.')).toBeDefined();
    });
  });
});
