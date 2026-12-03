import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Card, Popconfirm, Space, Switch, Table, Tag, Tooltip, Typography } from 'antd';
import {
  CopyOutlined,
  DeleteOutlined,
  EditOutlined,
  EyeOutlined,
  FileWordOutlined,
  PlusOutlined,
  RollbackOutlined,
  StarOutlined,
  StopOutlined,
} from '@ant-design/icons';
import { useCan, NotEntitled } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { formatDate } from '@shared/ui/format.js';
import { letterService, showFile } from './letterService.js';
import { LetterTemplateDrawer } from './LetterTemplateDrawer.jsx';

const { Text } = Typography;

/**
 * W-124.4: Settings → Letter templates. One place for every HR letter: write one in the editor or upload a Word
 * file, pick the default for each letter type, retire what is no longer used.
 */
export function LetterTemplates() {
  const canManage = useCan('core.letter_template.manage');
  const [types, setTypes] = useState([]);
  const [templates, setTemplates] = useState([]);
  const [showRetired, setShowRetired] = useState(false);
  const [loading, setLoading] = useState(false);
  const [drawer, setDrawer] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [t, list] = await Promise.all([letterService.types(), letterService.list(undefined, showRetired)]);
      setTypes(t || []);
      setTemplates(list || []);
    } catch (err) {
      errorMsg(err);
    } finally {
      setLoading(false);
    }
  }, [showRetired]);

  useEffect(() => {
    if (canManage) load();
  }, [canManage, load]);

  if (!canManage) return <NotEntitled />;

  const act = async (fn, done) => {
    try {
      await fn();
      if (done) successMsg('Done', done);
      load();
    } catch (err) {
      errorMsg(err);
    }
  };

  const sample = async (t) => {
    try {
      showFile(await letterService.sample(t.id));
    } catch (err) {
      errorMsg(err);
    }
  };

  const columns = [
    {
      title: 'Name',
      dataIndex: 'name',
      key: 'name',
      render: (name, t) => (
        <Space size={4} wrap>
          <Text strong>{name}</Text>
          {t.isDefault && <Tag color="green">Default</Tag>}
          {t.retired && <Tag>Retired</Tag>}
          {t.unknownFields?.length > 0 && (
            <Tooltip title={`Unknown fields: ${t.unknownFields.join(', ')}`}>
              <Tag color="orange">Fix fields</Tag>
            </Tooltip>
          )}
        </Space>
      ),
    },
    { title: 'Letter type', dataIndex: 'letterTypeLabel', key: 'type' },
    {
      title: 'Format',
      dataIndex: 'format',
      key: 'format',
      render: (f) => (f === 'WORD' ? 'Word (.docx)' : 'Editor (PDF)'),
    },
    {
      title: 'Signatory',
      key: 'signatory',
      render: (_, t) =>
        t.signatoryName ? `${t.signatoryName}${t.signatoryTitle ? `, ${t.signatoryTitle}` : ''}` : '—',
    },
    {
      title: 'Last used',
      dataIndex: 'lastIssuedAt',
      key: 'lastIssuedAt',
      render: (v) => (v ? formatDate(v) : '—'),
    },
    {
      title: 'Actions',
      key: 'actions',
      render: (_, t) => (
        <Space size={0} wrap>
          {!t.retired && (
            <Button
              type="link"
              size="small"
              icon={<EditOutlined />}
              aria-label={`Edit ${t.name}`}
              onClick={() => setDrawer({ template: t })}
            >
              Edit
            </Button>
          )}
          <Button type="link" size="small" icon={<EyeOutlined />} onClick={() => sample(t)}>
            Sample
          </Button>
          <Button
            type="link"
            size="small"
            icon={<CopyOutlined />}
            onClick={() => act(() => letterService.copy(t.id), `${t.name} copied.`)}
          >
            Copy
          </Button>
          {!t.retired && !t.isDefault && (
            <Button
              type="link"
              size="small"
              icon={<StarOutlined />}
              onClick={() => act(() => letterService.update(t.id, { isDefault: true }), `${t.name} is the default.`)}
            >
              Make default
            </Button>
          )}
          {t.retired ? (
            <Button
              type="link"
              size="small"
              icon={<RollbackOutlined />}
              onClick={() => act(() => letterService.restore(t.id), `${t.name} is back in use.`)}
            >
              Restore
            </Button>
          ) : t.used ? (
            <Popconfirm
              title="Retire this template?"
              description="Letters already issued keep their files. It is no longer offered."
              onConfirm={() => act(() => letterService.retire(t.id), `${t.name} retired.`)}
            >
              <Button type="link" size="small" icon={<StopOutlined />}>
                Retire
              </Button>
            </Popconfirm>
          ) : (
            <Popconfirm
              title="Delete this template?"
              onConfirm={() => act(() => letterService.remove(t.id), `${t.name} deleted.`)}
            >
              <Button type="link" size="small" danger icon={<DeleteOutlined />}>
                Delete
              </Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ];

  return (
    <div>
      <PageHeader
        title="Letter templates"
        subtitle="Write a letter here or upload one from Word. Issue it from the employee's page."
        count={templates.length}
        actions={
          <Space>
            <Button
              icon={<FileWordOutlined />}
              disabled={types.length === 0}
              onClick={() => setDrawer({ format: 'WORD' })}
            >
              Upload Word template
            </Button>
            <Button
              type="primary"
              icon={<PlusOutlined />}
              disabled={types.length === 0}
              onClick={() => setDrawer({ format: 'EDITOR' })}
            >
              New template
            </Button>
          </Space>
        }
      />
      <Card variant="borderless">
        <Space style={{ marginBottom: 12 }}>
          <Switch size="small" checked={showRetired} onChange={setShowRetired} aria-label="Show retired" />
          <Text>Show retired</Text>
        </Space>
        {!loading && templates.length === 0 && (
          <Alert
            type="info"
            showIcon
            style={{ marginBottom: 12 }}
            message="No letter templates yet"
            description="Add one with New template (a first draft is filled in for you) or Upload Word template."
          />
        )}
        <Table
          rowKey="id"
          size="middle"
          loading={loading}
          columns={columns}
          dataSource={templates}
          pagination={false}
          scroll={{ x: 'max-content' }}
        />
      </Card>
      {drawer && (
        <LetterTemplateDrawer
          open
          template={drawer.template}
          format={drawer.format}
          types={types}
          onClose={() => setDrawer(null)}
          onSaved={(saved) => {
            if (!drawer.template) setDrawer({ template: saved });
            load();
          }}
        />
      )}
    </div>
  );
}
