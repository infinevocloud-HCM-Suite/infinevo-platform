import { useCallback, useEffect, useState } from 'react';
import { Button, Card, Form, Input, InputNumber, Modal, Space, Switch, Table, Tag, Typography, theme } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { NotEntitled, useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY } from '@shared/ui/format.js';
import { errorMsg, successMsg } from '@shared/ui/msgHelper.js';
import { exitService } from './exitService.js';

const { Text } = Typography;

/**
 * Exit settings (W-103.2 §4, §8): the company's clearance checklist and the letters' signatory. An item in use is
 * switched off, never deleted; a change does not touch exits already confirmed.
 */
export function ExitSettings() {
  const { token } = theme.useToken();
  const canManage = useCan('hrms.exit.manage');
  const [signatory] = Form.useForm();
  const [itemForm] = Form.useForm();

  const [items, setItems] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [saving, setSaving] = useState(false);
  const [editing, setEditing] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [setting, list] = await Promise.all([exitService.settings(), exitService.items()]);
      signatory.setFieldsValue({
        signatoryName: setting?.signatoryName || '',
        signatoryTitle: setting?.signatoryTitle || 'HR',
      });
      setItems(list);
    } catch (err) {
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, [signatory]);

  useEffect(() => {
    if (canManage) load();
  }, [canManage, load]);

  if (!canManage) return <NotEntitled />;

  const saveSignatory = async () => {
    let values;
    try {
      values = await signatory.validateFields();
    } catch {
      return;
    }
    setSaving(true);
    try {
      await exitService.saveSettings({
        signatoryName: values.signatoryName?.trim() || null,
        signatoryTitle: values.signatoryTitle?.trim() || null,
      });
      successMsg('Signatory saved');
    } catch (err) {
      errorMsg(err);
    } finally {
      setSaving(false);
    }
  };

  const openItem = (item) => {
    itemForm.resetFields();
    itemForm.setFieldsValue(
      item
        ? { ...item }
        : { title: '', description: '', managerMayTick: false, active: true, sortOrder: (items.length + 1) * 10 }
    );
    setEditing(item || {});
  };

  const saveItem = async () => {
    let values;
    try {
      values = await itemForm.validateFields();
    } catch {
      return;
    }
    setSaving(true);
    try {
      const body = {
        title: values.title?.trim(),
        description: values.description?.trim() || null,
        managerMayTick: Boolean(values.managerMayTick),
        active: Boolean(values.active),
        sortOrder: values.sortOrder ?? 0,
      };
      if (editing?.id) await exitService.updateItem(editing.id, body);
      else await exitService.createItem(body);
      setEditing(null);
      setItems(await exitService.items());
    } catch (err) {
      errorMsg(err);
    } finally {
      setSaving(false);
    }
  };

  const columns = [
    { title: 'Order', dataIndex: 'sortOrder', key: 'sortOrder', width: 80 },
    {
      title: 'Item',
      key: 'title',
      render: (_, item) => (
        <Space direction="vertical" size={0}>
          <Text strong>{item.title}</Text>
          {item.description && <Text type="secondary">{item.description}</Text>}
        </Space>
      ),
    },
    {
      title: 'Manager may tick',
      dataIndex: 'managerMayTick',
      key: 'managerMayTick',
      render: (v) => (v ? 'Yes' : 'No'),
    },
    {
      title: 'In use',
      dataIndex: 'active',
      key: 'active',
      render: (v) => (v ? <Tag color="success">On</Tag> : <Tag>Off</Tag>),
    },
    {
      title: 'Actions',
      key: 'edit',
      width: 90,
      render: (_, item) => (
        <Button size="small" onClick={() => openItem(item)} aria-label={`Edit ${item.title}`}>
          Edit
        </Button>
      ),
    },
  ];

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG }}>
      <PageHeader
        title="Exit settings"
        subtitle="The clearance checklist every exit starts with, and who signs the experience and relieving letters."
      />
      {error ? (
        <LoadError title="Could not load the exit settings" error={error} onRetry={load} />
      ) : (
        <Space direction="vertical" size={token.margin} style={{ width: '100%' }}>
          <Card variant="borderless" title="Letters' signatory">
            <Form form={signatory} layout="vertical" style={{ maxWidth: 480 }}>
              <Form.Item
                name="signatoryName"
                label="Name"
                extra="Leave empty to print no name line."
                rules={[{ max: 100, message: 'At most 100 characters' }]}
              >
                <Input placeholder="Name of the person who signs" />
              </Form.Item>
              <Form.Item name="signatoryTitle" label="Title" rules={[{ max: 100, message: 'At most 100 characters' }]}>
                <Input placeholder="HR" />
              </Form.Item>
              <Button type="primary" onClick={saveSignatory} loading={saving}>
                Save signatory
              </Button>
            </Form>
          </Card>
          <Card
            variant="borderless"
            title="Clearance checklist"
            extra={
              <Button icon={<PlusOutlined />} onClick={() => openItem(null)}>
                Add item
              </Button>
            }
          >
            <Table
              rowKey="id"
              loading={loading}
              columns={columns}
              dataSource={items}
              pagination={false}
              locale={{ emptyText: EMPTY }}
              scroll={{ x: 'max-content' }}
            />
          </Card>
        </Space>
      )}

      <Modal
        open={editing !== null}
        title={editing?.id ? 'Edit checklist item' : 'Add checklist item'}
        okText="Save item"
        cancelText="Back"
        onOk={saveItem}
        onCancel={() => setEditing(null)}
        confirmLoading={saving}
        forceRender
      >
        <Form form={itemForm} layout="vertical">
          <Form.Item
            name="title"
            label="Title"
            rules={[
              { required: true, whitespace: true, message: 'Enter a title' },
              { max: 120, message: 'At most 120 characters' },
            ]}
          >
            <Input />
          </Form.Item>
          <Form.Item name="description" label="Description" rules={[{ max: 500, message: 'At most 500 characters' }]}>
            <Input.TextArea rows={2} />
          </Form.Item>
          <Form.Item name="managerMayTick" label="The manager may tick this" valuePropName="checked">
            <Switch />
          </Form.Item>
          <Form.Item name="active" label="In use" valuePropName="checked" extra="Switch off to stop new exits getting it.">
            <Switch />
          </Form.Item>
          <Form.Item name="sortOrder" label="Order">
            <InputNumber min={0} max={10000} precision={0} style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  );
}

export default ExitSettings;
