import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import {
  Alert, Button, Card, Checkbox, Input, Modal, Radio, Select, Space, Table, Tag, Typography,
} from 'antd';
import { successMsg } from '@shared/ui/msgHelper.js';
import { statusLabel } from '@shared/ui/format.js';
import { tenantService } from './tenantService.js';

/** The shape `TenantAdminChangeRequest` checks `email` with. */
const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

const STATUS_TAG_COLORS = { ACTIVE: 'green', INVITED: 'blue', DISABLED: 'red' };

/** "First Last", or the email when the user has no name. */
export function userName(user) {
  const name = `${user?.first_name ?? ''} ${user?.last_name ?? ''}`.trim();
  return name || user?.email || '';
}

/** "Name — email" for the existing-user select. */
function userLabel(user) {
  const name = `${user?.first_name ?? ''} ${user?.last_name ?? ''}`.trim();
  return name ? `${name} — ${user.email}` : user.email;
}

const EMPTY_DRAFT = { way: 'existing', userId: undefined, remove: false, removeId: undefined, email: '' };

/**
 * The Administrators card on a tenant's Overview (W-128 §3): the company's current tenant admins, any
 * admin invitation still waiting, and a "Change administrator" modal for platform staff.
 *
 * Two ways (W-128 §2): make an `ACTIVE` user of the company its tenant admin, optionally taking the role
 * from one current admin; or invite a new email, which leaves the current admin in place until the new one
 * accepts. Reads `GET /v1/tenants/{id}/users` and saves with `POST /v1/tenants/{id}/admins`, whose reply
 * is the users list after the change.
 */
export function TenantAdminsCard({ tenantId, adminInvitation, onChanged }) {
  const [users, setUsers] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [open, setOpen] = useState(false);
  const [draft, setDraft] = useState(EMPTY_DRAFT);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);

  const load = useCallback(async () => {
    try {
      const res = await tenantService.listUsers(tenantId);
      setUsers(Array.isArray(res) ? res : []);
      setLoadError(null);
    } catch (err) {
      setLoadError(err?.message || 'Could not load the users');
    }
  }, [tenantId]);

  useEffect(() => {
    load();
  }, [load]);

  const admins = (users || []).filter((u) => u.tenant_admin);
  const candidates = (users || []).filter((u) => u.status === 'ACTIVE' && !u.tenant_admin);
  const invitationWaiting = adminInvitation?.status === 'PENDING';

  const openModal = () => {
    setDraft(EMPTY_DRAFT);
    setSaveError(null);
    setOpen(true);
  };

  const closeModal = () => {
    if (!saving) setOpen(false);
  };

  const onRemoveTick = (checked) => {
    setDraft((d) => ({
      ...d,
      remove: checked,
      // With a single admin there is only one to choose; otherwise nothing is picked for them.
      removeId: checked && admins.length === 1 ? admins[0].user_account_id : undefined,
    }));
  };

  const emailOk = EMAIL.test(draft.email.trim());
  const canSave =
    draft.way === 'existing'
      ? !!draft.userId && (!draft.remove || !!draft.removeId)
      : emailOk;

  const onSave = async () => {
    let body;
    let done;
    if (draft.way === 'existing') {
      const added = candidates.find((u) => u.user_account_id === draft.userId);
      body = { user_account_id: draft.userId };
      done = `${userName(added)} is now a tenant admin.`;
      if (draft.remove && draft.removeId) {
        const removed = admins.find((u) => u.user_account_id === draft.removeId);
        body.remove_user_account_id = draft.removeId;
        done = `${userName(added)} is now a tenant admin. ${userName(removed)} is no longer one.`;
      }
    } else {
      const email = draft.email.trim();
      body = { email };
      done = `Invitation sent to ${email}. The current admin stays until it is accepted.`;
    }
    setSaving(true);
    setSaveError(null);
    try {
      const res = await tenantService.changeAdmin(tenantId, body);
      if (Array.isArray(res)) setUsers(res);
      else await load();
      setOpen(false);
      successMsg('Administrator changed', done);
      if (onChanged) onChanged();
    } catch (err) {
      setSaveError(err?.message || 'Could not change the administrator');
    } finally {
      setSaving(false);
    }
  };

  const columns = [
    { title: 'Name', key: 'name', render: (_, u) => userName(u) },
    { title: 'Email', dataIndex: 'email', key: 'email' },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (s) => <Tag color={STATUS_TAG_COLORS[s] || 'default'}>{statusLabel(s)}</Tag>,
    },
  ];

  return (
    <Card
      size="small"
      variant="borderless"
      title="Administrators"
      extra={
        <Button onClick={openModal} disabled={users === null}>
          Change administrator
        </Button>
      }
    >
      <Space direction="vertical" style={{ width: '100%' }}>
        {loadError && <Alert type="error" showIcon message={loadError} />}
        {invitationWaiting && (
          <Alert
            type="info"
            showIcon
            message={`Admin invitation waiting for an answer: ${adminInvitation.email}`}
          />
        )}
        <Table
          size="small"
          rowKey="user_account_id"
          columns={columns}
          dataSource={admins}
          loading={users === null && !loadError}
          pagination={false}
          locale={{ emptyText: 'No tenant admin yet' }}
        />
      </Space>

      <Modal
        title="Change administrator"
        open={open}
        onCancel={closeModal}
        onOk={onSave}
        okText="Save"
        okButtonProps={{ disabled: !canSave, loading: saving }}
        destroyOnHidden
      >
        <Space direction="vertical" style={{ width: '100%' }}>
          <Radio.Group
            value={draft.way}
            onChange={(e) => setDraft({ ...EMPTY_DRAFT, way: e.target.value })}
          >
            <Radio value="existing">Existing user</Radio>
            <Radio value="email">Invite new email</Radio>
          </Radio.Group>

          {draft.way === 'existing' && (
            <>
              <Select
                aria-label="User"
                showSearch
                optionFilterProp="label"
                placeholder="Pick an active user"
                style={{ width: '100%' }}
                value={draft.userId}
                onChange={(v) => setDraft((d) => ({ ...d, userId: v }))}
                options={candidates.map((u) => ({ value: u.user_account_id, label: userLabel(u) }))}
                notFoundContent="No active user who is not already an admin"
              />
              {admins.length > 0 && (
                <Checkbox checked={draft.remove} onChange={(e) => onRemoveTick(e.target.checked)}>
                  Also remove tenant admin from
                </Checkbox>
              )}
              {draft.remove && (
                <Select
                  aria-label="Remove tenant admin from"
                  placeholder="Pick a current admin"
                  style={{ width: '100%' }}
                  value={draft.removeId}
                  onChange={(v) => setDraft((d) => ({ ...d, removeId: v }))}
                  options={admins.map((u) => ({ value: u.user_account_id, label: userLabel(u) }))}
                />
              )}
            </>
          )}

          {draft.way === 'email' && (
            <>
              <Input
                aria-label="New admin's email"
                placeholder="name@company.example"
                value={draft.email}
                onChange={(e) => setDraft((d) => ({ ...d, email: e.target.value }))}
                status={draft.email.trim() && !emailOk ? 'error' : undefined}
              />
              <Typography.Text type="secondary">
                The current admin stays until the new one accepts the invitation.
              </Typography.Text>
            </>
          )}

          {saveError && <Alert type="error" showIcon message={saveError} />}
        </Space>
      </Modal>
    </Card>
  );
}

TenantAdminsCard.propTypes = {
  tenantId: PropTypes.string.isRequired,
  adminInvitation: PropTypes.shape({ email: PropTypes.string, status: PropTypes.string }),
  onChanged: PropTypes.func,
};
