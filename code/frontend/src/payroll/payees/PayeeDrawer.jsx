import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import {
  Alert,
  Button,
  Checkbox,
  Col,
  Descriptions,
  Drawer,
  Form,
  Input,
  InputNumber,
  Modal,
  Radio,
  Row,
  Select,
  Space,
  Spin,
  Tabs,
  Tag,
  Typography,
  message,
} from 'antd';
import { LockOutlined, SaveOutlined, UndoOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { compareDecimal, formatPercent } from '../settings/TdsRatesScreen.jsx';
import { EmployeeSelect } from '../claims/EmployeeSelect.jsx';
import { payeeService } from './payeeService.js';
import { PayeeCertificates } from './PayeeCertificates.jsx';
import { PanStatusTag } from './PanStatusTag.jsx';
import {
  ACCOUNT_TYPE_OPTIONS,
  CONSTITUTION_OPTIONS,
  FEE_BASIS_OPTIONS,
  MANAGE_ACTION,
  PAN_PATTERN,
  PAYMENT_MODE_OPTIONS,
  TRANSFER_TYPE_OPTIONS,
  TYPE_OPTIONS,
  contractorKindFor,
  todayIso,
  upper,
} from './payeeLabels.js';

const { Text } = Typography;

const isBlank = (v) => v === null || v === undefined || (typeof v === 'string' && v.trim() === '');
const clean = (v) => (isBlank(v) ? null : typeof v === 'string' ? v.trim() : v);

const OUTSIDE_FIELDS = [
  'legal_name',
  'constitution',
  'gstin',
  'email',
  'phone',
  'address',
  'payment_mode',
  'account_holder_name',
  'bank_name',
  'bank_account_type',
  'transfer_type',
];

/**
 * The request body (W-125.6 §4). A linked payee sends only the person, kind, own rate, fee and the "not linked with
 * Aadhaar" tick: its name, PAN and bank are the employee's. An outside payee on an update with the account number
 * box left empty sends `null`, which keeps the saved number (it is only ever shown masked).
 */
export function toPayeeRequest(values, { type }) {
  const ownRate = clean(values.own_rate_percent);
  const feeBasis = clean(values.fee_basis);
  const body = {
    payee_type: type,
    pan_inoperative: Boolean(values.pan_inoperative),
    default_kind_code: clean(values.default_kind_code),
    own_rate_percent: ownRate,
    own_rate_reason: ownRate === null ? null : clean(values.own_rate_reason),
    fee_basis: feeBasis,
    fee_rate: feeBasis === null ? null : clean(values.fee_rate),
  };
  if (type === 'LINKED') {
    body.employee_id = clean(values.employee_id);
    body.constitution = 'INDIVIDUAL';
    return body;
  }
  OUTSIDE_FIELDS.forEach((f) => {
    body[f] = clean(values[f]);
  });
  body.pan = clean(values.pan)?.toUpperCase() ?? null;
  body.ifsc_code = clean(values.ifsc_code)?.toUpperCase() ?? null;
  const account = clean(values.bank_account_number);
  body.bank_account_number = account === null ? null : account.replace(/\s/g, '').toUpperCase();
  return body;
}

/** The form's starting values for a saved payee. Bank fields come from `bank` (the account number never does). */
export function toFormValues(payee) {
  const bank = payee?.bank || {};
  return {
    payee_type: payee.payee_type,
    employee_id: payee.employee_id ?? undefined,
    legal_name: payee.legal_name ?? undefined,
    constitution: payee.constitution ?? 'INDIVIDUAL',
    pan: payee.payee_type === 'OUTSIDE' ? payee.pan ?? undefined : undefined,
    pan_inoperative: Boolean(payee.pan_inoperative),
    gstin: payee.gstin ?? undefined,
    email: payee.email ?? undefined,
    phone: payee.phone ?? undefined,
    address: payee.address ?? undefined,
    default_kind_code: payee.default_kind_code ?? undefined,
    own_rate_percent: payee.own_rate_percent ?? null,
    own_rate_reason: payee.own_rate_reason ?? undefined,
    fee_basis: payee.fee_basis ?? undefined,
    fee_rate: payee.fee_rate ?? null,
    payment_mode: payee.payee_type === 'OUTSIDE' ? bank.payment_mode ?? undefined : undefined,
    account_holder_name: payee.payee_type === 'OUTSIDE' ? bank.account_holder_name ?? undefined : undefined,
    bank_name: payee.payee_type === 'OUTSIDE' ? bank.bank_name ?? undefined : undefined,
    ifsc_code: payee.payee_type === 'OUTSIDE' ? bank.ifsc_code ?? undefined : undefined,
    bank_account_number: undefined,
    bank_account_type: payee.payee_type === 'OUTSIDE' ? bank.bank_account_type ?? undefined : undefined,
    transfer_type: payee.payee_type === 'OUTSIDE' ? bank.transfer_type ?? undefined : undefined,
  };
}

/** The suggested rate of the chosen kind: the saved payee's when the kind is unchanged, else the rates list's. */
export function suggestedRateFor(kindCode, payee, kinds) {
  if (!kindCode) return null;
  if (payee && payee.default_kind_code === kindCode && !isBlank(payee.suggested_rate_percent)) {
    return payee.suggested_rate_percent;
  }
  const kind = (kinds || []).find((k) => k.kind_code === kindCode);
  return kind && !isBlank(kind.suggested_rate_percent) ? kind.suggested_rate_percent : null;
}

/** True when an own rate is set and is below the suggestion (W-125.6 §2 row 4): a reason is then required. */
export function ownRateNeedsReason(ownRate, suggested) {
  if (isBlank(ownRate) || isBlank(suggested)) return false;
  return compareDecimal(String(ownRate), String(suggested)) === -1;
}

/** The linked person's bank, read from the employee record; masked except the last four characters. */
function EmployeeBank({ payee }) {
  if (!payee) {
    return (
      <Alert
        type="info"
        showIcon
        message="From the employee record"
        description="A linked person is paid into the bank account on their employee record. It shows here once the payee is saved."
      />
    );
  }
  const bank = payee.bank || {};
  return (
    <>
      <Alert type="info" showIcon message="From the employee record" style={{ marginBottom: 12 }} />
      <Descriptions column={1} size="small" bordered data-testid="employee-bank">
        <Descriptions.Item label="Payment mode">{bank.payment_mode || EMPTY}</Descriptions.Item>
        <Descriptions.Item label="Account holder">{bank.account_holder_name || EMPTY}</Descriptions.Item>
        <Descriptions.Item label="Bank">{bank.bank_name || EMPTY}</Descriptions.Item>
        <Descriptions.Item label="IFSC">{bank.ifsc_code || EMPTY}</Descriptions.Item>
        <Descriptions.Item label="Account number">{bank.bank_account_number_masked || EMPTY}</Descriptions.Item>
        <Descriptions.Item label="Account type">{bank.bank_account_type || EMPTY}</Descriptions.Item>
        <Descriptions.Item label="Transfer type">{bank.transfer_type || EMPTY}</Descriptions.Item>
      </Descriptions>
    </>
  );
}

EmployeeBank.propTypes = { payee: PropTypes.object };

/**
 * One payee (W-125.6 §5): tabs Details, Bank and Certificates; Close and Reopen. `payeeId` null opens a new payee.
 * Write controls only with `payroll.payee.manage`.
 */
export function PayeeDrawer({ open, payeeId, onClose, onSaved }) {
  const canManage = useCan(MANAGE_ACTION);
  const [form] = Form.useForm();

  const [payee, setPayee] = useState(null);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState(null);
  const [kinds, setKinds] = useState([]);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);
  const [forceReason, setForceReason] = useState(false);
  const [tab, setTab] = useState('details');
  const [closing, setClosing] = useState(false);
  const [closedOn, setClosedOn] = useState(todayIso());
  const [busy, setBusy] = useState(false);

  const editing = Boolean(payee?.id);
  const type = Form.useWatch('payee_type', form) || payee?.payee_type || 'OUTSIDE';
  const kindCode = Form.useWatch('default_kind_code', form);
  const ownRate = Form.useWatch('own_rate_percent', form);
  const constitution = Form.useWatch('constitution', form);
  const feeBasis = Form.useWatch('fee_basis', form);

  const suggested = suggestedRateFor(kindCode, payee, kinds);
  const needsReason = ownRateNeedsReason(ownRate, suggested) || (forceReason && !isBlank(ownRate));

  useEffect(() => {
    if (!open) return undefined;
    let live = true;
    payeeService.kinds().then((list) => {
      if (live) setKinds(list);
    });
    return () => {
      live = false;
    };
  }, [open]);

  const load = useCallback(async () => {
    setSaveError(null);
    setLoadError(null);
    setForceReason(false);
    setTab('details');
    form.resetFields();
    if (!payeeId) {
      setPayee(null);
      form.setFieldsValue({ payee_type: 'OUTSIDE', constitution: 'INDIVIDUAL', pan_inoperative: false });
      return;
    }
    setLoading(true);
    try {
      const found = await payeeService.get(payeeId);
      setPayee(found);
      form.setFieldsValue(toFormValues(found));
    } catch (err) {
      setPayee(null);
      setLoadError(readError(err, 'Could not load the payee').message);
    } finally {
      setLoading(false);
    }
  }, [payeeId, form]);

  useEffect(() => {
    if (open) load();
  }, [open, load]);

  const shown = (saved) => {
    setPayee(saved);
    form.setFieldsValue(toFormValues(saved));
    onSaved?.(saved);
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
      const body = toPayeeRequest(values, { type });
      const saved = editing ? await payeeService.update(payee.id, body) : await payeeService.create(body);
      message.success(editing ? 'Payee saved' : 'Payee added');
      setForceReason(false);
      shown(saved);
    } catch (err) {
      const { message: msg, fieldErrors } = readError(err, 'Could not save the payee');
      const named = Object.entries(fieldErrors || {});
      if (named.some(([name]) => name === 'own_rate_reason')) setForceReason(true);
      if (named.length) form.setFields(named.map(([name, errors]) => ({ name, errors: [String(errors)] })));
      setSaveError(msg);
    } finally {
      setSaving(false);
    }
  };

  const confirmClose = async () => {
    setBusy(true);
    try {
      const saved = await payeeService.close(payee.id, closedOn);
      message.success('Payee closed');
      setClosing(false);
      shown(saved);
    } catch (err) {
      message.error(readError(err, 'Could not close the payee').message);
    } finally {
      setBusy(false);
    }
  };

  const reopen = async () => {
    setBusy(true);
    try {
      const saved = await payeeService.reopen(payee.id);
      message.success('Payee reopened');
      shown(saved);
    } catch (err) {
      message.error(readError(err, 'Could not reopen the payee').message);
    } finally {
      setBusy(false);
    }
  };

  const onConstitution = (value) => {
    const kind = form.getFieldValue('default_kind_code');
    if (kind === 'CONTRACTOR_INDIVIDUAL' || kind === 'CONTRACTOR_OTHER') {
      form.setFieldsValue({ default_kind_code: contractorKindFor(value) });
    }
  };

  const kindOptions = kinds.map((k) => ({ value: k.kind_code, label: k.name }));
  const warnings = Array.isArray(payee?.warnings) ? payee.warnings : [];

  const details = (
    <>
      <Form.Item name="payee_type" label="Payee type">
        <Radio.Group options={TYPE_OPTIONS} optionType="button" disabled={editing} aria-label="Payee type" />
      </Form.Item>

      {type === 'LINKED' ? (
        <>
          {editing ? (
            <Form.Item label="Person">
              <Text data-testid="linked-person">
                {[payee.employee_number, payee.name].filter(Boolean).join(' — ') || EMPTY}
              </Text>
            </Form.Item>
          ) : (
            <Form.Item
              name="employee_id"
              label="Person"
              extra="A person whose employment type is a non-employee (consultant) or a non-executive director. Name, PAN and bank come from their employee record."
              rules={[{ required: true, message: 'Pick the person' }]}
            >
              <EmployeeSelect ariaLabel="Person" placeholder="Search a person" employmentNature="NON_EMPLOYEE" />
            </Form.Item>
          )}
          {editing && (
            <Descriptions column={1} size="small" style={{ marginBottom: 16 }}>
              <Descriptions.Item label="PAN (from the employee record)">
                <Space>
                  <span data-testid="linked-pan">{payee.pan || EMPTY}</span>
                  <PanStatusTag status={payee.pan_status} />
                </Space>
              </Descriptions.Item>
            </Descriptions>
          )}
        </>
      ) : (
        <Row gutter={16}>
          <Col xs={24} md={16}>
            <Form.Item
              name="legal_name"
              label="Legal name"
              rules={[{ required: true, whitespace: true, message: 'Enter the legal name' }]}
            >
              <Input aria-label="Legal name" maxLength={200} />
            </Form.Item>
          </Col>
          <Col xs={24} md={8}>
            <Form.Item name="constitution" label="Constitution" rules={[{ required: true, message: 'Pick one' }]}>
              <Select aria-label="Constitution" options={CONSTITUTION_OPTIONS} onChange={onConstitution} />
            </Form.Item>
          </Col>
          <Col xs={24} md={12}>
            <Form.Item
              name="pan"
              label="PAN"
              getValueFromEvent={upper}
              rules={[{ pattern: PAN_PATTERN, message: 'PAN looks like ABCDE1234F' }]}
              extra={editing ? <PanStatusTag status={payee.pan_status} /> : 'Without a PAN the no-PAN rate applies.'}
            >
              <Input aria-label="PAN" maxLength={10} />
            </Form.Item>
          </Col>
          <Col xs={24} md={12}>
            <Form.Item name="gstin" label="GSTIN" getValueFromEvent={upper}>
              <Input aria-label="GSTIN" maxLength={15} />
            </Form.Item>
          </Col>
          <Col xs={24} md={12}>
            <Form.Item name="email" label="Email" rules={[{ type: 'email', message: 'Enter a valid email' }]}>
              <Input aria-label="Email" maxLength={150} />
            </Form.Item>
          </Col>
          <Col xs={24} md={12}>
            <Form.Item name="phone" label="Phone">
              <Input aria-label="Phone" maxLength={20} />
            </Form.Item>
          </Col>
          <Col xs={24}>
            <Form.Item name="address" label="Address">
              <Input.TextArea aria-label="Address" rows={2} maxLength={500} />
            </Form.Item>
          </Col>
        </Row>
      )}

      <Form.Item name="pan_inoperative" valuePropName="checked">
        <Checkbox aria-label="PAN not linked with Aadhaar">PAN not linked with Aadhaar</Checkbox>
      </Form.Item>

      <Row gutter={16}>
        <Col xs={24} md={12}>
          <Form.Item
            name="default_kind_code"
            label="Payment kind"
            rules={[{ required: true, message: 'Pick the payment kind' }]}
          >
            <Select aria-label="Payment kind" options={kindOptions} />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item
            name="own_rate_percent"
            label="Own TDS rate (%)"
            extra={
              !isBlank(suggested)
                ? `Suggested ${formatPercent(String(suggested))}${
                    editing && payee.company_rate_percent != null && kindCode === payee.default_kind_code
                      ? `, company ${formatPercent(String(payee.company_rate_percent))}`
                      : ''
                  }. Leave empty to use the company rate.`
                : 'Optional. Leave empty to use the company rate.'
            }
          >
            <InputNumber aria-label="Own TDS rate" min={0} max={100} step={0.01} stringMode style={{ width: '100%' }} />
          </Form.Item>
        </Col>
      </Row>

      {needsReason && (
        <>
          <Alert
            type="warning"
            showIcon
            data-testid="own-rate-warning"
            style={{ marginBottom: 12 }}
            message={
              isBlank(suggested)
                ? 'The own rate is below the suggested rate'
                : `The own rate ${formatPercent(String(ownRate))} is below the suggested ${formatPercent(String(suggested))}`
            }
          />
          <Form.Item
            name="own_rate_reason"
            label="Reason for the lower rate"
            rules={[{ required: true, whitespace: true, message: 'Give the reason for the lower rate' }]}
          >
            <Input.TextArea aria-label="Reason for the lower rate" rows={2} maxLength={500} />
          </Form.Item>
        </>
      )}

      <Row gutter={16}>
        <Col xs={24} md={12}>
          <Form.Item name="fee_basis" label="Fee basis">
            <Select aria-label="Fee basis" allowClear options={FEE_BASIS_OPTIONS} />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item
            name="fee_rate"
            label="Fee (₹)"
            rules={[{ required: !isBlank(feeBasis), message: 'Enter the fee for this basis' }]}
          >
            <InputNumber aria-label="Fee" min={0} step={100} stringMode disabled={isBlank(feeBasis)} style={{ width: '100%' }} />
          </Form.Item>
        </Col>
      </Row>
      {type === 'OUTSIDE' && constitution && (
        <Text type="secondary" style={{ fontSize: 12 }}>
          A contractor payment for this constitution is &quot;
          {(kinds.find((k) => k.kind_code === contractorKindFor(constitution)) || {}).name || contractorKindFor(constitution)}
          &quot;.
        </Text>
      )}
    </>
  );

  const bankTab =
    type === 'LINKED' ? (
      <EmployeeBank payee={editing ? payee : null} />
    ) : (
      <Row gutter={16}>
        <Col xs={24} md={12}>
          <Form.Item name="payment_mode" label="Payment mode">
            <Select aria-label="Payment mode" allowClear options={PAYMENT_MODE_OPTIONS} />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item name="account_holder_name" label="Account holder">
            <Input aria-label="Account holder" maxLength={100} />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item name="bank_name" label="Bank">
            <Input aria-label="Bank" maxLength={128} />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item
            name="ifsc_code"
            label="IFSC"
            getValueFromEvent={upper}
            rules={[{ pattern: /^[A-Z]{4}0[A-Z0-9]{6}$/, message: 'IFSC looks like SBIN0001234' }]}
          >
            <Input aria-label="IFSC" maxLength={11} />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item
            name="bank_account_number"
            label="Account number"
            extra={
              editing && payee.bank?.bank_account_number_masked
                ? `Saved: ${payee.bank.bank_account_number_masked}. Leave empty to keep it.`
                : undefined
            }
          >
            <Input
              aria-label="Account number"
              maxLength={64}
              autoComplete="off"
              placeholder={editing ? payee.bank?.bank_account_number_masked || '' : ''}
            />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item name="bank_account_type" label="Account type">
            <Select aria-label="Account type" allowClear options={ACCOUNT_TYPE_OPTIONS} />
          </Form.Item>
        </Col>
        <Col xs={24} md={12}>
          <Form.Item name="transfer_type" label="Transfer type">
            <Select aria-label="Transfer type" allowClear options={TRANSFER_TYPE_OPTIONS} />
          </Form.Item>
        </Col>
      </Row>
    );

  const items = [
    { key: 'details', label: 'Details', forceRender: true, children: details },
    { key: 'bank', label: 'Bank', forceRender: true, children: bankTab },
    {
      key: 'certificates',
      label: 'Certificates',
      children: editing ? (
        <PayeeCertificates payeeId={payee.id} kinds={kinds} canManage={canManage} />
      ) : (
        <Text type="secondary">Save the payee first, then add its certificates.</Text>
      ),
    },
  ];

  const title = editing ? payee.name || payee.legal_name || 'Payee' : 'New payee';
  const closed = payee?.status === 'CLOSED';

  return (
    <Drawer
      title={
        <Space wrap>
          <span>{title}</span>
          {editing && <PanStatusTag status={payee.pan_status} />}
          {closed && <Tag data-testid="closed-tag">Closed {payee.closed_on ? `from ${formatDate(payee.closed_on)}` : ''}</Tag>}
        </Space>
      }
      open={open}
      onClose={onClose}
      width={720}
      destroyOnClose
      extra={
        canManage && !loadError ? (
          <Space>
            {editing && !closed && (
              <Button
                icon={<LockOutlined />}
                onClick={() => {
                  setClosedOn(todayIso());
                  setClosing(true);
                }}
                data-testid="btn-close-payee"
              >
                Close
              </Button>
            )}
            {editing && closed && (
              <Button icon={<UndoOutlined />} onClick={reopen} loading={busy} data-testid="btn-reopen-payee">
                Reopen
              </Button>
            )}
            <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={save} data-testid="btn-save-payee">
              Save
            </Button>
          </Space>
        ) : null
      }
    >
      {loading ? (
        <Spin />
      ) : loadError ? (
        <Alert type="error" showIcon message={loadError} />
      ) : (
        <>
          {saveError && <Alert type="error" showIcon message={saveError} style={{ marginBottom: 12 }} />}
          {warnings.length > 0 && (
            <Alert
              type="warning"
              showIcon
              data-testid="payee-warnings"
              style={{ marginBottom: 12 }}
              message={
                warnings.length === 1 ? (
                  warnings[0]
                ) : (
                  <ul style={{ margin: 0, paddingLeft: 18 }}>
                    {warnings.map((w) => (
                      <li key={w}>{w}</li>
                    ))}
                  </ul>
                )
              }
            />
          )}
          <Form form={form} layout="vertical" disabled={!canManage}>
            <Tabs activeKey={tab} onChange={setTab} items={items} />
          </Form>
        </>
      )}

      <Modal
        title="Close payee"
        open={closing}
        onCancel={() => setClosing(false)}
        onOk={confirmClose}
        okText="Close payee"
        confirmLoading={busy}
        okButtonProps={{ disabled: !closedOn, 'data-testid': 'btn-confirm-close' }}
      >
        <Text style={{ display: 'block', marginBottom: 8 }}>
          No bill dated after this date can be raised. The date may be in the future; Reopen clears it.
        </Text>
        <Input type="date" aria-label="Closed on" value={closedOn} onChange={(e) => setClosedOn(e.target.value)} />
      </Modal>
    </Drawer>
  );
}

PayeeDrawer.propTypes = {
  open: PropTypes.bool.isRequired,
  payeeId: PropTypes.string,
  onClose: PropTypes.func.isRequired,
  onSaved: PropTypes.func,
};

export default PayeeDrawer;
