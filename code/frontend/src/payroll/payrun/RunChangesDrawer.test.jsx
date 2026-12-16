import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { RunChangesDrawer } from './RunChangesDrawer.jsx';
import { payrunService } from './payrunService.js';

vi.mock('./payrunService.js', () => ({
  payrunService: {
    comparison: vi.fn(),
  },
}));

describe('RunChangesDrawer', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('loads comparison rows and toggles between Previous compute and Last month', async () => {
    payrunService.comparison
      .mockResolvedValueOnce({
        with: 'PREVIOUS_COMPUTE',
        baseline_period: '2026-11',
        net_before: 1785701,
        net_now: 2222501,
        total_count: 1,
        rows: [
          {
            employee_number: 'P001',
            employee_name: 'Priya N',
            line_kind: 'DEDUCTION',
            line_name: 'TDS',
            before: 438720,
            now: 0,
            group_count: 1,
          },
        ],
        added: [],
        removed: [],
      })
      .mockResolvedValueOnce({
        with: 'LAST_PAID',
        baseline_period: '2026-10',
        net_before: 1700000,
        net_now: 2222501,
        total_count: 1,
        rows: [
          {
            employee_number: null,
            employee_name: '17 people',
            line_kind: 'DEDUCTION',
            line_name: 'Manual Deduction',
            before: 0,
            now: 120,
            group_count: 17,
          },
        ],
        added: [],
        removed: [],
      });

    render(<RunChangesDrawer open={true} payrunId="run-1" onClose={vi.fn()} />);

    expect(await screen.findByText('P001 · Priya N')).toBeDefined();
    expect(screen.getByText('TDS')).toBeDefined();

    fireEvent.click(screen.getByText("Last month's paid run"));

    await waitFor(() => {
      expect(payrunService.comparison).toHaveBeenCalledWith('run-1', 'LAST_PAID');
      expect(screen.getByText('17 people')).toBeDefined();
      expect(screen.getByText('Manual Deduction')).toBeDefined();
    });
  });
});
