import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { assistantService } from './assistantService.js';
import { AssistantLauncher, seenTodayKey } from './AssistantLauncher.jsx';
import PropTypes from 'prop-types';
import { MemoryRouter } from 'react-router-dom';
import { NavigationProvider } from '../navigation/useNavigation.js';

const FEED = { items: [{ key: 'core.leave.types', labelKey: 'nav.leave.types', path: '/leave/types' }], actions: [] };

/** The drawer reads the route and the menu (W-114.13). */
function Shell({ children }) {
  return (
    <MemoryRouter initialEntries={['/leave/types']}>
      <NavigationProvider value={FEED}>{children}</NavigationProvider>
    </MemoryRouter>
  );
}

Shell.propTypes = { children: PropTypes.node };

const on = { enabled: true, monthlyRequestCap: 500, usedThisMonth: 0, month: '2026-11' };

describe('AssistantLauncher', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    window.localStorage.clear();
    vi.spyOn(assistantService, 'linkTargets').mockResolvedValue([]);
    vi.spyOn(assistantService, 'getHome').mockResolvedValue(null);
  });

  it('renders no button when the helper is off', async () => {
    const getStatus = vi.spyOn(assistantService, 'getStatus').mockResolvedValue({ ...on, enabled: false });
    const { container } = render(<AssistantLauncher />, { wrapper: Shell });
    await waitFor(() => expect(getStatus).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('button', { name: 'Ask the AI helper' })).toBeNull();
    expect(container.innerHTML).toBe('');
  });

  it('renders no button when the status call fails', async () => {
    const getStatus = vi.spyOn(assistantService, 'getStatus').mockRejectedValue({ code: 'INTERNAL', status: 500 });
    const { container } = render(<AssistantLauncher />, { wrapper: Shell });
    await waitFor(() => expect(getStatus).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('button', { name: 'Ask the AI helper' })).toBeNull();
    expect(container.innerHTML).toBe('');
  });

  it('renders the button when the helper is on, and it opens the drawer', async () => {
    vi.spyOn(assistantService, 'getStatus').mockResolvedValue(on);
    render(<AssistantLauncher />, { wrapper: Shell });
    const button = await screen.findByRole('button', { name: 'Ask the AI helper' });
    expect(document.getElementById('btn-ai-helper')).not.toBeNull();
    expect(screen.queryByText('AI helper')).toBeNull();

    fireEvent.click(button);
    expect(await screen.findByText('AI helper')).toBeDefined();
    expect(screen.getByTestId('assistant-usage').textContent).toBe('0 of 500 this month');
  });

  it('moves focus to the input on open and back to the button on close', async () => {
    vi.spyOn(assistantService, 'getStatus').mockResolvedValue(on);
    render(<AssistantLauncher />, { wrapper: Shell });
    const button = await screen.findByRole('button', { name: 'Ask the AI helper' });

    fireEvent.click(button);
    const input = await screen.findByLabelText('Your question');
    await waitFor(() => expect(document.activeElement).toBe(input));

    fireEvent.keyDown(input, { key: 'Escape', code: 'Escape', keyCode: 27 });
    await waitFor(() => expect(document.activeElement).toBe(document.getElementById('btn-ai-helper')));
  });

  it('refreshes the usage line after an answer', async () => {
    const getStatus = vi
      .spyOn(assistantService, 'getStatus')
      .mockResolvedValueOnce(on)
      .mockResolvedValueOnce({ ...on, usedThisMonth: 1 });
    vi.spyOn(assistantService, 'createSession').mockResolvedValue({ id: 's1' });
    vi.spyOn(assistantService, 'sendMessage').mockResolvedValue({
      message: { id: 'a1', role: 'ASSISTANT', content: 'Answer' },
      proposedAction: null,
    });
    render(<AssistantLauncher />, { wrapper: Shell });
    fireEvent.click(await screen.findByRole('button', { name: 'Ask the AI helper' }));

    const input = screen.getByLabelText('Your question');
    fireEvent.change(input, { target: { value: 'Hello' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send' }));

    expect(await screen.findByText('Answer')).toBeDefined();
    await waitFor(() => expect(screen.getByTestId('assistant-usage').textContent).toBe('1 of 500 this month'));
    expect(getStatus).toHaveBeenCalledTimes(2);
  });

  it('opens once a day when attention > 0, shows tiles, and respects Dont open by itself (W-114.37)', async () => {
    vi.spyOn(assistantService, 'getStatus').mockResolvedValue(on);
    vi.spyOn(assistantService, 'getHome').mockResolvedValue({
      attention: 2,
      tiles: [
        {
          id: 'approvals-pending',
          label: 'Approve requests',
          count: 2,
          hint: 'Waiting in your approvals inbox',
          kind: 'OPEN_SCREEN',
          route: '/approvals',
        },
      ],
    });

    const { unmount } = render(<AssistantLauncher />, { wrapper: Shell });
    expect(await screen.findByText('I can help you with')).toBeDefined();
    expect(screen.getByText('Approve requests (2)')).toBeDefined();
    fireEvent.click(screen.getByTestId('btn-ai-dont-open'));
    unmount();

    // Subsequent load respects opt-out and seen-today
    render(<AssistantLauncher />, { wrapper: Shell });
    await screen.findByRole('button', { name: 'Ask the AI helper' });
    expect(screen.queryByText('I can help you with')).toBeNull();
  });

  it('shows bubble when attention is 0 and never auto-opens on phone (W-114.37)', async () => {
    vi.spyOn(assistantService, 'getStatus').mockResolvedValue(on);
    vi.spyOn(assistantService, 'getHome').mockResolvedValue({
      attention: 0,
      tiles: [],
    });

    render(<AssistantLauncher phone={true} />, { wrapper: Shell });
    expect(await screen.findByTestId('assistant-bubble')).toBeDefined();
    expect(screen.queryByText('I can help you with')).toBeNull();
  });
});

describe('seenTodayKey', () => {
  it('uses the local calendar day, not the UTC one', () => {
    // 1 Dec, 00:30 local time: the key is 1 Dec wherever the browser is, whatever the UTC date.
    expect(seenTodayKey(new Date(2026, 11, 1, 0, 30))).toBe('ai_helper_seen_2026-12-01');
  });
});
