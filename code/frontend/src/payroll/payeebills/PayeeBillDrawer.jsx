import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import PropTypes from 'prop-types';
import {
  Alert,
  Button,
  Checkbox,
  Col,
  Descriptions,
  Divider,
  Drawer,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Row,
  Select,
  Space,
  Spin,
  Table,
  Tag,
  Typography,
  message,
} from 'antd';
import { CheckOutlined, CloseCircleOutlined, DollarOutlined, SaveOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { payeeService } from '../payees/payeeService.js';
import { todayIso } from '../payees/payeeLabels.js';
import { payeeBillService } from './payeeBillService.js';
import { DeductionRows, TdsPreview } from './TdsPreview.jsx';
import {
  APPROVE_ACTION,
  MANAGE_ACTION,
  PAYMENT_MODE_LABELS,
  PAYMENT_MODE_OPTIONS,
  SOURCE_LABELS,
  STATUS,
  UNIT_LABELS,
  positive,
} from './payeeBillLabels.js';

const { Text } = Typography;

/** How long the drawer waits after the last keystroke before asking the server for the TDS. */
export const PREVIEW_DELAY_MS = 400;

const isBlank = (v) => v === null || v === undefined || (typeof v === 'string' && v.trim() === '');
const clean = (v) => (isBlank(v) ? null : typeof v === 'string' ? v.trim() : v);
const asText = (v) => (isBlank(v) ? null : String(v));

/** Lines the screen cannot edit: a timesheet bill's (W-125.9), or a bill sent with more than one line. */
export function linesLocked(bill) {
  return bill?.source === 'TIMESHEET' || (Array.isArray(bill?.lines) && bill.lines.length > 1);
}

/**
 * The request body of `POST /payee-bills`, `PUT /payee-bills/{id}` and `POST /payee-bills/preview`. A fixed fee sends
 * just `taxable_amount` (the server makes the one `LUMP_SUM` line); a bill whose lines are locked sends its own lines,
 * period, quantity, unit and rate unchanged.
 */
export function toBillRequest(values, bill) {
  const source = bill?.source || 'FIXED_FEE';
  const body = {
    payee_id: clean(values.payee_id),
    kind_code: clean(values.kind_code),
    source,
    invoice_number: clean(values.invoice_number),
    credit_date: clean(values.credit_date),
    description: clean(values.description),
    taxable_amount: asText(clean(values.taxable_amount)),
    gst_amount: asText(clean(values.gst_amount)) ?? '0',
    gst_shown_separately: values.gst_shown_separately !== false,
    period_from: clean(values.period_from),
    period_to: clean(values.period_to),
  };
  if (linesLocked(bill)) {
    body.taxable_amount = asText(bill.taxable_amount);
    body.period_from = bill.period_from ?? null;
    body.period_to = bill.period_to ?? null;
    body.quantity = asText(bill.quantity);
    body.unit = bill.unit ?? null;
    body.rate = asText(bill.rate);
    body.lines = bill.lines.map((l) => ({
      description: l.description ?? null,
      quantity: asText(l.quantity),
      unit: l.unit,
      rate: asText(l.rate),
      amount: asText(l.amount),
    }));
  }
  return body;
}

/** The form's values for a saved bill. */
function toFormValues(bill) {
  return {
    payee_id: bill.payee_id ?? undefined,
    kind_code: bill.kind_code ?? undefined,
    invoice_number: bill.invoice_number ?? undefined,
    credit_date: bill.credit_date ?? undefined,
    description: bill.description ?? undefined,
    taxable_amount: asText(bill.taxable_amount) ?? undefined,
    gst_amount: asText(bill.gst_amount) ?? undefined,
    gst_shown_separately: bill.gst_shown_separately !== false,
    period_from: bill.period_from ?? undefined,
    period_to: bill.period_to ?? undefined,
  };
}

export function BillStatusTag({ status }) {
  const s = STATUS[status];
  if (!s) return null;
  return (
    <Tag color={s.color} data-testid="bill-status-tag">
      {s.label}
    </Tag>
  );
}

BillStatusTag.propTypes = { status: PropTypes.string };

function LinesTable({ lines }) {
  const columns = [
    { title: 'Description', dataIndex: 'description', key: 'description', render: (v) => v || EMPTY },
    { title: 'Quantity', dataIndex: 'quantity', key: 'quantity', render: (v) => (isBlank(v) ? EMPTY : String(v)) },
    { title: 'Unit', dataIndex: 'unit', key: 'unit', render: (v) => UNIT_LABELS[v] || v || EMPTY },
    { title: 'Rate', dataIndex: 'rate', key: 'rate', render: (v) => formatMoney(v) },
    { title: 'Amount', dataIndex: 'amount', key: 'amount', render: (v) => formatMoney(v) },
  ];
  return (
    <Table
      size="small"
      dataSource={lines}
      columns={columns}
      rowKey={(l) => l.line_no ?? l.description}
      pagination={false}
      data-testid="bill-lines"
    />
  );
}

LinesTable.propTypes = { lines: PropTypes.array.isRequired };

/** What a saved bill holds, read-only. */
function BillDetails({ bill }) {
  const items = [
    { key: 'payee', label: 'Payee', children: bill.payee_name || EMPTY },
    { key: 'kind', label: 'Payment kind', children: bill.kind_name || bill.kind_code || EMPTY },
    { key: 'source', label: 'Source', children: SOURCE_LABELS[bill.source] || bill.source || EMPTY },
    { key: 'invoice', label: 'Invoice number', children: bill.invoice_number || EMPTY },
    { key: 'credit', label: 'Credit date', children: formatDate(bill.credit_date) },
    {
      key: 'year',
      label: 'Tax year and quarter',
      children: bill.financial_year ? `${bill.financial_year} ${bill.quarter || ''}`.trim() : EMPTY,
    },
    { key: 'description', label: 'Description', children: bill.description || EMPTY },
  ];
  if (bill.period_from || bill.period_to) {
    items.push({
      key: 'period',
      label: 'Period',
      children: `${formatDate(bill.period_from)} to ${formatDate(bill.period_to)}`,
    });
  }
  if (bill.source === 'TIMESHEET') {
    items.push({
      key: 'quantity',
      label: 'Quantity',
      children: `${isBlank(bill.quantity) ? EMPTY : bill.quantity} ${UNIT_LABELS[bill.unit] || bill.unit || ''} at ${formatMoney(bill.rate)}`,
    });
  }
  items.push(
    { key: 'taxable', label: 'Taxable amount', children: formatMoney(bill.taxable_amount) },
    {
      key: 'gst',
      label: 'GST',
      children: `${formatMoney(bill.gst_amount)}${bill.gst_shown_separately === false ? ' (not shown separately: taxed)' : ' (shown separately)'}`,
    },
    { key: 'total', label: 'Bill total', children: formatMoney(bill.total_amount) }
  );
  if (bill.status === 'PAID') {
    items.push({
      key: 'paid',
      label: 'Paid',
      children: `${formatDate(bill.paid_on)}, ${PAYMENT_MODE_LABELS[bill.payment_mode] || bill.payment_mode || ''}${bill.payment_reference ? `, ${bill.payment_reference}` : ''}`,
    });
  }
  if (bill.status === 'CANCELLED') {
    items.push({ key: 'cancelled', label: 'Cancelled', children: bill.cancelled_reason || 'No reason given' });
  }
  return <Descriptions size="small" column={1} bordered items={items} />;
}

BillDetails.propTypes = { bill: PropTypes.object.isRequired };

/** TDS fixed on approval, from the bill and its ledger rows. */
function FixedTds({ bill }) {
  return (
    <>
      <DeductionRows rows={bill.deductions} />
      <Descriptions
        size="small"
        column={1}
        bordered
        style={{ marginTop: 8 }}
        items={[
          { key: 'tds', label: 'Total TDS', children: formatMoney(bill.tds_amount) },
          ...(positive(bill.recovery_applied)
            ? [{ key: 'rec', label: 'Recovered from an earlier bill', children: formatMoney(bill.recovery_applied) }]
            : []),
          ...(positive(bill.recovery_carried)
            ? [{ key: 'car', label: 'Carried to the next bill', children: formatMoney(bill.recovery_carried) }]
            : []),
          { key: 'net', label: 'Net payable', children: <Text strong>{formatMoney(bill.net_payable)}</Text> },
        ]}
      />
    </>
  );
}

FixedTds.propTypes = { bill: PropTypes.object.isRequired };

/**
 * One payee bill (W-125.7 §5). A new or draft bill is a form with a live TDS preview (`POST /preview`, debounced);
 * Save draft and Cancel need `payroll.payee_bill.manage`, Approve needs `payroll.payee_bill.approve`. An approved bill
 * shows the TDS fixed and offers Mark paid and Cancel. A timesheet bill (W-125.9) shows its period and lines read-only.
 */
export function PayeeBillDrawer({ open, billId, onClose, onSaved, previewDelayMs = PREVIEW_DELAY_MS }) {
  const canManage = useCan(MANAGE_ACTION);
  const canApprove = useCan(APPROVE_ACTION);
  const [form] = Form.useForm();

  const [bill, setBill] = useState(null);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState(null);
  const [payees, setPayees] = useState([]);
  const [kinds, setKinds] = useState([]);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);
  const [preview, setPreview] = useState(null);
  const [previewError, setPreviewError] = useState(null);
  const [previewing, setPreviewing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [paying, setPaying] = useState(null);
  const [cancelling, setCancelling] = useState(null);
  const seq = useRef(0);

  const status = bill?.status ?? 'DRAFT';
  const isDraft = status === 'DRAFT';
  const editable = canManage && isDraft;
  const locked = linesLocked(bill);

  const payeeId = Form.useWatch('payee_id', form);
  const kindCode = Form.useWatch('kind_code', form);
  const creditDate = Form.useWatch('credit_date', form);
  const taxable = Form.useWatch('taxable_amount', form);
  const gst = Form.useWatch('gst_amount', form);
  const gstShown = Form.useWatch('gst_shown_separately', form);

  useEffect(() => {
    if (!open) return undefined;
    let live = true;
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
  }, [open]);

  const load = useCallback(async () => {
    setSaveError(null);
    setLoadError(null);
    setPreview(null);
    setPreviewError(null);
    form.resetFields();
    if (!billId) {
      setBill(null);
      form.setFieldsValue({ credit_date: todayIso(), gst_shown_separately: true });
      return;
    }
    setLoading(true);
    try {
      const found = await payeeBillService.get(billId);
      setBill(found);
      form.setFieldsValue(toFormValues(found));
    } catch (err) {
      setBill(null);
      setLoadError(readError(err, 'Could not load the bill').message);
    } finally {
      setLoading(false);
    }
  }, [billId, form]);

  useEffect(() => {
    if (open) load();
  }, [open, load]);

  // A draft the reader may not edit (HR): the server works out its TDS from what was saved.
  useEffect(() => {
    if (!open || !bill?.id || !isDraft || canManage) return undefined;
    let live = true;
    payeeBillService
      .previewSaved(bill.id)
      .then((p) => {
        if (live) setPreview(p);
      })
      .catch((err) => {
        if (live) setPreviewError(readError(err, 'Could not work out the TDS').message);
      });
    return () => {
      live = false;
    };
  }, [open, bill?.id, isDraft, canManage]);

  const previewBody = useMemo(
    () =>
      toBillRequest(
        {
          payee_id: payeeId,
          kind_code: kindCode,
          credit_date: creditDate,
          taxable_amount: taxable,
          gst_amount: gst,
          gst_shown_separately: gstShown,
        },
        bill
      ),
    [payeeId, kindCode, creditDate, taxable, gst, gstShown, bill]
  );

  // The live preview of a form being edited, asked for once typing stops.
  useEffect(() => {
    if (!open || !editable || loading) return undefined;
    if (!previewBody.payee_id || !previewBody.credit_date || isBlank(previewBody.taxable_amount)) {
      seq.current += 1;
      setPreview(null);
      setPreviewError(null);
      return undefined;
    }
    const mine = ++seq.current;
    const timer = setTimeout(async () => {
      setPreviewing(true);
      try {
        const p = await payeeBillService.preview(previewBody);
        if (mine === seq.current) {
          setPreview(p);
          setPreviewError(null);
        }
      } catch (err) {
        if (mine === seq.current) {
          setPreview(null);
          setPreviewError(readError(err, 'Could not work out the TDS').message);
        }
      } finally {
        if (mine === seq.current) setPreviewing(false);
      }
    }, previewDelayMs);
    return () => clearTimeout(timer);
  }, [open, editable, loading, previewBody, previewDelayMs]);

  const shown = (saved) => {
    setBill(saved);
    form.setFieldsValue(toFormValues(saved));
    onSaved?.(saved);
  };

  const validValues = async () => {
    try {
      await form.validateFields();
      return form.getFieldsValue(true);
    } catch {
      return null;
    }
  };

  const failed = (err, fallback) => {
    const { message: msg, fieldErrors } = readError(err, fallback);
    const named = Object.entries(fieldErrors || {});
    if (named.length) form.setFields(named.map(([name, errors]) => ({ name, errors: [String(errors)] })));
    setSaveError(msg);
  };

  const save = async () => {
    const values = await validValues();
    if (!values) return null;
    setSaving(true);
    setSaveError(null);
    try {
      const body = toBillRequest(values, bill);
      const saved = bill?.id ? await payeeBillService.update(bill.id, body) : await payeeBillService.create(body);
      message.success('Bill saved as a draft');
      shown(saved);
      return saved;
    } catch (err) {
      failed(err, 'Could not save the bill');
      return null;
    } finally {
      setSaving(false);
    }
  };

  const approve = async () => {
    let target = bill;
    if (canManage) {
      target = await save();
      if (!target) return;
    }
    setBusy(true);
    try {
      const saved = await payeeBillService.approve(target.id);
      message.success('Bill approved: the TDS is fixed');
      shown(saved);
    } catch (err) {
      failed(err, 'Could not approve the bill');
    } finally {
      setBusy(false);
    }
  };

  const markPaid = async () => {
    setBusy(true);
    try {
      const saved = await payeeBillService.markPaid(bill.id, {
        paid_on: paying.paid_on,
        payment_mode: paying.payment_mode,
        payment_reference: clean(paying.payment_reference),
      });
      message.success('Bill marked paid');
      setPaying(null);
      shown(saved);
    } catch (err) {
      message.error(readError(err, 'Could not mark the bill paid').message);
    } finally {
      setBusy(false);
    }
  };

  const cancel = async () => {
    setBusy(true);
    try {
      const saved = await payeeBillService.cancel(bill.id, clean(cancelling.reason));
      message.success('Bill cancelled');
      setCancelling(null);
      shown(saved);
    } catch (err) {
      message.error(readError(err, 'Could not cancel the bill').message);
    } finally {
      setBusy(false);
    }
  };

  const payeeOptions = useMemo(() => {
    const opts = payees.map((p) => ({ value: p.id, label: p.name || p.legal_name || p.id }));
    if (bill?.payee_id && !opts.some((o) => o.value === bill.payee_id)) {
      opts.unshift({ value: bill.payee_id, label: bill.payee_name || bill.payee_id });
    }
    return opts;
  }, [payees, bill]);

  const kindOptions = kinds.map((k) => ({ value: k.kind_code, label: k.name }));

  const onPayeeChange = (id) => {
    const p = payees.find((x) => x.id === id);
    if (p?.default_kind_code) form.setFieldsValue({ kind_code: p.default_kind_code });
  };

  const payRefNeeded = paying && paying.payment_mode !== 'CASH';
  const canConfirmPaid = paying && paying.paid_on && paying.payment_mode && (!payRefNeeded || !isBlank(paying.payment_reference));

  const billForm = (
    <Form form={form} layout="vertical" disabled={!editable}>
      <Row gutter={12}>
        <Col span={12}>
          <Form.Item name="payee_id" label="Payee" rules={[{ required: true, message: 'Choose the payee' }]}>
            <Select
              aria-label="Payee"
              showSearch
              optionFilterProp="label"
              options={payeeOptions}
              onChange={onPayeeChange}
              disabled={!editable || Boolean(bill?.id)}
            />
          </Form.Item>
        </Col>
        <Col span={12}>
          <Form.Item name="kind_code" label="Payment kind" extra="Left blank, the payee's own kind">
            <Select aria-label="Payment kind" options={kindOptions} allowClear />
          </Form.Item>
        </Col>
      </Row>
      <Row gutter={12}>
        <Col span={12}>
          <Form.Item name="invoice_number" label="Payee's invoice number">
            <Input aria-label="Invoice number" maxLength={60} />
          </Form.Item>
        </Col>
        <Col span={12}>
          <Form.Item
            name="credit_date"
            label="Credit date"
            rules={[{ required: true, message: 'Give the day the expense is booked' }]}
            extra="The day the expense is booked; TDS is deducted on this day"
          >
            <Input type="date" aria-label="Credit date" />
          </Form.Item>
        </Col>
      </Row>
      <Form.Item name="description" label="Description">
        <Input.TextArea aria-label="Description" rows={2} maxLength={500} />
      </Form.Item>
      {!locked && (
        <Row gutter={12}>
          <Col span={12}>
            <Form.Item name="period_from" label="Period from (optional)">
              <Input type="date" aria-label="Period from" />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item name="period_to" label="Period to (optional)">
              <Input type="date" aria-label="Period to" />
            </Form.Item>
          </Col>
        </Row>
      )}
      <Row gutter={12}>
        <Col span={12}>
          <Form.Item
            name="taxable_amount"
            label="Taxable amount"
            rules={[{ required: !locked, message: 'Give the amount before GST' }]}
            extra={locked ? 'The sum of the lines below' : 'The fee before GST'}
          >
            <InputNumber aria-label="Taxable amount" min={0} step={1000} stringMode disabled={locked || !editable} style={{ width: '100%' }} />
          </Form.Item>
        </Col>
        <Col span={12}>
          <Form.Item name="gst_amount" label="GST">
            <InputNumber aria-label="GST amount" min={0} step={100} stringMode style={{ width: '100%' }} />
          </Form.Item>
        </Col>
      </Row>
      <Form.Item
        name="gst_shown_separately"
        valuePropName="checked"
        extra="Ticked, TDS is on the amount before GST. Unticked, TDS is on the amount with GST."
      >
        <Checkbox aria-label="GST shown separately on the invoice">GST shown separately on the invoice</Checkbox>
      </Form.Item>
    </Form>
  );

  const timesheetFacts =
    bill?.source === 'TIMESHEET' ? (
      <Descriptions
        size="small"
        column={2}
        bordered
        style={{ marginBottom: 8 }}
        items={[
          { key: 'period', label: 'Period', children: `${formatDate(bill.period_from)} to ${formatDate(bill.period_to)}` },
          {
            key: 'qty',
            label: 'Quantity',
            children: `${isBlank(bill.quantity) ? EMPTY : bill.quantity} ${UNIT_LABELS[bill.unit] || bill.unit || ''} at ${formatMoney(bill.rate)}`,
          },
        ]}
      />
    ) : null;

  const tdsSection = isDraft ? (
    <>
      {previewError && <Alert type="error" showIcon message={previewError} style={{ marginBottom: 8 }} />}
      {preview ? (
        <Spin spinning={previewing}>
          <TdsPreview preview={preview} />
        </Spin>
      ) : (
        !previewError && (
          <Text type="secondary">
            {previewing ? 'Working out the TDS…' : 'Choose the payee, the credit date and the amount to see the TDS.'}
          </Text>
        )
      )}
    </>
  ) : status === 'CANCELLED' ? (
    <Text type="secondary">Cancelled: no TDS is deducted on this bill.</Text>
  ) : (
    <FixedTds bill={bill} />
  );

  const title = bill?.id ? `Bill${bill.payee_name ? ` – ${bill.payee_name}` : ''}` : 'New bill – fixed fee';

  return (
    <Drawer
      title={
        <Space wrap>
          <span>{title}</span>
          {bill?.id && <BillStatusTag status={bill.status} />}
          {bill?.source && bill.source !== 'FIXED_FEE' && <Tag>{SOURCE_LABELS[bill.source] || bill.source}</Tag>}
          {bill?.caught_up_by_bill_id && <Tag color="purple">Taxed by a later bill&apos;s catch-up</Tag>}
        </Space>
      }
      open={open}
      onClose={onClose}
      width={760}
      destroyOnClose
      extra={
        loadError ? null : (
          <Space>
            {bill?.id && canManage && (status === 'DRAFT' || status === 'APPROVED') && (
              <Button
                danger
                icon={<CloseCircleOutlined />}
                onClick={() => setCancelling({ reason: '' })}
                data-testid="btn-cancel-bill"
              >
                Cancel bill
              </Button>
            )}
            {status === 'APPROVED' && canManage && (
              <Button
                icon={<DollarOutlined />}
                onClick={() => setPaying({ paid_on: todayIso(), payment_mode: 'BANK_TRANSFER', payment_reference: '' })}
                data-testid="btn-mark-paid"
              >
                Mark paid
              </Button>
            )}
            {editable && (
              <Button icon={<SaveOutlined />} loading={saving} onClick={save} data-testid="btn-save-bill">
                Save draft
              </Button>
            )}
            {bill?.id && isDraft && canApprove && (
              <Popconfirm
                title="Approve this bill?"
                description="The TDS is fixed now and written to the deduction ledger."
                okText="Approve"
                onConfirm={approve}
              >
                <Button type="primary" icon={<CheckOutlined />} loading={busy} data-testid="btn-approve-bill">
                  Approve
                </Button>
              </Popconfirm>
            )}
          </Space>
        )
      }
    >
      {loading ? (
        <Spin />
      ) : loadError ? (
        <Alert type="error" showIcon message={loadError} />
      ) : (
        <>
          {saveError && <Alert type="error" showIcon message={saveError} style={{ marginBottom: 12 }} />}
          {editable ? billForm : bill ? <BillDetails bill={bill} /> : null}
          {locked && bill?.lines?.length > 0 && (
            <>
              {editable && timesheetFacts}
              <LinesTable lines={bill.lines} />
            </>
          )}
          <Divider orientation="left" plain>
            TDS
          </Divider>
          {tdsSection}
        </>
      )}

      <Modal
        title="Mark paid"
        open={Boolean(paying)}
        onCancel={() => setPaying(null)}
        onOk={markPaid}
        okText="Mark paid"
        confirmLoading={busy}
        okButtonProps={{ disabled: !canConfirmPaid, 'data-testid': 'btn-confirm-paid' }}
      >
        {paying && (
          <Space direction="vertical" style={{ width: '100%' }}>
            <Text>Paid on</Text>
            <Input
              type="date"
              aria-label="Paid on"
              value={paying.paid_on}
              onChange={(e) => setPaying((p) => ({ ...p, paid_on: e.target.value }))}
            />
            <Text>Payment mode</Text>
            <Select
              aria-label="Payment mode"
              options={PAYMENT_MODE_OPTIONS}
              value={paying.payment_mode}
              onChange={(v) => setPaying((p) => ({ ...p, payment_mode: v }))}
              style={{ width: '100%' }}
            />
            <Text>{payRefNeeded ? 'Reference (UTR or cheque number)' : 'Reference (optional for cash)'}</Text>
            <Input
              aria-label="Payment reference"
              value={paying.payment_reference}
              maxLength={60}
              onChange={(e) => setPaying((p) => ({ ...p, payment_reference: e.target.value }))}
            />
          </Space>
        )}
      </Modal>

      <Modal
        title="Cancel bill"
        open={Boolean(cancelling)}
        onCancel={() => setCancelling(null)}
        onOk={cancel}
        okText="Cancel bill"
        okButtonProps={{ danger: true, 'data-testid': 'btn-confirm-cancel' }}
        cancelText="Keep it"
        confirmLoading={busy}
      >
        {cancelling && (
          <Space direction="vertical" style={{ width: '100%' }}>
            <Text>
              {status === 'APPROVED'
                ? 'Its TDS rows are voided, and earlier bills it caught up are untaxed again.'
                : 'The draft is kept, marked cancelled.'}
            </Text>
            <Input.TextArea
              aria-label="Reason"
              rows={3}
              maxLength={500}
              placeholder="Reason (optional)"
              value={cancelling.reason}
              onChange={(e) => setCancelling({ reason: e.target.value })}
            />
          </Space>
        )}
      </Modal>
    </Drawer>
  );
}

PayeeBillDrawer.propTypes = {
  open: PropTypes.bool.isRequired,
  billId: PropTypes.string,
  onClose: PropTypes.func.isRequired,
  onSaved: PropTypes.func,
  previewDelayMs: PropTypes.number,
};

export default PayeeBillDrawer;
