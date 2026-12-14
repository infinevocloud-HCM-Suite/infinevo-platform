import { useEffect, useMemo, useState } from 'react';
import PropTypes from 'prop-types';
import {
  Alert,
  Button,
  Checkbox,
  Collapse,
  Drawer,
  Empty,
  Form,
  Input,
  Select,
  Space,
  Spin,
  Tag,
  Typography,
  theme,
} from 'antd';
import { EyeOutlined } from '@ant-design/icons';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { rolesService } from './rolesService.js';
import {
  actionBadges,
  deriveRoleCode,
  groupActionsByModuleAndResource,
  suggestReadDependency,
} from './permissionGroups.js';

const { Text } = Typography;

const BADGE_COLORS = {
  'Salary data': 'gold',
  Payout: 'purple',
};

function setsEqual(a, b) {
  if (a.size !== b.size) return false;
  for (const item of a) {
    if (!b.has(item)) return false;
  }
  return true;
}

/**
 * Role Builder Drawer (W-126.2): create, clone, or edit a configurable role with grouped permissions,
 * sensitivity badges, read-dependency hints, and a live menu preview.
 */
export function RoleBuilderDrawer({ open, mode, role, roles, catalogueList, onClose, onSaved }) {
  const { token } = theme.useToken();
  const [form] = Form.useForm();
  const isEdit = mode === 'edit';
  const isClone = mode === 'clone';

  const [selectedCodes, setSelectedCodes] = useState([]);
  const [codeEdited, setCodeEdited] = useState(false);
  const [search, setSearch] = useState('');
  const [hints, setHints] = useState([]);
  const [previewItems, setPreviewItems] = useState([]);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [saving, setSaving] = useState(false);

  const allActionCodes = useMemo(
    () => new Set((catalogueList || []).map((a) => a.code)),
    [catalogueList],
  );

  useEffect(() => {
    if (!open) return;
    setSearch('');
    setHints([]);
    if (isEdit && role) {
      form.setFieldsValue({ name: role.name, code: role.code, copyFrom: undefined });
      setCodeEdited(true);
      setSelectedCodes([...(role.actionCodes || [])]);
    } else if (isClone && role) {
      const cloneName = `${role.name} Copy`;
      form.setFieldsValue({
        name: cloneName,
        code: deriveRoleCode(cloneName),
        copyFrom: role.id,
      });
      setCodeEdited(false);
      setSelectedCodes([...(role.actionCodes || [])]);
    } else {
      form.setFieldsValue({ name: '', code: '', copyFrom: undefined });
      setCodeEdited(false);
      setSelectedCodes([]);
    }
  }, [open, mode, role, isEdit, isClone, form]);

  useEffect(() => {
    if (!open) return undefined;
    let active = true;
    const timer = setTimeout(() => {
      setPreviewLoading(true);
      rolesService
        .previewMenu(selectedCodes)
        .then((items) => {
          if (active) setPreviewItems(items);
        })
        .catch(() => {
          if (active) setPreviewItems([]);
        })
        .finally(() => {
          if (active) setPreviewLoading(false);
        });
    }, 150);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [open, selectedCodes]);

  const filteredCatalogue = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return catalogueList || [];
    return (catalogueList || []).filter(
      (a) =>
        a.code?.toLowerCase().includes(q) ||
        a.name?.toLowerCase().includes(q) ||
        a.description?.toLowerCase().includes(q),
    );
  }, [catalogueList, search]);

  const grouped = useMemo(
    () => groupActionsByModuleAndResource(filteredCatalogue),
    [filteredCatalogue],
  );

  const activeHints = useMemo(() => {
    const selectedSet = new Set(selectedCodes);
    return hints.filter((h) => !selectedSet.has(h.readCode));
  }, [hints, selectedCodes]);

  const handleNameChange = (e) => {
    if (isEdit || codeEdited) return;
    form.setFieldValue('code', deriveRoleCode(e.target.value));
  };

  const handleCopyFrom = (roleId) => {
    if (!roleId) return;
    const source = (roles || []).find((r) => r.id === roleId);
    if (!source) return;
    setSelectedCodes([...(source.actionCodes || [])]);
    setHints([]);
  };

  const handleToggleAction = (actionCode, checked) => {
    setSelectedCodes((prev) => {
      const next = checked
        ? [...new Set([...prev, actionCode])]
        : prev.filter((c) => c !== actionCode);

      if (checked) {
        const suggested = suggestReadDependency(actionCode, next, allActionCodes);
        if (suggested) {
          setHints((current) =>
            current.some((h) => h.readCode === suggested)
              ? current
              : [...current, { forCode: actionCode, readCode: suggested }],
          );
        }
      }
      return next;
    });
  };

  const addSuggestedRead = (readCode) => {
    setSelectedCodes((prev) => (prev.includes(readCode) ? prev : [...prev, readCode]));
    setHints((prev) => prev.filter((h) => h.readCode !== readCode));
  };

  const dismissHint = (readCode) => {
    setHints((prev) => prev.filter((h) => h.readCode !== readCode));
  };

  const handleSave = async () => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }

    setSaving(true);
    try {
      const name = values.name.trim();
      const code = values.code?.trim() || undefined;
      let saved;

      if (isEdit && role) {
        saved = await rolesService.update(role.id, { name, actionCodes: selectedCodes });
        await successMsg('Role updated', `${saved?.name || name} has been updated.`);
      } else if (isClone && role) {
        const originalSet = new Set(role.actionCodes || []);
        const currentSet = new Set(selectedCodes);
        const unchangedActions = setsEqual(originalSet, currentSet);
        const defaultCloneCode = deriveRoleCode(name);

        if (unchangedActions && (!code || code === defaultCloneCode)) {
          saved = await rolesService.clone(role.id, { name });
        } else {
          saved = await rolesService.create({ code, name, actionCodes: selectedCodes });
        }
        await successMsg('Role cloned', `${saved?.name || name} has been created.`);
      } else {
        saved = await rolesService.create({ code, name, actionCodes: selectedCodes });
        await successMsg('Role created', `${saved?.name || name} has been created.`);
      }

      onSaved?.(saved);
      onClose?.();
    } catch (err) {
      await errorMsg(err);
    } finally {
      setSaving(false);
    }
  };

  const drawerTitle = isEdit
    ? `Edit role: ${role?.name || ''}`
    : isClone
      ? `Clone role: ${role?.name || ''}`
      : 'New role';

  return (
    <Drawer
      title={drawerTitle}
      open={open}
      onClose={onClose}
      width={720}
      destroyOnClose
      footer={
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="primary" loading={saving} onClick={handleSave}>
            {isEdit ? 'Save changes' : 'Create role'}
          </Button>
        </div>
      }
    >
      <Form form={form} layout="vertical">
        <Form.Item
          label="Role name"
          name="name"
          rules={[{ required: true, whitespace: true, message: 'Role name is required' }]}
        >
          <Input placeholder="e.g. Payroll processor" maxLength={128} onChange={handleNameChange} />
        </Form.Item>

        <Form.Item
          label="Role code"
          name="code"
          extra={isEdit ? 'Code cannot be changed after creation.' : 'Auto-generated from name; lowercase letters, digits, and hyphens.'}
        >
          <Input
            placeholder="e.g. payroll-processor"
            maxLength={64}
            disabled={isEdit}
            onChange={() => setCodeEdited(true)}
          />
        </Form.Item>

        {!isEdit && (
          <Form.Item label="Copy from" name="copyFrom">
            <Select
              allowClear
              placeholder="Start from an existing role's permissions (optional)"
              options={(roles || []).map((r) => ({
                value: r.id,
                label: `${r.name} (${r.code})`,
              }))}
              onChange={handleCopyFrom}
            />
          </Form.Item>
        )}
      </Form>

      <div style={{ marginBottom: 16 }}>
        <Space style={{ marginBottom: 8 }}>
          <EyeOutlined />
          <Text strong>Menu preview</Text>
          <Text type="secondary">({previewItems.length} screens unlocked)</Text>
        </Space>
        <div
          style={{
            padding: 12,
            borderRadius: 8,
            border: `1px solid ${token.colorBorderSecondary}`,
            background: token.colorFillAlter,
            minHeight: 48,
          }}
        >
          {previewLoading ? (
            <Spin size="small" />
          ) : previewItems.length === 0 ? (
            <Text type="secondary">No menu screens unlocked yet.</Text>
          ) : (
            <Space wrap size={[6, 6]}>
              {previewItems.map((item) => (
                <Tag key={`${item.path}-${item.label}`} color="blue">
                  {item.label} <Text type="secondary" style={{ fontSize: 11 }}>{item.path}</Text>
                </Tag>
              ))}
            </Space>
          )}
        </div>
      </div>

      {activeHints.length > 0 && (
        <Space direction="vertical" style={{ width: '100%', marginBottom: 16 }}>
          {activeHints.map((hint) => (
            <Alert
              key={hint.readCode}
              type="info"
              showIcon
              closable
              onClose={() => dismissHint(hint.readCode)}
              message={
                <span>
                  <Text code>{hint.forCode}</Text> usually pairs with{' '}
                  <Text code>{hint.readCode}</Text>.
                </span>
              }
              action={
                <Button size="small" type="link" onClick={() => addSuggestedRead(hint.readCode)}>
                  Add {hint.readCode}
                </Button>
              }
            />
          ))}
        </Space>
      )}

      <div style={{ marginBottom: 12 }}>
        <Space style={{ width: '100%', justifyContent: 'space-between', marginBottom: 8 }}>
          <Text strong>Permissions ({selectedCodes.length} selected)</Text>
          <Input.Search
            allowClear
            placeholder="Filter permissions"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            style={{ width: 240 }}
          />
        </Space>

        {grouped.length === 0 ? (
          <Empty description="No permissions match your filter" image={Empty.PRESENTED_IMAGE_SIMPLE} />
        ) : (
          <Collapse
            defaultActiveKey={grouped.map((g) => g.module)}
            items={grouped.map((modGroup) => ({
              key: modGroup.module,
              label: (
                <Space>
                  <Text strong>{modGroup.label}</Text>
                  <Tag>{modGroup.resources.reduce((sum, r) => sum + r.actions.length, 0)}</Tag>
                </Space>
              ),
              children: (
                <Space direction="vertical" style={{ width: '100%' }} size="middle">
                  {modGroup.resources.map((resGroup) => (
                    <div key={`${modGroup.module}.${resGroup.resource}`}>
                      <Text type="secondary" strong style={{ display: 'block', marginBottom: 6 }}>
                        {resGroup.label}
                      </Text>
                      <Space direction="vertical" style={{ width: '100%' }} size={6}>
                        {resGroup.actions.map((action) => {
                          const badges = actionBadges(action.code);
                          const checked = selectedCodes.includes(action.code);
                          return (
                            <div
                              key={action.code}
                              style={{
                                display: 'flex',
                                alignItems: 'flex-start',
                                justifyContent: 'space-between',
                                gap: 8,
                              }}
                            >
                              <Checkbox
                                checked={checked}
                                onChange={(e) => handleToggleAction(action.code, e.target.checked)}
                              >
                                <Space wrap size={6}>
                                  <Text strong>{action.name || action.code}</Text>
                                  <Text code style={{ fontSize: 12 }}>{action.code}</Text>
                                  {badges.map((badge) => (
                                    <Tag key={badge} color={BADGE_COLORS[badge]}>
                                      {badge}
                                    </Tag>
                                  ))}
                                </Space>
                                {action.description && (
                                  <div>
                                    <Text type="secondary" style={{ fontSize: 12 }}>
                                      {action.description}
                                    </Text>
                                  </div>
                                )}
                              </Checkbox>
                            </div>
                          );
                        })}
                      </Space>
                    </div>
                  ))}
                </Space>
              ),
            }))}
          />
        )}
      </div>
    </Drawer>
  );
}

RoleBuilderDrawer.propTypes = {
  open: PropTypes.bool.isRequired,
  mode: PropTypes.oneOf(['create', 'edit', 'clone']).isRequired,
  role: PropTypes.shape({
    id: PropTypes.string,
    code: PropTypes.string,
    name: PropTypes.string,
    actionCodes: PropTypes.arrayOf(PropTypes.string),
  }),
  roles: PropTypes.arrayOf(PropTypes.object),
  catalogueList: PropTypes.arrayOf(PropTypes.object),
  onClose: PropTypes.func.isRequired,
  onSaved: PropTypes.func,
};
