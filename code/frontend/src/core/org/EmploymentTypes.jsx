import { useEffect, useState, useCallback } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  Table,
  Button,
  Switch,
  Space,
  Typography,
  Card,
  Popconfirm,
  Modal,
  Tag,
  Tooltip,
  theme,
} from 'antd';
import { PlusOutlined, EditOutlined, DeleteOutlined, StarOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { employmentTypeService, natureLabel } from './employmentTypeService.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { buildReturnUrl, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

/** What an update sends: the form's four fields, never the default flag (POST /{id}/default moves it). */
const toUpdate = (record, active) => ({
  code: record.code,
  name: record.name,
  nature: record.nature,
  active,
});

/** Organisation → Employment types (W-125.1): the company's list, its nature and its one default. */
export function EmploymentTypes() {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const canManage = useCan('core.org.manage');

  const page = parsePositiveInt(searchParams.get('page'), 1);
  const focusId = searchParams.get('focus') || null;
  const setView = useCallback(
    (changes) => {
      const next = { page, focus: focusId, ...changes };
      const out = {};
      if (next.page > 1) out.page = String(next.page);
      if (next.focus) out.focus = next.focus;
      setSearchParams(out, { replace: true });
    },
    [page, focusId, setSearchParams]
  );

  const [loading, setLoading] = useState(false);
  const [types, setTypes] = useState([]);
  const [conflictModal, setConflictModal] = useState({ open: false, message: '', record: null });
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, types);

  const loadData = useCallback(async () => {
    setLoading(true);
    try {
      const data = await employmentTypeService.list(false);
      setTypes(Array.isArray(data) ? data : []);
    } catch (err) {
      await errorMsg(err);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const handleToggleActive = async (record) => {
    try {
      await employmentTypeService.update(record.id, toUpdate(record, !record.active));
      await successMsg(
        'Status Changed',
        `${record.name} is now ${!record.active ? 'active' : 'inactive'}.`
      );
      loadData();
    } catch (err) {
      await errorMsg(err);
    }
  };

  const handleMakeDefault = async (record) => {
    try {
      await employmentTypeService.makeDefault(record.id);
      await successMsg('Default Changed', `New employees now get ${record.name} unless you pick another.`);
      loadData();
    } catch (err) {
      await errorMsg(err);
    }
  };

  const closeConflict = () => setConflictModal({ open: false, message: '', record: null });

  const handleDelete = async (record) => {
    try {
      await employmentTypeService.remove(record.id);
      await successMsg('Type Deleted', `${record.name} deleted successfully.`);
      loadData();
    } catch (err) {
      if (err?.status === 409 || err?.code === 'CONFLICT') {
        setConflictModal({
          open: true,
          message: err.message || 'Cannot delete this employment type.',
          record,
        });
      } else {
        await errorMsg(err);
      }
    }
  };

  const handleDeactivateInstead = async () => {
    const record = conflictModal.record;
    if (!record) return;
    try {
      await employmentTypeService.update(record.id, toUpdate(record, false));
      closeConflict();
      await successMsg('Type Deactivated', `${record.name} has been deactivated instead of deleted.`);
      loadData();
    } catch (err) {
      await errorMsg(err);
    }
  };

  const columns = [
    {
      title: 'Code',
      dataIndex: 'code',
      key: 'code',
      width: 150,
      render: (code) => (
        <Tag
          style={{
            borderRadius: 6,
            fontWeight: 600,
            background: token.colorInfoBg,
            color: token.colorInfoText,
            borderColor: token.colorInfoBorder,
          }}
        >
          {code}
        </Tag>
      ),
    },
    {
      title: 'Name',
      dataIndex: 'name',
      key: 'name',
      render: (name, record) => (
        <Space size="small">
          <Text strong>{name}</Text>
          {record.defaultType && (
            <Tag color="gold" id={`tag-default-${record.id}`}>
              Default
            </Tag>
          )}
        </Space>
      ),
    },
    {
      title: 'Nature',
      dataIndex: 'nature',
      key: 'nature',
      width: 200,
      render: (_, record) => (
        <Tag color={record.paidBySalary === false ? 'orange' : 'blue'} id={`tag-nature-${record.id}`}>
          {natureLabel(record) || '—'}
        </Tag>
      ),
    },
    {
      title: 'Active',
      dataIndex: 'active',
      key: 'active',
      width: 100,
      render: (active, record) => (
        <Tooltip title={record.defaultType ? 'The default type cannot be made inactive.' : ''}>
          <Switch
            checked={active}
            disabled={!canManage || record.defaultType}
            onChange={() => handleToggleActive(record)}
            id={`switch-active-${record.id}`}
          />
        </Tooltip>
      ),
    },
    {
      title: 'In use',
      dataIndex: 'employeeCount',
      key: 'employeeCount',
      width: 110,
      render: (count, record) => <Text id={`text-in-use-${record.id}`}>{count ?? 0}</Text>,
    },
  ];

  if (canManage) {
    columns.push({
      title: 'Actions',
      key: 'actions',
      width: 200,
      render: (_, record) => (
        <Space size="small">
          {!record.defaultType && record.active && (
            <Button
              type="link"
              size="small"
              icon={<StarOutlined />}
              onClick={() => handleMakeDefault(record)}
              id={`btn-default-${record.id}`}
            >
              Make default
            </Button>
          )}
          <Button
            type="text"
            size="small"
            icon={<EditOutlined />}
            aria-label={`Edit ${record.name}`}
            onClick={() =>
              navigate(`/org/employment-types/${record.id}/edit`, {
                state: {
                  from: buildReturnUrl('/org/employment-types', {
                    ...(page > 1 ? { page: String(page) } : {}),
                    focus: record.id,
                  }),
                },
              })
            }
            id={`btn-edit-type-${record.id}`}
          />
          {record.defaultType ? (
            <Tooltip title="The default type cannot be deleted. Make another type the default first.">
              <Button
                type="text"
                disabled
                size="small"
                icon={<DeleteOutlined />}
                aria-label={`Delete ${record.name}`}
                id={`btn-delete-type-${record.id}`}
              />
            </Tooltip>
          ) : (
            <Popconfirm
              title="Delete Employment Type?"
              description="Are you sure you want to delete this employment type?"
              onConfirm={() => handleDelete(record)}
              okText="Yes"
              cancelText="No"
            >
              <Button
                type="text"
                danger
                size="small"
                icon={<DeleteOutlined />}
                aria-label={`Delete ${record.name}`}
                id={`btn-delete-type-${record.id}`}
              />
            </Popconfirm>
          )}
        </Space>
      ),
    });
  }

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title="Employment Types"
          subtitle="The kinds of employment your company uses. The nature decides who salary payroll pays; the default goes to every new employee unless HR picks another."
          count={`${types.length} types`}
          actions={
            canManage && (
              <Button
                type="primary"
                className="btn-spring"
                icon={<PlusOutlined />}
                onClick={() =>
                  navigate('/org/employment-types/new', {
                    state: {
                      from: buildReturnUrl('/org/employment-types', {
                        ...(page > 1 ? { page: String(page) } : {}),
                        ...(focusId ? { focus: focusId } : {}),
                      }),
                    },
                  })
                }
                id="btn-new-type"
              >
                New Type
              </Button>
            )
          }
        />

        <Table
          className="saas-table"
          dataSource={types}
          columns={columns}
          rowKey="id"
          loading={loading}
          rowClassName={(record) => rowClassName(record)}
          onRow={(record) => ({
            ref: rowRefFor(record.id),
          })}
          pagination={{
            current: page,
            pageSize: 15,
            onChange: (p) => setView({ page: p, focus: null }),
          }}
        />

        <Modal
          title="Cannot Delete Employment Type"
          open={conflictModal.open}
          onCancel={closeConflict}
          footer={[
            <Button key="cancel" className="btn-spring" onClick={closeConflict}>
              Cancel
            </Button>,
            <Button
              key="deactivate"
              type="primary"
              className="btn-spring"
              onClick={handleDeactivateInstead}
              id="btn-deactivate-instead"
            >
              Deactivate Instead
            </Button>,
          ]}
        >
          <Space direction="vertical" style={{ width: '100%', marginTop: 8 }}>
            <Text type="danger">{conflictModal.message}</Text>
            <Text>You can deactivate this type instead of deleting it.</Text>
          </Space>
        </Modal>
      </Card>
    </div>
  );
}
