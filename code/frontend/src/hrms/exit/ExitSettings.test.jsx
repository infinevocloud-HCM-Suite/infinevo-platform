import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { ExitSettings } from './ExitSettings.jsx';
import { exitService } from './exitService.js';

configure({ asyncUtilTimeout: 20000 });

const can = { value: true };
vi.mock('@shell/screens', () => ({
  useCan: () => can.value,
  NotEntitled: () => <div>Not entitled</div>,
}));

vi.mock('@shared/ui/msgHelper.js', () => ({ successMsg: vi.fn(), errorMsg: vi.fn() }));

vi.mock('./exitService.js', () => ({
  exitService: {
    settings: vi.fn(),
    saveSettings: vi.fn(),
    items: vi.fn(),
    createItem: vi.fn(),
    updateItem: vi.fn(),
  },
}));

const ITEMS = [
  {
    id: 'i-1',
    code: 'ID_CARD_RETURNED',
    title: 'ID card returned',
    description: null,
    managerMayTick: false,
    active: true,
    sortOrder: 20,
  },
  {
    id: 'i-2',
    code: 'HANDOVER_DONE',
    title: 'Work handed over',
    description: 'Files and passwords',
    managerMayTick: true,
    active: false,
    sortOrder: 50,
  },
];

describe('ExitSettings (W-103.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can.value = true;
    exitService.settings.mockResolvedValue({ signatoryName: 'Neha Shah', signatoryTitle: 'HR Manager' });
    exitService.items.mockResolvedValue(ITEMS);
    exitService.saveSettings.mockResolvedValue({});
    exitService.createItem.mockResolvedValue({});
    exitService.updateItem.mockResolvedValue({});
  });

  it('shows the signatory and the checklist, with which items the manager may tick and which are off', async () => {
    render(<ExitSettings />);
    await waitFor(() => expect(screen.getByText('Work handed over')).toBeDefined());
    expect(screen.getByDisplayValue('Neha Shah')).toBeDefined();
    expect(screen.getByDisplayValue('HR Manager')).toBeDefined();
    expect(screen.getByText('Files and passwords')).toBeDefined();
    expect(screen.getByText('Off')).toBeDefined();
    // Every column has a visible header (the e2e menu walk refuses an empty one).
    const headers = [...document.querySelectorAll('.ant-table-thead th')].map((th) => th.textContent.trim());
    expect(headers).toEqual(['Order', 'Item', 'Manager may tick', 'In use', 'Actions']);
  });

  it('saves the signatory, an empty name as none', async () => {
    render(<ExitSettings />);
    await waitFor(() => expect(screen.getByDisplayValue('Neha Shah')).toBeDefined());
    fireEvent.change(screen.getByDisplayValue('Neha Shah'), { target: { value: '  ' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save signatory' }));
    await waitFor(() =>
      expect(exitService.saveSettings).toHaveBeenCalledWith({ signatoryName: null, signatoryTitle: 'HR Manager' })
    );
  });

  it('adds an item and switches one off', async () => {
    render(<ExitSettings />);
    await waitFor(() => expect(screen.getByText('ID card returned')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: /Add item/ }));
    // The signatory form has a "Title" too; the item's field is the one named `title`.
    const title = await waitFor(() => {
      const input = document.getElementById('title');
      expect(input).toBeTruthy();
      return input;
    });
    fireEvent.change(title, { target: { value: 'Laptop returned' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save item' }));
    await waitFor(() =>
      expect(exitService.createItem).toHaveBeenCalledWith({
        title: 'Laptop returned',
        description: null,
        managerMayTick: false,
        active: true,
        sortOrder: 30,
      })
    );

    fireEvent.click(screen.getByRole('button', { name: 'Edit ID card returned' }));
    const inUse = await waitFor(() => screen.getByRole('switch', { name: 'In use' }));
    fireEvent.click(inUse);
    fireEvent.click(screen.getByRole('button', { name: 'Save item' }));
    await waitFor(() =>
      expect(exitService.updateItem).toHaveBeenCalledWith('i-1', expect.objectContaining({ active: false }))
    );
  });

  it('a failed read offers Retry; without manage the screen is refused', async () => {
    exitService.settings.mockRejectedValueOnce({ status: 500, message: 'Busy' });
    const { unmount } = render(<ExitSettings />);
    await waitFor(() => expect(screen.getByText('Could not load the exit settings')).toBeDefined());
    unmount();
    can.value = false;
    render(<ExitSettings />);
    expect(screen.getByText('Not entitled')).toBeDefined();
  });
});
