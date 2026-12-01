import { describe, it, expect, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { FeedbackButtons, FEEDBACK_TEXT } from './FeedbackButtons.jsx';
import { assistantService } from './assistantService.js';

const up = () => screen.getByRole('button', { name: FEEDBACK_TEXT.up });
const down = () => screen.getByRole('button', { name: FEEDBACK_TEXT.down });
const pressed = (el) => el.getAttribute('aria-pressed');

describe('FeedbackButtons (W-114.25)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(assistantService, 'setFeedback').mockResolvedValue({});
    vi.spyOn(assistantService, 'removeFeedback').mockResolvedValue(undefined);
  });

  it('not rated: two thumbs, neither pressed, no reasons', () => {
    render(<FeedbackButtons messageId="m1" />);
    expect(pressed(up())).toBe('false');
    expect(pressed(down())).toBe('false');
    expect(screen.queryByRole('group', { name: FEEDBACK_TEXT.reasonsLabel })).toBeNull();
  });

  it("up calls setFeedback(id, 'UP') and marks the thumb", async () => {
    render(<FeedbackButtons messageId="m1" />);
    fireEvent.click(up());

    await waitFor(() => expect(assistantService.setFeedback).toHaveBeenCalledTimes(1));
    expect(assistantService.setFeedback.mock.calls[0]).toEqual(['m1', 'UP']);
    await waitFor(() => expect(pressed(up())).toBe('true'));
    expect(screen.queryByRole('group', { name: FEEDBACK_TEXT.reasonsLabel })).toBeNull();
  });

  it('down shows the three reasons and sends the chosen one', async () => {
    render(<FeedbackButtons messageId="m1" />);
    fireEvent.click(down());

    await waitFor(() => expect(assistantService.setFeedback.mock.calls[0]).toEqual(['m1', 'DOWN']));
    const wrongFigure = await screen.findByRole('button', { name: 'Wrong figure' });
    expect(screen.getByRole('button', { name: 'Did not answer' })).toBeDefined();
    expect(screen.getByRole('button', { name: 'Other' })).toBeDefined();
    await waitFor(() => expect(wrongFigure.disabled).toBe(false));

    fireEvent.click(wrongFigure);
    await waitFor(() =>
      expect(assistantService.setFeedback.mock.calls[1]).toEqual(['m1', 'DOWN', 'WRONG_FIGURE']),
    );
    await waitFor(() =>
      expect(pressed(screen.getByRole('button', { name: 'Wrong figure' }))).toBe('true'),
    );
    expect(pressed(screen.getByRole('button', { name: 'Other' }))).toBe('false');
  });

  it('clicking the chosen thumb calls removeFeedback and clears it', async () => {
    render(<FeedbackButtons messageId="m1" initial={{ rating: 'UP', reasonCode: null }} />);
    expect(pressed(up())).toBe('true');

    fireEvent.click(up());

    await waitFor(() => expect(assistantService.removeFeedback).toHaveBeenCalledWith('m1'));
    expect(assistantService.setFeedback).not.toHaveBeenCalled();
    await waitFor(() => expect(pressed(up())).toBe('false'));
  });

  it('a saved thumbs down shows its reason as chosen', () => {
    render(<FeedbackButtons messageId="m1" initial={{ rating: 'DOWN', reasonCode: 'DID_NOT_ANSWER' }} />);
    expect(pressed(down())).toBe('true');
    expect(pressed(screen.getByRole('button', { name: 'Did not answer' }))).toBe('true');
    expect(pressed(screen.getByRole('button', { name: 'Wrong figure' }))).toBe('false');
  });

  it('a failed save restores the thumb and shows the line', async () => {
    assistantService.setFeedback.mockRejectedValue({ status: 500 });
    render(<FeedbackButtons messageId="m1" initial={{ rating: 'UP', reasonCode: null }} />);

    fireEvent.click(down());

    expect(await screen.findByText(FEEDBACK_TEXT.notSaved)).toBeDefined();
    expect(pressed(up())).toBe('true');
    expect(pressed(down())).toBe('false');
    expect(screen.queryByRole('group', { name: FEEDBACK_TEXT.reasonsLabel })).toBeNull();
  });

  it('a failed removal puts the rating back', async () => {
    assistantService.removeFeedback.mockRejectedValue({ status: 500 });
    render(<FeedbackButtons messageId="m1" initial={{ rating: 'DOWN', reasonCode: 'OTHER' }} />);

    fireEvent.click(down());

    expect(await screen.findByText(FEEDBACK_TEXT.notSaved)).toBeDefined();
    expect(pressed(down())).toBe('true');
    expect(pressed(screen.getByRole('button', { name: 'Other' }))).toBe('true');
  });

  it('works with the keyboard: the thumbs are buttons that take focus', () => {
    render(<FeedbackButtons messageId="m1" />);
    up().focus();
    expect(document.activeElement).toBe(up());
    expect(up().tagName).toBe('BUTTON');
    expect(down().tagName).toBe('BUTTON');
  });

  it('there is no text input in the component, in any state', async () => {
    const { container } = render(<FeedbackButtons messageId="m1" />);
    expect(container.querySelector('input, textarea, [contenteditable]')).toBeNull();

    fireEvent.click(down());
    await screen.findByRole('button', { name: 'Other' });
    expect(container.querySelector('input, textarea, [contenteditable]')).toBeNull();
    expect(screen.queryByRole('textbox')).toBeNull();
  });
});
