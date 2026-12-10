import { describe, it, expect, vi } from 'vitest';
import { configure, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Routes, Route, useLocation } from 'react-router-dom';
import { WeekView } from './WeekView.jsx';
import { reviewService } from './reviewService.js';

configure({ asyncUtilTimeout: 30000 });

vi.mock('./reviewService.js', () => ({
  reviewService: { get: vi.fn() },
}));

const sampleSheet = {
  id: 'ts-1',
  employee_id: 'e-1',
  employee_name: 'Priya Sharma',
  week_start_date: '2026-10-12',
  week_end_date: '2026-10-18',
  status: 'SUBMITTED',
  projects: [
    {
      id: 'p-entry-1',
      project_id: 'p-1',
      project_name: 'Mobile App',
      status: 'SUBMITTED',
      tasks: [
        {
          id: 'te-1',
          task_id: 't-1',
          task_title: 'UI Design',
          days: [
            { date: '2026-10-12', hours: 8, description: 'Designed Figma components for onboarding' },
            { date: '2026-10-13', hours: 4, description: 'Design review with product team' },
          ],
        },
      ],
    },
  ],
};

function ReviewLocationSpy() {
  const location = useLocation();
  return <div data-testid="review-url">{`${location.pathname}${location.search}`}</div>;
}

describe('WeekView (W-48.3 §7)', () => {
  it('renders full week timesheet with project rows, daily hours and descriptions', async () => {
    reviewService.get.mockResolvedValue(sampleSheet);

    render(
      <MemoryRouter initialEntries={['/hrms/timesheet-review/ts-1']}>
        <Routes>
          <Route path="/hrms/timesheet-review/:id" element={<WeekView />} />
        </Routes>
      </MemoryRouter>
    );

    expect(await screen.findByText('Mobile App')).toBeTruthy();
    expect(reviewService.get).toHaveBeenCalledWith('ts-1');
    expect(screen.getByText('Priya Sharma')).toBeTruthy();
    expect(screen.getByText('UI Design')).toBeTruthy();
    expect(screen.getAllByText('8.00').length).toBeGreaterThan(0);
    expect(screen.getAllByText('4.00').length).toBeGreaterThan(0);
    expect(screen.getAllByText('12.00').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Designed Figma components for onboarding').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Design review with product team').length).toBeGreaterThan(0);
    expect(screen.getByText('Work descriptions (2)')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Back to review' }).getAttribute('href')).toBe('/hrms/timesheet-review');
  }, 60000);

  it('D-162: Back to review and back button return to saved filter query from router state', async () => {
    reviewService.get.mockResolvedValue(sampleSheet);
    const savedUrl = '/hrms/timesheet-review?status=APPROVED&employeeId=e-1';

    render(
      <MemoryRouter initialEntries={[{ pathname: '/hrms/timesheet-review/ts-1', state: { from: savedUrl } }]}>
        <Routes>
          <Route path="/hrms/timesheet-review" element={<ReviewLocationSpy />} />
          <Route path="/hrms/timesheet-review/:id" element={<WeekView />} />
        </Routes>
      </MemoryRouter>
    );

    const backLink = await screen.findByRole('link', { name: 'Back to review' });
    expect(backLink.getAttribute('href')).toBe(savedUrl);

    fireEvent.click(screen.getByRole('button', { name: 'Back' }));
    expect((await screen.findByTestId('review-url')).textContent).toBe(savedUrl);
  }, 60000);

  it('D-162: ignores unsafe state.from outside /hrms/timesheet-review', async () => {
    reviewService.get.mockResolvedValue(sampleSheet);

    render(
      <MemoryRouter initialEntries={[{ pathname: '/hrms/timesheet-review/ts-1', state: { from: 'https://evil.test' } }]}>
        <Routes>
          <Route path="/hrms/timesheet-review/:id" element={<WeekView />} />
        </Routes>
      </MemoryRouter>
    );

    const backLink = await screen.findByRole('link', { name: 'Back to review' });
    expect(backLink.getAttribute('href')).toBe('/hrms/timesheet-review');
  }, 60000);

  it('renders error alert when loading timesheet fails', async () => {
    reviewService.get.mockRejectedValue(new Error('Network error'));
    render(
      <MemoryRouter initialEntries={['/hrms/timesheet-review/err-id']}>
        <Routes>
          <Route path="/hrms/timesheet-review/:id" element={<WeekView />} />
        </Routes>
      </MemoryRouter>
    );
    expect(await screen.findByText('Could not load the timesheet.')).toBeTruthy();
  }, 60000);
});
