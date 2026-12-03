import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MyReviewsPanel } from './MyReviewsPanel.jsx';
import { performanceService } from './performanceService.js';
import { reviewFixture } from './performanceFixtures.js';

configure({ asyncUtilTimeout: 20000 });

const can = { value: true };
vi.mock('@shell/screens', () => ({
  useCan: () => can.value,
}));

vi.mock('@shared/ui/msgHelper.js', () => ({ successMsg: vi.fn(), errorMsg: vi.fn() }));

vi.mock('./performanceService.js', () => ({
  performanceService: { myReviews: vi.fn(), submitSelfReview: vi.fn() },
}));

const okButton = async (text) =>
  waitFor(() => {
    const found = [...document.querySelectorAll('.ant-modal-confirm-btns button')].find((b) => b.textContent === text);
    expect(found).toBeTruthy();
    return found;
  });

describe('MyReviewsPanel (W-106.1)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can.value = true;
  });

  it('submits the self-review after asking again', async () => {
    performanceService.myReviews.mockResolvedValue([reviewFixture({ canSelfReview: true })]);
    performanceService.submitSelfReview.mockResolvedValue({});
    render(<MyReviewsPanel />);

    fireEvent.mouseDown(await screen.findByRole('combobox', { name: 'Your rating' }));
    fireEvent.click(await screen.findByTitle('4 - Exceeds'));
    fireEvent.change(screen.getByLabelText('Your self-review'), { target: { value: 'Shipped two releases' } });
    fireEvent.click(screen.getByRole('button', { name: 'Submit self-review' }));
    fireEvent.click(await okButton('Submit'));

    await waitFor(() =>
      expect(performanceService.submitSelfReview).toHaveBeenCalledWith('review-1', {
        selfRating: 4,
        comments: 'Shipped two releases',
      })
    );
  });

  it("shows the manager's rating and comments only on a completed review", async () => {
    performanceService.myReviews.mockResolvedValue([
      reviewFixture({ id: 'r-1', cycleName: 'FY 2025', status: 'COMPLETED', selfRating: 3, managerRating: 5, managerComments: 'Outstanding year' }),
      reviewFixture({ id: 'r-2', cycleName: 'FY 2026', status: 'PENDING_MANAGER_REVIEW', selfRating: 4 }),
    ]);
    render(<MyReviewsPanel />);

    expect(await screen.findByText('5 - Outstanding')).toBeTruthy();
    expect(screen.getByText('Outstanding year')).toBeTruthy();
    expect(screen.getAllByText("Manager's rating")).toHaveLength(1);
    expect(screen.getByText('Ravi Kumar rates it next.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Submit self-review' })).toBeNull();
  });

  it('a failed load shows the error with Retry', async () => {
    performanceService.myReviews.mockRejectedValueOnce({ message: 'Server down' });
    performanceService.myReviews.mockResolvedValueOnce([]);
    render(<MyReviewsPanel />);

    expect(await screen.findByText('Could not load your reviews')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: /Retry/ }));
    expect(await screen.findByText('You have no performance review yet.')).toBeTruthy();
  });
});
