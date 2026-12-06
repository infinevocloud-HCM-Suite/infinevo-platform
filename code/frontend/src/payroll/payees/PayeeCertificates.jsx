import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Alert, Button, Form, Input, InputNumber, Modal, Popconfirm, Select, Space, Table, Tag, Typography, message } from 'antd';
import { EditOutlined, PlusOutlined, StopOutlined } from '@ant-design/icons';
import { formatDate, formatMoney } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { formatPercent } from '../settings/TdsRatesScreen.jsx';
import { payeeService } from './payeeService.js';

const { Text } = Typography;

const isBlank = (v) => v === null || v === undefined || v === '';

/** The certificate body, from the form: trimmed, blanks as null. */
export function toCertificateRequest(values) {
  const trim = (v) => (typeof v === 'string' ? v.trim() : v);
  const body = {};
  ['certificate_number', 'kind_code', 'rate_percent', 'valid_from', 'valid_to', 'amount_limit'].forEach((k) => {
    const v = trim(values[k]);
    body[k] = isBlank(v) ? null : v;
  });
  return body;
}

function certificateState(cert) {
  if (cert.retired_at) return <Tag>Retired</Tag>;
  if (cert.in_force_today) return <Tag color="green">In force</Tag>;
  return <Tag color="default">Not in force today</Tag>;
}

/**
 * The "Certificates" tab (W-125.6 §2 row 7): lower-deduction certificates of one payee. A rate of 0 is a nil
 * certificate; overlapping periods for the same kind are refused by the server, whose message is shown.
 */
export function PayeeCertificates({ payeeId, kinds, canManage }) {
  const [form] = Form.useForm();
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [editing, setEditing] = useState(null); // {} for a new one, the row when editing
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await payeeService.certificates(payeeId);
      setRows(Array.isArray(list) ? list : []);
    } catch (err) {
      setRows([]);
      setError(readError(err, 'Could not load the certificates').message);
    } finally {
      setLoading(false);
    }
  }, [payeeId]);

  useEffect(() => {
    load();
  }, [load]);

  const open = (row) => {
    setSaveError(null);
    form.resetFields();
    if (row) {
      form.setFieldsValue({
        certificate_number: row.certificate_number,
        kind_code: row.kind_code,
        rate_percent: row.rate_percent,
        valid_from: row.valid_from,
        valid_to: row.valid_to,
        amount_limit: row.amount_limit,
      });
    }
    setEditing(row || {});
  };

  const save = async () => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    setSaving(true);
    setSaveError(null);
    try {
      const body = toCertificateRequest(values);
      if (editing?.id) {
        await payeeService.updateCertificate(payeeId, editing.id, body);
        message.success('Certificate saved');
      } else {
        await payeeService.addCertificate(payeeId, body);
        message.success('Certificate added');
      }
      setEditing(null);
      await load();
    } catch (err) {
      const { message: msg, fieldErrors } = readError(err, 'Could not save the certificate');
      const named = Object.entries(fieldErrors || {});
      if (named.length) form.setFields(named.map(([name, errors]) => ({ name, errors: [String(errors)] })));
      setSaveError(msg);
    } finally {
      setSaving(false);
    }
  };

  const retire = async (row) => {
    try {
      await payeeService.retireCertificate(payeeId, row.id);
      message.success('Certificate retired');
      await load();
    } catch (err) {
      message.error(readError(err, 'Could not retire the certificate').message);
    }
  };

  const columns = [
    { title: 'Certificate', dataIndex: 'certificate_number', key: 'number' },
    { title: 'Payment kind', dataIndex: 'kind_name', key: 'kind', render: (v, row) => v || row.kind_code },
    { title: 'Rate', dataIndex: 'rate_percent', key: 'rate', render: (v) => formatPercent(String(v ?? '')) },
    {
      title: 'Valid',
      key: 'valid',
      render: (_, row) => `${formatDate(row.valid_from)} – ${formatDate(row.valid_to)}`,
    },
    { title: 'Limit', dataIndex: 'amount_limit', key: 'limit', align: 'right', render: (v) => formatMoney(v) },
    { title: 'State', key: 'state', render: (_, row) => certificateState(row) },
    {
      title: '',
      key: 'actions',
      align: 'right',
      render: (_, row) =>
        canManage && !row.retired_at ? (
          <Space>
            {row.editable && (
              <Button size="small" icon={<EditOutlined />} onClick={() => open(row)} data-testid={`edit-cert-${row.id}`}>
                Edit
              </Button>
            )}
            <Popconfirm title="Retire this certificate?" onConfirm={() => retire(row)} okText="Retire">
              <Button size="small" icon={<StopOutlined />} data-testid={`retire-cert-${row.id}`}>
                Retire
              </Button>
            </Popconfirm>
          </Space>
        ) : null,
    },
  ];

  return (
    <>
      <Text type="secondary" style={{ display: 'block', marginBottom: 12 }}>
        A lower-deduction certificate (Form 128) sets the rate for one payment kind between two dates, up to an amount
        limit. A rate of 0 is a nil-deduction certificate.
      </Text>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
      {canManage && (
        <Button icon={<PlusOutlined />} onClick={() => open(null)} style={{ marginBottom: 12 }} data-testid="btn-add-certificate">
          Add certificate
        </Button>
      )}
      <Table
        rowKey="id"
        size="small"
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={false}
        scroll={{ x: 'max-content' }}
        locale={{ emptyText: 'No certificates' }}
      />

      <Modal
        title={editing?.id ? 'Edit certificate' : 'Add certificate'}
        open={Boolean(editing)}
        onCancel={() => setEditing(null)}
        onOk={save}
        okText="Save"
        confirmLoading={saving}
        okButtonProps={{ 'data-testid': 'btn-save-certificate' }}
        destroyOnClose
      >
        {saveError && <Alert type="error" showIcon message={saveError} style={{ marginBottom: 12 }} />}
        <Form form={form} layout="vertical" preserve={false}>
          <Form.Item
            name="certificate_number"
            label="Certificate number"
            rules={[{ required: true, whitespace: true, message: 'Enter the certificate number' }]}
          >
            <Input aria-label="Certificate number" maxLength={40} />
          </Form.Item>
          <Form.Item name="kind_code" label="Payment kind" rules={[{ required: true, message: 'Pick the payment kind' }]}>
            <Select
              aria-label="Certificate payment kind"
              options={kinds.map((k) => ({ value: k.kind_code, label: k.name }))}
            />
          </Form.Item>
          <Form.Item name="rate_percent" label="Rate (%)" rules={[{ required: true, message: 'Enter the rate (0 for nil)' }]}>
            <InputNumber aria-label="Certificate rate" min={0} max={100} step={0.01} stringMode style={{ width: '100%' }} />
          </Form.Item>
          <Space wrap>
            <Form.Item name="valid_from" label="Valid from" rules={[{ required: true, message: 'Enter the start date' }]}>
              <Input type="date" aria-label="Valid from" />
            </Form.Item>
            <Form.Item
              name="valid_to"
              label="Valid to"
              dependencies={['valid_from']}
              rules={[
                { required: true, message: 'Enter the end date' },
                ({ getFieldValue }) => ({
                  validator(_, value) {
                    const from = getFieldValue('valid_from');
                    if (!value || !from || value >= from) return Promise.resolve();
                    return Promise.reject(new Error('The end date is before the start date'));
                  },
                }),
              ]}
            >
              <Input type="date" aria-label="Valid to" />
            </Form.Item>
          </Space>
          <Form.Item name="amount_limit" label="Amount limit (₹)" rules={[{ required: true, message: 'Enter the amount limit' }]}>
            <InputNumber aria-label="Amount limit" min={0} step={1000} stringMode style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>
    </>
  );
}

PayeeCertificates.propTypes = {
  payeeId: PropTypes.string.isRequired,
  kinds: PropTypes.arrayOf(PropTypes.shape({ kind_code: PropTypes.string, name: PropTypes.string })).isRequired,
  canManage: PropTypes.bool,
};
