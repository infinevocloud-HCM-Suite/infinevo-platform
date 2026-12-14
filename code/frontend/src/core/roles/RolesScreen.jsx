import { useCallback, useEffect, useState } from 'react';
import {
  Breadcrumb,
  Button,
  Card,
  List,
  Popconfirm,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
  theme,
} from 'antd';
import { CopyOutlined, DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons';
import { useCan, NotEntitled } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { errorMsg, successMsg } from '@shared/ui/msgHelper.js';
import { rolesService } from './rolesService.js';
import { RoleBuilderDrawer } from './RoleBuilderDrawer.jsx';

const { Text } = Typography;

function isProtectedRole(role) {
  return Boolean(role?.protected ?? role?.system);
}

/**
 * Roles (D-73, W-83.2, W-126.2): view, create, clone, edit and archive security roles.
 */
export function RolesScreen() {
  const { token } = theme.useToken();
  const canRead = useCan('core.role.read');
  const canManage = useCan('core.role.manage');

  const [roles, setRoles] = useState([]);
  const [catalogueList, setCatalogueList] = useState([]);
  const [catalogue, setCatalogue] = useState({});
  const [loading, setLoading] = useState(false);
  const [includeArchived, setIncludeArchived] = useState(false);

  const [drawer, setDrawer] = useState({ open: false, mode: 'create', role: null });

  const loadRoles = useCallback(async (showArchived) => {
    setLoading(true);
    try {
      const data = await rolesService.list({ includeArchived: showArchived });
      setRoles(Array.isArray(data) ? data : []);
    } catch (err) {
      errorMsg(err);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!canRead) return undefined;
    loadRoles(includeArchived);
    return undefined;
  }, [canRead, includeArchived, loadRoles]);

  useEffect(() => {
    if (!canRead) return undefined;
    let live = true;
    rolesService
      .actions()
      .then((data) => {
        if (!live) return;
        const list = Array.isArray(data) ? data : [];
        setCatalogueList(list);
        setCatalogue(Object.fromEntries(list.map((a) => [a.code, a])));
      })
      .catch(() => {});
    return () => {
      live = false;
    };
  }, [canRead]);

  if (!canRead) {
    return <NotEntitled />;
  }

  const handleArchive = async (role) => {
    try {
      await rolesService.remove(role.id);
      const archived = (role.userCount || 0) > 0;
      await successMsg(
        archived ? 'Role archived' : 'Role deleted',
        archived
          ? `${role.name} is archived and hidden from new assignments.`
          : `${role.name} has been deleted.`,
      );
      loadRoles(includeArchived);
    } catch (err) {
      errorMsg(err);
    }
  };

  const columns = [
    {
      title: 'Name',
      dataIndex: 'name',
      key: 'name',
      render: (name) => <Text strong style={{ color: token.colorText }}>{name}</Text>,
    },
    {
      title: 'Code',
      dataIndex: 'code',
      key: 'code',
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
      title: 'Type',
      key: 'type',
      render: (_, record) => {
        if (record.archivedAt) {
          return <Tag style={{ borderRadius: 6, fontWeight: 500 }}>Archived</Tag>;
        }
        if (isProtectedRole(record)) {
          return <Tag color="blue" style={{ borderRadius: 6, fontWeight: 500 }}>Protected</Tag>;
        }
        return <Tag color="green" style={{ borderRadius: 6, fontWeight: 500 }}>Configurable</Tag>;
      },
    },
    {
      title: 'Users',
      dataIndex: 'userCount',
      key: 'userCount',
      render: (count) => (
        <Text style={{ color: token.colorTextSecondary }}>{count ?? 0}</Text>
      ),
    },
    {
      title: 'Permissions',
      dataIndex: 'actionCodes',
      key: 'actionCodes',
      render: (codes) => (
        <Tag
          style={{
            borderRadius: 12,
            fontWeight: 600,
            background: token.colorFillSecondary,
            color: token.colorTextSecondary,
            padding: '2px 8px',
          }}
        >
          {(codes || []).length}
        </Tag>
      ),
    },
    ...(canManage
      ? [
          {
            title: 'Actions',
            key: 'actions',
            render: (_, record) => {
              const protectedRole = isProtectedRole(record);
              const archived = Boolean(record.archivedAt);
              return (
                <Space size="small">
                  <Button
                    size="small"
                    icon={<CopyOutlined />}
                    onClick={() => setDrawer({ open: true, mode: 'clone', role: record })}
                  >
                    Clone
                  </Button>
                  {!protectedRole && !archived && (
                    <>
                      <Button
                        size="small"
                        icon={<EditOutlined />}
                        onClick={() => setDrawer({ open: true, mode: 'edit', role: record })}
                      >
                        Edit
                      </Button>
                      <Popconfirm
                        title={(record.userCount || 0) > 0 ? 'Archive this role?' : 'Delete this role?'}
                        description={
                          (record.userCount || 0) > 0
                            ? `${record.userCount} user(s) still hold this role. It will be archived.`
                            : 'No users hold this role, so it will be permanently deleted.'
                        }
                        okText="Confirm"
                        onConfirm={() => handleArchive(record)}
                      >
                        <Button size="small" danger icon={<DeleteOutlined />}>
                          Archive
                        </Button>
                      </Popconfirm>
                    </>
                  )}
                </Space>
              );
            },
          },
        ]
      : []),
  ];

  const renderActions = (role) => (
    <List
      size="small"
      dataSource={role.actionCodes || []}
      locale={{ emptyText: 'This role holds no actions.' }}
      renderItem={(code) => {
        const action = catalogue[code];
        return (
          <List.Item>
            <List.Item.Meta
              title={<Text code>{code}</Text>}
              description={action ? action.description || action.name : null}
            />
          </List.Item>
        );
      }}
    />
  );

  return (
    <div className="saas-page-container fadeSlideUp">
      <Breadcrumb items={[{ title: 'Home' }, { title: 'Roles' }]} style={{ marginBottom: 16 }} />
      <PageHeader
        title="Roles"
        subtitle="Manage protected and configurable security roles and preview the screens each role unlocks."
        count={String(roles.length)}
        actions={
          <Space>
            <Space size="small">
              <Switch
                aria-label="Show archived"
                checked={includeArchived}
                onChange={(checked) => setIncludeArchived(checked)}
              />
              <Text>Show archived</Text>
            </Space>
            {canManage && (
              <Button
                type="primary"
                icon={<PlusOutlined />}
                onClick={() => setDrawer({ open: true, mode: 'create', role: null })}
              >
                New role
              </Button>
            )}
          </Space>
        }
      />
      <Card className="saas-card" variant="borderless">
        <Table
          className="saas-table"
          rowKey="id"
          columns={columns}
          dataSource={roles}
          loading={loading}
          pagination={false}
          expandable={{ expandedRowRender: renderActions }}
        />
      </Card>

      <RoleBuilderDrawer
        open={drawer.open}
        mode={drawer.mode}
        role={drawer.role}
        roles={roles}
        catalogueList={catalogueList}
        onClose={() => setDrawer({ open: false, mode: 'create', role: null })}
        onSaved={() => loadRoles(includeArchived)}
      />
    </div>
  );
}
