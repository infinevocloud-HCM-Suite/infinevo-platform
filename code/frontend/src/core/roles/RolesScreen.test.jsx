import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import * as shellScreens from '@shell/screens';
import { RolesScreen } from './RolesScreen.jsx';
import { rolesService } from './rolesService.js';

vi.mock('./rolesService.js', () => ({
  rolesService: {
    list: vi.fn(),
    actions: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    clone: vi.fn(),
    remove: vi.fn(),
    previewMenu: vi.fn(),
  },
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn().mockResolvedValue({}),
  errorMsg: vi.fn().mockResolvedValue({}),
}));

const ROLES = [
  {
    id: 'r-admin',
    tenantId: 't-1',
    code: 'tenant-admin',
    name: 'Tenant Administrator',
    system: true,
    protected: true,
    userCount: 1,
    archivedAt: null,
    actionCodes: ['core.role.read', 'core.role.manage'],
  },
  {
    id: 'r-hr',
    tenantId: 't-1',
    code: 'hr',
    name: 'HR',
    system: false,
    protected: false,
    userCount: 3,
    archivedAt: null,
    actionCodes: ['core.employee.read', 'payroll.salary.read'],
  },
  {
    id: 'r-aud',
    tenantId: 't-1',
    code: 'auditor',
    name: 'Auditor',
    system: false,
    protected: false,
    userCount: 0,
    archivedAt: null,
    actionCodes: ['core.audit.read'],
  },
];

const ARCHIVED_ROLE = {
  id: 'r-old',
  tenantId: 't-1',
  code: 'legacy-clerk',
  name: 'Legacy Clerk',
  system: false,
  protected: false,
  userCount: 2,
  archivedAt: '2026-10-01T00:00:00Z',
  actionCodes: ['core.audit.read'],
};

const ACTIONS = [
  { code: 'core.audit.read', name: 'Read audit', module: 'CORE', description: 'Read the audit trail' },
  { code: 'core.employee.read', name: 'Read employees', module: 'CORE', description: 'See every employee' },
  { code: 'payroll.salary.read', name: 'View salaries', module: 'PAYROLL', description: 'See employee salaries' },
  { code: 'payroll.salary.manage', name: 'Manage salaries', module: 'PAYROLL', description: 'Assign salaries' },
  { code: 'payroll.run.approve', name: 'Approve pay runs', module: 'PAYROLL', description: 'Approve pay runs' },
];

function can(actions) {
  vi.spyOn(shellScreens, 'useCan').mockImplementation((action) => actions.includes(action));
}

function renderScreen() {
  return render(
    <MemoryRouter initialEntries={['/roles']}>
      <RolesScreen />
    </MemoryRouter>,
  );
}

describe('RolesScreen & RoleBuilder (D-73, W-126.2)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    rolesService.list.mockImplementation(({ includeArchived } = {}) =>
      Promise.resolve(includeArchived ? [...ROLES, ARCHIVED_ROLE] : ROLES),
    );
    rolesService.actions.mockResolvedValue(ACTIONS);
    rolesService.previewMenu.mockResolvedValue([]);
    rolesService.create.mockResolvedValue({ id: 'r-new', name: 'Payroll processor', code: 'payroll-processor' });
    rolesService.clone.mockResolvedValue({ id: 'r-clone', name: 'HR Copy', code: 'hr-copy' });
    rolesService.update.mockResolvedValue({ id: 'r-hr', name: 'HR Updated', code: 'hr' });
    rolesService.remove.mockResolvedValue(undefined);
  });

  it('lists roles with Name, Code, Type (Protected / Configurable / Archived), Users, and Permissions', async () => {
    can(['core.role.read', 'core.role.manage']);
    renderScreen();

    expect(screen.getByRole('heading', { name: 'Roles' })).toBeDefined();

    const adminRow = (await screen.findByText('Tenant Administrator')).closest('tr');
    expect(within(adminRow).getByText('tenant-admin')).toBeDefined();
    expect(within(adminRow).getByText('Protected')).toBeDefined();
    expect(within(adminRow).getByText('1')).toBeDefined();
    expect(within(adminRow).getByText('2')).toBeDefined();
    // Protected row has Clone only — no Edit or Archive button
    expect(within(adminRow).getByRole('button', { name: /clone/i })).toBeDefined();
    expect(within(adminRow).queryByRole('button', { name: /edit/i })).toBeNull();
    expect(within(adminRow).queryByRole('button', { name: /archive/i })).toBeNull();

    const hrRow = screen.getByText('HR').closest('tr');
    expect(within(hrRow).getByText('Configurable')).toBeDefined();
    expect(within(hrRow).getByText('3')).toBeDefined();
    expect(within(hrRow).getByRole('button', { name: /clone/i })).toBeDefined();
    expect(within(hrRow).getByRole('button', { name: /edit/i })).toBeDefined();
    expect(within(hrRow).getByRole('button', { name: /archive/i })).toBeDefined();
  });

  it('hides management buttons when user lacks core.role.manage', async () => {
    can(['core.role.read']);
    renderScreen();

    const hrRow = (await screen.findByText('HR')).closest('tr');
    expect(screen.queryByRole('button', { name: /new role/i })).toBeNull();
    expect(within(hrRow).queryByRole('button', { name: /clone/i })).toBeNull();
    expect(within(hrRow).queryByRole('button', { name: /edit/i })).toBeNull();
  });

  it('toggles Show archived to fetch archived roles', async () => {
    can(['core.role.read', 'core.role.manage']);
    renderScreen();

    await screen.findByText('HR');
    fireEvent.click(screen.getByRole('switch', { name: /show archived/i }));

    await waitFor(() => expect(rolesService.list).toHaveBeenCalledWith({ includeArchived: true }));
    const oldRow = (await screen.findByText('Legacy Clerk')).closest('tr');
    expect(within(oldRow).getByText('Archived')).toBeDefined();
    expect(within(oldRow).queryByRole('button', { name: /edit/i })).toBeNull();
  });

  it('expands a role to its action codes with the catalogue description', async () => {
    can(['core.role.read']);
    renderScreen();

    const hrRow = (await screen.findByText('HR')).closest('tr');
    fireEvent.click(within(hrRow).getByRole('button', { name: /expand row/i }));

    await waitFor(() => expect(screen.getByText('core.employee.read')).toBeDefined());
    expect(screen.getByText('See every employee')).toBeDefined();
    expect(screen.getByText('payroll.salary.read')).toBeDefined();
    expect(screen.getByText('See employee salaries')).toBeDefined();
  });

  it('still lists the roles when the action catalogue cannot be read', async () => {
    can(['core.role.read']);
    rolesService.actions.mockRejectedValue(new Error('boom'));
    renderScreen();

    expect(await screen.findByText('Auditor')).toBeDefined();
  });

  it('opens RoleBuilderDrawer on New role, shows badges, dependency hints, and live menu preview', async () => {
    can(['core.role.read', 'core.role.manage']);
    rolesService.previewMenu.mockResolvedValue([{ label: 'Employees', path: '/employees' }]);
    renderScreen();

    await screen.findByText('HR');
    fireEvent.click(screen.getByRole('button', { name: /new role/i }));

    const drawer = await screen.findByRole('dialog');
    expect(within(drawer).getAllByText('Salary data').length).toBeGreaterThan(0);
    expect(within(drawer).getAllByText('Payout').length).toBeGreaterThan(0);

    // Ticking payroll.salary.manage triggers read dependency hint for payroll.salary.read
    const manageCheckbox = within(drawer).getByRole('checkbox', { name: /manage salaries/i });
    fireEvent.click(manageCheckbox);

    await waitFor(() => expect(within(drawer).getByText(/add payroll\.salary\.read/i)).toBeDefined());

    // Live menu preview receives selected actions and renders unlocked screen
    await waitFor(() => expect(rolesService.previewMenu).toHaveBeenCalledWith(['payroll.salary.manage']));
    expect(await within(drawer).findByText('Employees')).toBeDefined();

    // Auto-derives code from name
    const nameInput = within(drawer).getByPlaceholderText(/payroll processor/i);
    fireEvent.change(nameInput, { target: { value: 'Junior Payroll' } });
    const codeInput = within(drawer).getByPlaceholderText(/payroll-processor/i);
    expect(codeInput.value).toBe('junior-payroll');

    fireEvent.click(within(drawer).getByRole('button', { name: /create role/i }));
    await waitFor(() =>
      expect(rolesService.create).toHaveBeenCalledWith({
        code: 'junior-payroll',
        name: 'Junior Payroll',
        actionCodes: ['payroll.salary.manage'],
      }),
    );
  });

  it('opens Edit drawer with code disabled and submits update', async () => {
    can(['core.role.read', 'core.role.manage']);
    renderScreen();

    const hrRow = (await screen.findByText('HR')).closest('tr');
    fireEvent.click(within(hrRow).getByRole('button', { name: /edit/i }));

    const drawer = await screen.findByRole('dialog');
    const codeInput = within(drawer).getByPlaceholderText(/payroll-processor/i);
    expect(codeInput.disabled).toBe(true);
    expect(codeInput.value).toBe('hr');

    const nameInput = within(drawer).getByPlaceholderText(/payroll processor/i);
    fireEvent.change(nameInput, { target: { value: 'HR Lead' } });
    fireEvent.click(within(drawer).getByRole('button', { name: /save changes/i }));

    await waitFor(() =>
      expect(rolesService.update).toHaveBeenCalledWith('r-hr', {
        name: 'HR Lead',
        actionCodes: ['core.employee.read', 'payroll.salary.read'],
      }),
    );
  });

  it('archives/deletes a configurable role on Popconfirm confirmation', async () => {
    can(['core.role.read', 'core.role.manage']);
    renderScreen();

    const audRow = (await screen.findByText('Auditor')).closest('tr');
    fireEvent.click(within(audRow).getByRole('button', { name: /archive/i }));

    const confirmBtn = await screen.findByRole('button', { name: /confirm/i });
    fireEvent.click(confirmBtn);

    await waitFor(() => expect(rolesService.remove).toHaveBeenCalledWith('r-aud'));
  });

  it('shows Not entitled without core.role.read and asks the server nothing', () => {
    can([]);
    renderScreen();

    expect(screen.queryByRole('heading', { name: 'Roles' })).toBeNull();
    expect(rolesService.list).not.toHaveBeenCalled();
  });
});
