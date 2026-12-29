import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { RunChecksCard } from './RunChecksCard.jsx';

const mockNavigate = vi.fn();
vi.mock('react-router-dom', async () => {
  const actual = await vi.importActual('react-router-dom');
  return { ...actual, useNavigate: () => mockNavigate };
});

describe('RunChecksCard', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('shows green Nothing to check when empty', () => {
    render(
      <MemoryRouter>
        <RunChecksCard checks={[]} />
      </MemoryRouter>
    );
    expect(screen.getByText('Check before you run')).toBeDefined();
    expect(screen.getByTestId('run-checks-empty')).toBeDefined();
    expect(screen.getByText('Nothing to check')).toBeDefined();
  });

  it('renders rows with count, names, amount, and navigates on link click', () => {
    const onOpenLines = vi.fn();
    render(
      <MemoryRouter>
        <RunChecksCard
          checks={[
            {
              code: 'CLAIM_WAITING',
              when: 'BEFORE_COMPUTE',
              count: 2,
              amount: { amount: 1500 },
              items: [{ employee_number: 'E01', employee_name: 'Aman Kumar', detail: '1500.00' }],
              link: '/approvals',
            },
            {
              code: 'NEGATIVE_NET',
              when: 'AFTER_COMPUTE',
              count: 1,
              items: [{ employee_number: 'E02', employee_name: 'Riya Sharma', detail: '-200.00' }],
              link: '#lines',
            },
          ]}
          onOpenLines={onOpenLines}
        />
      </MemoryRouter>
    );

    expect(screen.getByText('Claims waiting for approval')).toBeDefined();
    expect(screen.getByText('E01 · Aman Kumar (1500.00)')).toBeDefined();
    fireEvent.click(screen.getByText('Open approvals inbox'));
    expect(mockNavigate).toHaveBeenCalledWith('/approvals');

    fireEvent.click(screen.getByText('View lines below'));
    expect(onOpenLines).toHaveBeenCalled();
  });

  it('labels the W-128.3 TDS suggestion check', () => {
    render(
      <MemoryRouter>
        <RunChecksCard
          checks={[
            {
              code: 'TDS_SUGGESTION_PENDING',
              when: 'BEFORE_COMPUTE',
              count: 1,
              items: [
                {
                  employee_number: 'P001',
                  employee_name: 'Antoday Sinha',
                  detail: 'Officer 2193600.75, suggested 2224800.00 on 2026-12-29',
                },
              ],
              link: '/employees',
            },
          ]}
          onOpenLines={vi.fn()}
        />
      </MemoryRouter>
    );

    expect(screen.getByText('TDS figure has a newer suggestion')).toBeDefined();
    expect(screen.getByText('Open employees')).toBeDefined();
  });
});
