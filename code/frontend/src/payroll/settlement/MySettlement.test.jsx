import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import * as useCanModule from '@shell/screens';
import { MySettlement } from './MySettlement.jsx';
import { settlementService } from './settlementService.js';
import { RAW_CODE, UUID, draftSettlement } from './settlementFixtures.js';

vi.mock('./settlementService.js', () => ({
  settlementService: { own: vi.fn() },
}));

const renderOwn = (props) =>
  render(
    <MemoryRouter>
      <MySettlement {...props} />
    </MemoryRouter>
  );

describe('MySettlement, the leaver’s own statement (W-90.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockImplementation((action) => action === 'payroll.settlement.read_own');
  });

  it('says there is no settlement when the server has none (its 404), never an error', async () => {
    settlementService.own.mockResolvedValue(null);
    renderOwn();

    expect(await screen.findByText('You have no final settlement.')).toBeDefined();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByRole('button', { name: /retry/i })).toBeNull();
  });

  it('renders nothing at all when asked to hide an empty statement', async () => {
    settlementService.own.mockResolvedValue(null);
    const { container } = renderOwn({ hideWhenEmpty: true });

    await waitFor(() => expect(settlementService.own).toHaveBeenCalled());
    await waitFor(() => expect(container.innerHTML).toBe(''));
  });

  it('shows the read-only statement, without internal names or edit actions', async () => {
    settlementService.own.mockResolvedValue(draftSettlement({ status: 'APPROVED', payRunId: 'run-9' }));
    const { container } = renderOwn();

    expect(await screen.findByText('Final settlement statement')).toBeDefined();
    expect(screen.getByText('Asha Rao · EMP-001')).toBeDefined();
    // The company heads the statement, as on the payslip.
    expect(screen.getByTestId('statement-company').textContent).toBe('Acme Technologies Pvt Ltd');
    expect(screen.getByText('Leave encashment')).toBeDefined();
    expect(screen.getByTestId('net-payable').textContent).toBe('Net payable₹ 2,05,000.00');

    const text = container.textContent;
    expect(text).not.toContain('Meera Nair');
    expect(text).not.toContain('Arun Shah');
    expect(text).not.toContain('Started by');
    expect(text).not.toMatch(RAW_CODE);
    expect(text).not.toMatch(UUID);
    expect(screen.queryByRole('button', { name: /^Edit/ })).toBeNull();
    expect(screen.queryByRole('button', { name: /approve|recalculate|add earning|add recovery|cancel/i })).toBeNull();
    // Not paid yet: there is no payslip to open.
    expect(screen.queryByRole('link', { name: 'View final payslip' })).toBeNull();
    expect(screen.queryByRole('link', { name: 'Open pay run' })).toBeNull();
  });

  it('links to the final payslip once the settlement is paid', async () => {
    settlementService.own.mockResolvedValue(
      draftSettlement({ status: 'PAID', payRunId: 'run-9', paidAt: '2026-12-05T10:00:00Z' })
    );
    renderOwn();

    const link = await screen.findByRole('link', { name: 'View final payslip' });
    expect(link.getAttribute('href')).toBe('/me/payslips/run-9');
    expect(screen.getByText('Paid on 5 Dec 2026.')).toBeDefined();
  });

  it('shows a real failure as an error with Retry', async () => {
    settlementService.own.mockRejectedValue({ status: 500, message: 'The server is busy' });
    renderOwn();

    expect(await screen.findByText('The server is busy')).toBeDefined();
    expect(screen.getByRole('button', { name: /retry/i })).toBeDefined();
  });

  it('without payroll.settlement.read_own nothing is read or shown', () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    const { container } = renderOwn();

    expect(container.innerHTML).toBe('');
    expect(settlementService.own).not.toHaveBeenCalled();
  });
});
