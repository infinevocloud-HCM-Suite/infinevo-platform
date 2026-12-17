import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { TenantAdminsCard } from './TenantAdminsCard.jsx';
import { tenantService } from './tenantService.js';
import { successMsg } from '@shared/ui/msgHelper.js';

vi.mock('./tenantService.js', () => ({
  tenantService: { listUsers: vi.fn(), changeAdmin: vi.fn() },
}));
vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn(),
  errorMsg: vi.fn(),
}));

const anita = {
  user_account_id: 'u-anita', email: 'anita@acme.example', first_name: 'Anita', last_name: 'Rao',
  status: 'ACTIVE', tenant_admin: true,
};
const bala = {
  user_account_id: 'u-bala', email: 'bala@acme.example', first_name: 'Bala', last_name: 'K',
  status: 'ACTIVE', tenant_admin: false,
};
const chitra = {
  user_account_id: 'u-chitra', email: 'chitra@acme.example', first_name: 'Chitra', last_name: 'M',
  status: 'DISABLED', tenant_admin: false,
};
const users = [anita, bala, chitra];

function modal() {
  return document.querySelector('.ant-modal');
}

async function openModal() {
  const btn = await screen.findByRole('button', { name: 'Change administrator' });
  await waitFor(() => expect(btn.disabled).toBe(false));
  fireEvent.click(btn);
  await waitFor(() => expect(modal()).not.toBeNull());
  return within(modal());
}

async function pickOption(combobox, title) {
  fireEvent.mouseDown(combobox);
  const options = await screen.findAllByTitle(title);
  fireEvent.click(options[options.length - 1]);
}

function save(m) {
  fireEvent.click(m.getByRole('button', { name: 'Save' }));
}

describe('TenantAdminsCard', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    document.body.querySelectorAll('.ant-modal-root').forEach((n) => n.remove());
    tenantService.listUsers.mockResolvedValue(users);
  });

  it('lists only the current tenant admins', async () => {
    render(<TenantAdminsCard tenantId="t-1" />);
    expect(await screen.findByText('anita@acme.example')).toBeDefined();
    expect(screen.getByText('Anita Rao')).toBeDefined();
    expect(screen.queryByText('bala@acme.example')).toBeNull();
    expect(tenantService.listUsers).toHaveBeenCalledWith('t-1');
  });

  it('shows a waiting admin invitation', async () => {
    render(<TenantAdminsCard tenantId="t-1" adminInvitation={{ email: 'new@acme.example', status: 'PENDING' }} />);
    expect(await screen.findByText('Admin invitation waiting for an answer: new@acme.example')).toBeDefined();
  });

  it('offers only active non-admin users and sends { user_account_id }', async () => {
    const after = [{ ...anita }, { ...bala, tenant_admin: true }, chitra];
    tenantService.changeAdmin.mockResolvedValue(after);
    const onChanged = vi.fn();
    render(<TenantAdminsCard tenantId="t-1" onChanged={onChanged} />);
    const m = await openModal();

    fireEvent.mouseDown(m.getByRole('combobox', { name: 'User' }));
    expect(screen.queryByTitle('Chitra M — chitra@acme.example')).toBeNull();
    expect(screen.queryByTitle('Anita Rao — anita@acme.example')).toBeNull();
    await pickOption(m.getByRole('combobox', { name: 'User' }), 'Bala K — bala@acme.example');
    save(m);

    await waitFor(() =>
      expect(tenantService.changeAdmin).toHaveBeenCalledWith('t-1', { user_account_id: 'u-bala' }),
    );
    await waitFor(() =>
      expect(successMsg).toHaveBeenCalledWith('Administrator changed', 'Bala K is now a tenant admin.'),
    );
    expect(onChanged).toHaveBeenCalled();
    expect(await screen.findByText('bala@acme.example')).toBeDefined();
  });

  it('with removal ticked, sends { user_account_id, remove_user_account_id }', async () => {
    tenantService.changeAdmin.mockResolvedValue([{ ...anita, tenant_admin: false }, { ...bala, tenant_admin: true }]);
    render(<TenantAdminsCard tenantId="t-1" />);
    const m = await openModal();

    await pickOption(m.getByRole('combobox', { name: 'User' }), 'Bala K — bala@acme.example');
    const tick = m.getByRole('checkbox', { name: 'Also remove tenant admin from' });
    expect(tick.checked).toBe(false);
    fireEvent.click(tick);
    save(m);

    await waitFor(() =>
      expect(tenantService.changeAdmin).toHaveBeenCalledWith('t-1', {
        user_account_id: 'u-bala',
        remove_user_account_id: 'u-anita',
      }),
    );
    await waitFor(() =>
      expect(successMsg).toHaveBeenCalledWith(
        'Administrator changed',
        'Bala K is now a tenant admin. Anita Rao is no longer one.',
      ),
    );
  });

  it('sends { email } for the new-email way, with the hint and no removal control', async () => {
    tenantService.changeAdmin.mockResolvedValue(users);
    render(<TenantAdminsCard tenantId="t-1" />);
    const m = await openModal();

    expect(m.getByRole('checkbox', { name: 'Also remove tenant admin from' })).toBeDefined();
    fireEvent.click(m.getByRole('radio', { name: 'Invite new email' }));
    expect(m.queryByRole('checkbox', { name: 'Also remove tenant admin from' })).toBeNull();
    expect(m.getByText('The current admin stays until the new one accepts the invitation.')).toBeDefined();

    fireEvent.change(m.getByRole('textbox', { name: "New admin's email" }), {
      target: { value: ' new@acme.example ' },
    });
    save(m);

    await waitFor(() =>
      expect(tenantService.changeAdmin).toHaveBeenCalledWith('t-1', { email: 'new@acme.example' }),
    );
  });

  it('shows the server message in the modal and keeps it open', async () => {
    tenantService.changeAdmin.mockRejectedValue({ status: 409, message: 'Use an existing user' });
    render(<TenantAdminsCard tenantId="t-1" />);
    const m = await openModal();

    fireEvent.click(m.getByRole('radio', { name: 'Invite new email' }));
    fireEvent.change(m.getByRole('textbox', { name: "New admin's email" }), {
      target: { value: 'bala@acme.example' },
    });
    save(m);

    expect(await m.findByText('Use an existing user')).toBeDefined();
    expect(modal()).not.toBeNull();
    expect(successMsg).not.toHaveBeenCalled();
  });
});
