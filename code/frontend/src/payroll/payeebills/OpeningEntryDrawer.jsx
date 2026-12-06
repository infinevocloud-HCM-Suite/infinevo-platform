import { useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Alert, Button, Col, Drawer, Form, Input, InputNumber, Row, Select, Typography, message } from 'antd';
import { SaveOutlined } from '@ant-design/icons';
import { readError } from '../tax/apiError.js';
import { payeeService } from '../payees/payeeService.js';
import { payeeBillService } from './payeeBillService.js';

const { Text } = Typography;

const isBlank = (v) => v === null || v === undefined || (typeof v === 'string' && v.trim() === '');
const clean = (v) => (isBlank(v) ? null : typeof v === 'string' ? v.trim() : v);
const asText = (v) => (isBlank(v) ? null : String(v));

/** The body of `POST /payee-bills/opening`. */
export function toOpeningRequest(values) {
  return {
    payee_id: clean(values.payee_id),
    kind_code: clean(values.kind_code),
    credit_date: clean(values.credit_date),
    amount: asText(clean(values.amount)),
    tds_amount: asText(clean(values.tds_amount)) ?? '0',
    certificate_id: clean(values.certificate_id),
    description: clean(values.description),
  };
}

/**
 * Opening entry (W-125.7 §2 row 5): what was paid to a payee and the TDS deducted this tax year before the company used
 * the app. It counts toward the thresholds and a certificate's limit; the TDS is entered, not worked out, and it is not
 * reported in the quarterly return.
 */
export function OpeningEntryDrawer({ open, onClose, onSaved }) {
  const [form] = Form.useForm();
  const [payees, setPayees] = useState([]);
  const [kinds, setKinds] = useState([]);
  const [certificates, setCertificates] = useState([]);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);
  const payeeId = Form.useWatch('payee_id', form);

  useEffect(() => {
    if (!open) return undefined;
    let live = true;
    form.resetFields();
    setSaveError(null);
    payeeService.kinds().then((list) => {
      if (live) setKinds(list);
    });
    payeeService
      .list({ status: 'ACTIVE' })
      .then((list) => {
        if (live) setPayees(Array.isArray(list) ? list : []);
      })
      .catch(() => {
        if (live) setPayees([]);
      });
    return () => {
      live = false;
    };
  }, [open, form]);

  useEffect(() => {
    if (!open || !payeeId) {
      setCertificates([]);
      return undefined;
    }
    let live = true;
    payeeService
      .certificates(payeeId)
      .then((list) => {
        if (live) setCertificates(Array.isArray(list) ? list : []);
      })
      .catch(() => {
        if (live) setCertificates([]);
      });
    return () => {
      live = false;
    };
  }, [open, payeeId]);

  const onPayeeChange = (id) => {
    const p = payees.find((x) => x.id === id);
    form.setFieldsValue({ kind_code: p?.default_kind_code ?? undefined, certificate_id: undefined });
  };

  const save = async () => {
    let values;
    try {
      await form.validateFields();
      values = form.getFieldsValue(true);
    } catch {
      return;
    }
    setSaving(true);
    setSaveError(null);
    try {
      const saved = await payeeBillService.opening(toOpeningRequest(values));
      message.success('Opening entry recorded');
      onSaved?.(saved);
      onClose();
    } catch (err) {
      const { message: msg, fieldErrors } = readError(err, 'Could not record the opening entry');
      const named = Object.entries(fieldErrors || {});
      if (named.length) form.setFields(named.map(([name, errors]) => ({ name, errors: [String(errors)] })));
      setSaveError(msg);
    } finally {
      setSaving(false);
    }
  };

  return (
    <Drawer
      title="Opening entry"
      open={open}
      onClose={onClose}
      width={620}
      destroyOnClose
      extra={
        <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={save} data-testid="btn-save-opening">
          Record
        </Button>
      }
    >
      <Text type="secondary" style={{ display: 'block', marginBottom: 12 }}>
        Paid to the payee this tax year before the company used the app. It counts toward the thresholds and a
        certificate&apos;s limit. The TDS is what was deducted then; it is not reported in the quarterly return.
      </Text>
      {saveError && <Alert type="error" showIcon message={saveError} style={{ marginBottom: 12 }} />}
      <Form form={form} layout="vertical">
        <Row gutter={12}>
          <Col span={12}>
            <Form.Item name="payee_id" label="Payee" rules={[{ required: true, message: 'Choose the payee' }]}>
              <Select
                aria-label="Payee"
                showSearch
                optionFilterProp="label"
                options={payees.map((p) => ({ value: p.id, label: p.name || p.legal_name || p.id }))}
                onChange={onPayeeChange}
              />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item name="kind_code" label="Payment kind">
              <Select aria-label="Payment kind" options={kinds.map((k) => ({ value: k.kind_code, label: k.name }))} allowClear />
            </Form.Item>
          </Col>
        </Row>
        <Form.Item
          name="credit_date"
          label="Date"
          rules={[{ required: true, message: 'Give a date in the tax year' }]}
          extra="A day of the tax year the entry belongs to, for example the last payment's"
        >
          <Input type="date" aria-label="Date" />
        </Form.Item>
        <Row gutter={12}>
          <Col span={12}>
            <Form.Item
              name="amount"
              label="Amount paid or credited"
              rules={[{ required: true, message: 'Give the amount before GST' }]}
              extra="Before GST"
            >
              <InputNumber aria-label="Amount paid" min={0} step={1000} stringMode style={{ width: '100%' }} />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item name="tds_amount" label="TDS deducted" extra="0 when below the threshold">
              <InputNumber aria-label="TDS deducted" min={0} step={100} stringMode style={{ width: '100%' }} />
            </Form.Item>
          </Col>
        </Row>
        <Form.Item name="certificate_id" label="Taxed under a certificate (optional)">
          <Select
            aria-label="Certificate"
            allowClear
            disabled={!certificates.length}
            options={certificates.map((c) => ({ value: c.id, label: c.certificate_number || c.id }))}
          />
        </Form.Item>
        <Form.Item name="description" label="Description">
          <Input.TextArea aria-label="Description" rows={2} maxLength={500} />
        </Form.Item>
      </Form>
    </Drawer>
  );
}

OpeningEntryDrawer.propTypes = {
  open: PropTypes.bool.isRequired,
  onClose: PropTypes.func.isRequired,
  onSaved: PropTypes.func,
};

export default OpeningEntryDrawer;
