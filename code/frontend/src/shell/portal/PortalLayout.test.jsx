import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Routes, Route } from 'react-router-dom';
import { PortalLayout } from './PortalLayout.jsx';
import { portalService } from './portalService.js';
import { timesheetService } from '../../hrms/timesheet/timesheetService.js';
import { portalPanels as hrmsPortalPanels } from '../../hrms/index.js';
import { portalPanels as payrollPortalPanels } from '../../payroll/index.js';

describe('PortalLayout component (W-25 §7)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('renders exactly the panels returned from /me/panels', async () => {
    const acmePanels = [
      { code: 'profile', title: 'My Profile', displayOrder: 1, endpoint: '/api/v1/me/employee', requiredAction: 'core.employee.read_own' },
      { code: 'leave', title: 'My Leave', displayOrder: 2, endpoint: '/api/v1/me/leave-requests', requiredAction: 'core.leave.read_own' },
      { code: 'documents', title: 'My Documents', displayOrder: 3, endpoint: '/api/v1/me/documents', requiredAction: 'core.document.read_own' },
      { code: 'payslips', title: 'My Payslips', displayOrder: 4, endpoint: '/api/v1/me/payslips', requiredAction: 'payroll.payslip.read_own' },
    ];

    vi.spyOn(portalService, 'getPanels').mockResolvedValue(acmePanels);
    vi.spyOn(portalService, 'getProfile').mockResolvedValue({
      id: 'emp-1',
      employeeNumber: 'EMP001',
      firstName: 'Arun',
      lastName: 'Acme',
      status: 'ACTIVE',
    });

    render(
      <MemoryRouter initialEntries={['/me']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Employee Self-Service')).toBeDefined();
    });

    // Assert the 4 returned panels are rendered
    expect(screen.getByRole('tab', { name: /my profile/i })).toBeDefined();
    expect(screen.getByRole('tab', { name: /my leave/i })).toBeDefined();
    expect(screen.getByRole('tab', { name: /my documents/i })).toBeDefined();
    expect(screen.getByRole('tab', { name: /my payslips/i })).toBeDefined();

    // Assert timesheet is NOT rendered (Acme does not have HRMS)
    expect(screen.queryByRole('tab', { name: /my timesheet/i })).toBeNull();
  });

  it('renders empty portal state when /me/panels returns an empty list', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue([]);

    render(
      <MemoryRouter initialEntries={['/me']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('portal-empty')).toBeDefined();
    });

    expect(screen.getByText('Self-Service Portal Unavailable')).toBeDefined();
    expect(screen.queryByRole('tab')).toBeNull();
  });

  it('renders all five panels when tenant is entitled to both modules (Globex)', async () => {
    const globexPanels = [
      { code: 'profile', title: 'My Profile', displayOrder: 1, endpoint: '/api/v1/me/employee', requiredAction: 'core.employee.read_own' },
      { code: 'leave', title: 'My Leave', displayOrder: 2, endpoint: '/api/v1/me/leave-requests', requiredAction: 'core.leave.read_own' },
      { code: 'documents', title: 'My Documents', displayOrder: 3, endpoint: '/api/v1/me/documents', requiredAction: 'core.document.read_own' },
      { code: 'payslips', title: 'My Payslips', displayOrder: 4, endpoint: '/api/v1/me/payslips', requiredAction: 'payroll.payslip.read_own' },
      { code: 'timesheet', title: 'My Timesheet', displayOrder: 5, endpoint: '/api/v1/me/timesheet', requiredAction: 'hrms.timesheet.read_own' },
    ];

    vi.spyOn(portalService, 'getPanels').mockResolvedValue(globexPanels);
    vi.spyOn(portalService, 'getProfile').mockResolvedValue({
      id: 'emp-2',
      employeeNumber: 'EMP002',
      firstName: 'Ravi',
      lastName: 'Kumar',
      status: 'ACTIVE',
    });

    render(
      <MemoryRouter initialEntries={['/me']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Employee Self-Service')).toBeDefined();
    });

    expect(screen.getByRole('tab', { name: /my profile/i })).toBeDefined();
    expect(screen.getByRole('tab', { name: /my leave/i })).toBeDefined();
    expect(screen.getByRole('tab', { name: /my documents/i })).toBeDefined();
    expect(screen.getByRole('tab', { name: /my payslips/i })).toBeDefined();
    expect(screen.getByRole('tab', { name: /my timesheet/i })).toBeDefined();
  });

  it('refuses access when a direct URL requests an unheld panel', async () => {
    const acmePanels = [
      { code: 'profile', title: 'My Profile', displayOrder: 1, endpoint: '/api/v1/me/employee', requiredAction: 'core.employee.read_own' },
      { code: 'leave', title: 'My Leave', displayOrder: 2, endpoint: '/api/v1/me/leave-requests', requiredAction: 'core.leave.read_own' },
    ];

    vi.spyOn(portalService, 'getPanels').mockResolvedValue(acmePanels);

    render(
      <MemoryRouter initialEntries={['/me/timesheet']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('portal-panel-forbidden')).toBeDefined();
    });

    expect(screen.getByText('Panel Not Available')).toBeDefined();
  });

  it('mounts module-provided panel by code (e.g. taxDeclaration)', async () => {
    const panelsWithTax = [
      {
        code: 'taxDeclaration',
        title: 'Tax Declaration',
        displayOrder: 5,
        endpoint: '/api/v1/me/tax-declaration',
        requiredAction: 'payroll.tax_declaration.read_own',
      },
    ];

    vi.spyOn(portalService, 'getPanels').mockResolvedValue(panelsWithTax);

    render(
      <MemoryRouter initialEntries={['/me']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /tax declaration/i })).toBeDefined();
    });
  });
  it('mounts the hrms timesheet panel, not the placeholder (W-48.2 §7)', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue([
      { code: 'timesheet', title: 'My Timesheet', displayOrder: 5, endpoint: '/api/v1/me/timesheet', requiredAction: 'hrms.timesheet.read_own' },
    ]);
    const week = vi.spyOn(timesheetService, 'week').mockResolvedValue(null);
    vi.spyOn(timesheetService, 'myProjects').mockResolvedValue([]);

    render(
      <MemoryRouter initialEntries={['/me/timesheet']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );

    // The panel is lazy: allow the import time under a loaded test run.
    expect(await screen.findByText('Not started', {}, { timeout: 15000 })).toBeDefined();
    expect(week).toHaveBeenCalled();
    expect(screen.getByRole('link', { name: /open week/i })).toBeDefined();
    expect(screen.queryByText(/coming soon|in development/i)).toBeNull();
  }, 30000);

  it('renders Holiday Calendar tab and redirects to /holidays when clicked (D-57)', async () => {
    const acmePanels = [
      { code: 'profile', title: 'My Profile', displayOrder: 1, endpoint: '/api/v1/me/employee', requiredAction: 'core.employee.read_own' },
    ];

    vi.spyOn(portalService, 'getPanels').mockResolvedValue(acmePanels);
    vi.spyOn(portalService, 'getProfile').mockResolvedValue({
      id: 'emp-1',
      employeeNumber: 'EMP001',
      firstName: 'Arun',
      lastName: 'Acme',
      status: 'ACTIVE',
    });

    render(
      <MemoryRouter initialEntries={['/me']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
          <Route path="/holidays" element={<div data-testid="holidays-page">Organisation Holidays</div>} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Employee Self-Service')).toBeDefined();
    });

    const holidayTab = screen.getByRole('tab', { name: /holiday calendar/i });
    expect(holidayTab).toBeDefined();

    holidayTab.click();

    await waitFor(() => {
      expect(screen.getByTestId('holidays-page')).toBeDefined();
    });
  });

  it('redirects direct /me/holidays route to /holidays (D-57)', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue([
      { code: 'profile', title: 'My Profile', displayOrder: 1, endpoint: '/api/v1/me/employee', requiredAction: 'core.employee.read_own' },
    ]);

    render(
      <MemoryRouter initialEntries={['/me/holidays']}>
        <Routes>
          <Route path="/me/:panelId" element={<PortalLayout />} />
          <Route path="/holidays" element={<div data-testid="holidays-page">Organisation Holidays</div>} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('holidays-page')).toBeDefined();
    });
  });
});

describe('PortalLayout Home tab and phone picker (W-123 §8)', () => {
  const profilePanels = [
    { code: 'profile', title: 'My Profile', displayOrder: 1, endpoint: '/api/v1/me/employee', requiredAction: 'core.employee.read_own' },
  ];
  const desktopWidth = window.innerWidth;
  const setWidth = (width) => Object.defineProperty(window, 'innerWidth', { configurable: true, value: width });

  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(portalService, 'getProfile').mockResolvedValue({
      id: 'emp-1',
      employeeNumber: 'EMP001',
      firstName: 'Arun',
      lastName: 'Acme',
      status: 'ACTIVE',
    });
  });

  afterEach(() => setWidth(desktopWidth));

  function renderAt(path) {
    return render(
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );
  }

  it('opens /me on the Home tab, placed first', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue(profilePanels);
    renderAt('/me');

    const tabs = await screen.findAllByRole('tab');
    expect(tabs[0].textContent).toMatch(/home/i);
    expect(tabs[0].getAttribute('aria-selected')).toBe('true');
    expect(await screen.findByTestId('panel-home')).toBeDefined();
    expect(await screen.findByText('Hello, Arun Acme')).toBeDefined();
  });

  it('renders MyHome on /me/home and ignores a server panel coded home', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue([
      ...profilePanels,
      { code: 'home', title: 'Server Home', displayOrder: 9, endpoint: '/x', requiredAction: null },
    ]);
    renderAt('/me/home');

    expect(await screen.findByTestId('panel-home')).toBeDefined();
    expect(screen.getAllByRole('tab', { name: /home/i })).toHaveLength(1);
    expect(screen.queryByText('Server Home')).toBeNull();
  });

  it('still opens /me/profile on My Profile', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue(profilePanels);
    renderAt('/me/profile');

    const tab = await screen.findByRole('tab', { name: /my profile/i });
    expect(tab.getAttribute('aria-selected')).toBe('true');
    expect(screen.queryByTestId('panel-home')).toBeNull();
  });

  it('still refuses /me/unknown', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue(profilePanels);
    renderAt('/me/unknown');

    expect(await screen.findByTestId('portal-panel-forbidden')).toBeDefined();
    expect(screen.getByText('Panel Not Available')).toBeDefined();
  });

  it('shows no Home tab when the server returns no panels', async () => {
    vi.spyOn(portalService, 'getPanels').mockResolvedValue([]);
    renderAt('/me');

    expect(await screen.findByTestId('portal-empty')).toBeDefined();
    expect(screen.queryByTestId('panel-home')).toBeNull();
  });

  it('replaces the tab strip with one section picker below 768 px', async () => {
    setWidth(375);
    vi.spyOn(portalService, 'getPanels').mockResolvedValue(profilePanels);
    const { container } = renderAt('/me');

    expect(await screen.findByTestId('portal-layout')).toBeDefined();
    await waitFor(() => expect(container.querySelector('#portal-section-picker')).not.toBeNull());
    expect(screen.queryByRole('tab')).toBeNull();
    expect(container.querySelector('.ant-tabs')).toBeNull();
    // The picker shows the open section, and Home's content sits beneath it.
    expect(container.querySelector('.ant-select-selection-item').textContent).toMatch(/home/i);
    expect(await screen.findByTestId('panel-home')).toBeDefined();
  });

  it('keeps the tab strip at a desktop width', async () => {
    setWidth(1440);
    vi.spyOn(portalService, 'getPanels').mockResolvedValue(profilePanels);
    const { container } = renderAt('/me');

    expect(await screen.findByRole('tab', { name: /home/i })).toBeDefined();
    expect(container.querySelector('#portal-section-picker')).toBeNull();
  });
});

describe('PortalLayout panel icons (D-87)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('gives every panel the list can carry its own icon, never the fallback', async () => {
    const coreCodes = ['profile', 'leave', 'documents', 'payslips'];
    const moduleCodes = [...hrmsPortalPanels, ...payrollPortalPanels].map((p) => p.code);
    const codes = [...coreCodes, ...moduleCodes];
    expect(moduleCodes).toEqual(expect.arrayContaining(['timesheet', 'taxDeclaration', 'claims']));

    vi.spyOn(portalService, 'getPanels').mockResolvedValue(
      codes.map((code, i) => ({ code, title: `Panel ${code}`, displayOrder: i + 1, endpoint: '/x', requiredAction: null }))
    );
    vi.spyOn(portalService, 'getProfile').mockResolvedValue({
      id: 'emp-3',
      employeeNumber: 'EMP003',
      firstName: 'Icon',
      lastName: 'Check',
      status: 'ACTIVE',
    });

    render(
      <MemoryRouter initialEntries={['/me']}>
        <Routes>
          <Route path="/me" element={<PortalLayout />} />
          <Route path="/me/:panelId" element={<PortalLayout />} />
        </Routes>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Employee Self-Service')).toBeDefined();
    });

    for (const code of codes) {
      const tab = screen.getByRole('tab', { name: new RegExp(`panel ${code}`, 'i') });
      expect(tab.querySelector('.anticon'), `${code} has an icon`).not.toBeNull();
      expect(tab.querySelector('.anticon-appstore'), `${code} uses the fallback icon`).toBeNull();
    }
  });
});
