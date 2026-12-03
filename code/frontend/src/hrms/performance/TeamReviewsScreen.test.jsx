import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { TeamReviewsScreen } from './TeamReviewsScreen.jsx';
import { performanceService } from './performanceService.js';
import { reviewFixture } from './performanceFixtures.js';

configure({ asyncUtilTimeout: 20000 });

vi.mock('@shared/ui/msgHelper.js', () => ({ successMsg: vi.fn(), errorMsg: vi.fn() }));

vi.mock('./performanceService.js', () => ({
  performanceService: { teamReviews: vi.fn(), submitManagerReview: vi.fn() },
}));

const ROWS = [
  reviewFixture({ id: 'r-wait', employeeName: 'Asha Rao', status: 'PENDING_SELF_REVIEW' }),
  reviewFixture({
    id: 'r-ready',
    employeeName: 'Vikram Shah',
    employeeNumber: 'E-002',
    status: 'PENDING_MANAGER_REVIEW',
    selfRating: 4,
    selfComments: 'Shipped two releases',
    canRate: true,
  }),
  reviewFixture({
    id: 'r-done',
    employeeName: 'Meera Iyer',
    employeeNumber: 'E-003',
    status: 'COMPLETED',
    selfRating: 3,
    managerRating: 5,
    managerComments: 'Outstanding year',
  }),
];

describe('TeamReviewsScreen (W-106.1)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('offers Evaluate only on the review waiting for the rating; the others say why or open read-only', async () => {
    performanceService.teamReviews.mockResolvedValue(ROWS);
    render(<TeamReviewsScreen />);

    await screen.findByText('Vikram Shah');
    expect(screen.getAllByRole('button', { name: 'Evaluate' })).toHaveLength(1);
    expect(screen.getByText('Waiting for self-review', { selector: 'span.ant-typography' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'View' })).toBeTruthy();
    expect(screen.getByText('5 - Outstanding')).toBeTruthy();
  });

  it('Evaluate shows the self-review and submits the rating', async () => {
    performanceService.teamReviews.mockResolvedValue(ROWS);
    performanceService.submitManagerReview.mockResolvedValue({});
    render(<TeamReviewsScreen />);

    fireEvent.click(await screen.findByRole('button', { name: 'Evaluate' }));
    expect(await screen.findByText('Shipped two releases')).toBeTruthy();
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Rating' }));
    fireEvent.click(await screen.findByTitle('4 - Exceeds'));
    fireEvent.click(screen.getByRole('button', { name: 'Submit rating' }));

    await waitFor(() =>
      expect(performanceService.submitManagerReview).toHaveBeenCalledWith('r-ready', {
        managerRating: 4,
        comments: null,
      })
    );
  });

  it('a failed load shows the error with Retry, not an empty table', async () => {
    performanceService.teamReviews.mockRejectedValueOnce({ message: 'Server down' });
    performanceService.teamReviews.mockResolvedValueOnce(ROWS);
    render(<TeamReviewsScreen />);

    expect(await screen.findByText("Could not load your team's reviews")).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /Retry/ }));
    expect(await screen.findByText('Vikram Shah')).toBeTruthy();
  });
});
