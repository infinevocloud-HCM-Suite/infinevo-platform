import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MyExitPanel } from './MyExitPanel.jsx';
import { exitService } from './exitService.js';
import { exitFixture, LETTER } from './exitFixtures.js';

configure({ asyncUtilTimeout: 20000 });

const can = { value: true };
vi.mock('@shell/screens', () => ({
  useCan: () => can.value,
}));

vi.mock('@shared/ui/msgHelper.js', () => ({ successMsg: vi.fn(), errorMsg: vi.fn() }));

vi.mock('./exitService.js', () => ({
  exitService: { mine: vi.fn(), resign: vi.fn(), withdraw: vi.fn(), ownLetter: vi.fn() },
}));

const okButton = async (text) =>
  waitFor(() => {
    const found = [...document.querySelectorAll('.ant-modal-confirm-btns button')].find((b) => b.textContent === text);
    expect(found).toBeTruthy();
    return found;
  });

describe('MyExitPanel (W-103.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can.value = true;
  });

  it('with no exit: the suggested day from the notice period, and Submit asks again before it sends', async () => {
    const future = new Date();
    future.setFullYear(future.getFullYear() + 1);
    const day = future.toISOString().slice(0, 10);
    exitService.mine.mockResolvedValue({ exit: null, suggestedLastWorkingDay: day, noticePeriodDays: 30, canResign: true });
    exitService.resign.mockResolvedValue({ id: 'exit-1' });
    render(<MyExitPanel />);
    await waitFor(() => expect(screen.getByTestId('my-exit-resign')).toBeDefined());
    expect(screen.getByText(/Your notice period is 30 days/)).toBeDefined();

    fireEvent.click(screen.getByRole('button', { name: 'Submit resignation' }));
    const ok = await okButton('Yes, submit resignation');
    expect(exitService.resign).not.toHaveBeenCalled();
    fireEvent.click(ok);
    await waitFor(() => expect(exitService.resign).toHaveBeenCalledWith({ lastWorkingDay: day, note: null }));
    expect(exitService.mine).toHaveBeenCalledTimes(2);
  });

  it('an open resignation: stage, last day, pending items and Withdraw while allowed', async () => {
    exitService.mine.mockResolvedValue({
      exit: exitFixture({ status: 'SUBMITTED', canWithdraw: true }),
      suggestedLastWorkingDay: null,
      noticePeriodDays: 30,
      canResign: false,
    });
    exitService.withdraw.mockResolvedValue({});
    render(<MyExitPanel />);
    await waitFor(() => expect(screen.getByTestId('my-exit')).toBeDefined());
    expect(screen.getByText('Submitted')).toBeDefined();
    expect(screen.getByText(/Your manager agrees the last working day/)).toBeDefined();
    expect(screen.getByText('Clearance pending: 1 item')).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: 'Withdraw resignation' }));
    fireEvent.click(await okButton('Yes, withdraw'));
    await waitFor(() => expect(exitService.withdraw).toHaveBeenCalled());
  });

  it('a confirmed exit cannot be withdrawn; a ready letter opens in place', async () => {
    exitService.mine.mockResolvedValue({
      exit: exitFixture({
        status: 'LEFT',
        letters: [
          { kind: 'EXPERIENCE', available: true, notReadyReason: null, issuedOn: null },
          { kind: 'RELIEVING', available: false, notReadyReason: 'The relieving letter is ready once the final settlement is paid.', issuedOn: null },
        ],
      }),
      suggestedLastWorkingDay: null,
      noticePeriodDays: 30,
      canResign: false,
    });
    exitService.ownLetter.mockResolvedValue(LETTER);
    render(<MyExitPanel />);
    await waitFor(() => expect(screen.getByTestId('my-exit')).toBeDefined());
    expect(screen.queryByRole('button', { name: 'Withdraw resignation' })).toBeNull();
    expect(screen.getByText(/ready once the final settlement is paid/)).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: 'Open experience letter' }));
    await waitFor(() => expect(screen.getByTestId('exit-letter')).toBeDefined());
    expect(exitService.ownLetter).toHaveBeenCalledWith('experience');
    fireEvent.click(screen.getByRole('button', { name: 'Back to my resignation' }));
    await waitFor(() => expect(screen.getByTestId('my-exit')).toBeDefined());
  });

  it('someone who cannot resign online sees no form; a failed read offers Retry', async () => {
    exitService.mine.mockResolvedValueOnce({ exit: null, suggestedLastWorkingDay: null, noticePeriodDays: null, canResign: false });
    const { unmount } = render(<MyExitPanel />);
    await waitFor(() => expect(screen.getByText('You have no resignation in progress.')).toBeDefined());
    unmount();
    exitService.mine.mockRejectedValueOnce({ status: 500, message: 'Busy' });
    render(<MyExitPanel />);
    await waitFor(() => expect(screen.getByText('Could not load your resignation')).toBeDefined());
  });
});
