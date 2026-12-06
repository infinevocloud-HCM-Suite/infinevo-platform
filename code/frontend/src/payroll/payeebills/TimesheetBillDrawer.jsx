import { useEffect, useMemo, useState } from 'react';
import PropTypes from 'prop-types';
import dayjs from 'dayjs';
import {
  Alert,
  Button,
  Checkbox,
  Col,
  DatePicker,
  Descriptions,
  Divider,
  Drawer,
  Form,
  Input,
  InputNumber,
  Row,
  Select,
  Spin,
  Table,
  Typography,
  message,
} from 'antd';
import { SaveOutlined } from '@ant-design/icons';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { payeeService } from '../payees/payeeService.js';
import { payeeBillService } from './payeeBillService.js';
import { TdsPreview } from './TdsPreview.jsx';
import { PREVIEW_DELAY_MS } from './PayeeBillDrawer.jsx';

const { Text } = Typography;
const { RangePicker } = DatePicker;

/** The backend's words when the build has no HRMS (W-125.9 §2 row 9, `TimesheetBillServiceImpl.NOT_AVAILABLE`). */
export const NOT_AVAILABLE = 'Timesheets are not available';

const isBlank = (v) => v === null || v === undefined || (typeof v === 'string' && v.trim() === '');
const clean = (v) => (isBlank(v) ? null : typeof v === 'string' ? v.trim() : v);
const asText = (v) => (isBlank(v) ? null : String(v));
const iso = (d) => (d ? dayjs(d).format('YYYY-MM-DD') : null);
const num = (v) => (isBlank(v) ? 0 : Number(v));
const hoursText = (v) => (isBlank(v) ? EMPTY : String(v));

/** Last calendar month, the period the drawer opens on (W-125.9 §2 row 1). */
export function lastCalendarMonth(today = dayjs()) {
  const start = dayjs(today).subtract(1, 'month').startOf('month');
  return [start, start.endOf('month')];
}

/**
 * Payees that can be billed from timesheets (W-125.9 §2 row 2): active, linked to an employee record, with an hourly or
 * daily rate.
 */
export function billableFromTimesheet(payees) {
  return (Array.isArray(payees) ? payees : []).filter(
    (p) =>
      p &&
      p.status === 'ACTIVE' &&
      (p.payee_type === 'LINKED' || !!p.employee_id) &&
      (p.fee_basis === 'HOURLY' || p.fee_basis === 'DAILY') &&
      num(p.fee_rate) > 0
  );
}

/** The body of `POST /payee-bills/from-timesheet` and its `/preview`. */
export function toTimesheetRequest(values) {
  return {
    payee_id: clean(values.payee_id),
    from: iso(values.period?.[0]),
    to: iso(values.period?.[1]),
    credit_date: clean(values.credit_date),
    invoice_number: clean(values.invoice_number),
    gst_amount: asText(clean(values.gst_amount)) ?? '0',
    gst_shown_separately: values.gst_shown_separately !== false,
    description: clean(values.description),
  };
}

/** The words of a refused call: a named field error before the envelope's general message. */
function errorText(err, fallback) {
  const { message: msg, fieldErrors } = readError(err, fallback);
  const named = Object.values(fieldErrors || {}).map(String);
  return named.length ? named.join(' ') : msg;
}

function isNotAvailable(err) {
  const { status, message: msg } = readError(err, '');
  return status === 409 && typeof msg === 'string' && msg.includes(NOT_AVAILABLE);
}

/** Approved hours by project, the rate and the amount (W-125.9 §2 row 3). */
function HoursSummary({ hours }) {
  const daily = hours.unit === 'DAY' || hours.fee_basis === 'DAILY';
  const alreadyBilled = daily ? num(hours.already_billed_days) > 0 : num(hours.already_billed_hours) > 0;
  const items = [
    { key: 'approved', label: 'Approved hours', children: <Text data-testid="approved-hours">{hoursText(hours.approved_hours)}</Text> },
    { key: 'days', label: 'Days worked', children: hoursText(hours.days_worked) },
    {
      key: 'rate',
      label: 'Rate',
      children: `${formatMoney(hours.rate)} ${daily ? 'a day' : 'an hour'}`,
    },
  ];
  if (alreadyBilled) {
    items.push({
      key: 'billed',
      label: 'Already billed for this period',
      children: (
        <Text data-testid="already-billed">
          {daily ? `${hoursText(hours.already_billed_days)} days` : `${hoursText(hours.already_billed_hours)} hours`},{' '}
          {formatMoney(hours.already_billed_amount)}
        </Text>
      ),
    });
  }
  items.push(
    {
      key: 'quantity',
      label: 'This bill',
      children: `${hoursText(hours.quantity)} ${daily ? 'days' : 'hours'}`,
    },
    {
      key: 'amount',
      label: 'Amount',
      children: (
        <Text strong data-testid="timesheet-amount">
          {formatMoney(hours.amount)}
        </Text>
      ),
    }
  );
  const projects = Array.isArray(hours.by_project) ? hours.by_project : [];
  return (
    <>
      <Table
        size="small"
        dataSource={projects}
        rowKey={(r) => r.project_id ?? r.project_name}
        pagination={false}
        locale={{ emptyText: 'No approved hours in this period' }}
        columns={[
          { title: 'Project', dataIndex: 'project_name', key: 'project', render: (v) => v || EMPTY },
          { title: 'Approved hours', dataIndex: 'hours', key: 'hours', align: 'right', render: hoursText },
        ]}
        data-testid="hours-by-project"
        style={{ marginBottom: 12 }}
      />
      <Descriptions size="small" column={1} bordered items={items} />
    </>
  );
}

HoursSummary.propTypes = { hours: PropTypes.object.isRequired };

/**
 * New bill → From timesheet (W-125.9 §5): a linked payee with an hourly or daily rate, a period (last calendar month by
 * default), the approved hours and what they come to, then the TDS from W-125.7's preview. Create makes a draft bill
 * through `POST /payee-bills/from-timesheet`; `onCreated` gets the saved bill so the page opens it in its bill drawer.
 * Hours are not editable: they come from approved timesheets. When the build has no HRMS the hours call answers 409
 * "Timesheets are not available": the drawer says so, never offers Create, and tells the page through `onUnavailable`.
 */
export function TimesheetBillDrawer({ open, onClose, onCreated, onUnavailable, previewDelayMs = PREVIEW_DELAY_MS }) {
  const [form] = Form.useForm();
  const [payees, setPayees] = useState([]);
  const [payeesLoaded, setPayeesLoaded] = useState(false);
  const [hours, setHours] = useState(null);
  const [hoursError, setHoursError] = useState(null);
  const [loadingHours, setLoadingHours] = useState(false);
  const [unavailable, setUnavailable] = useState(false);
  const [preview, setPreview] = useState(null);
  const [previewError, setPreviewError] = useState(null);
  const [previewing, setPreviewing] = useState(false);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);

  const payeeId = Form.useWatch('payee_id', form);
  const period = Form.useWatch('period', form);
  const creditDate = Form.useWatch('credit_date', form);
  const invoiceNumber = Form.useWatch('invoice_number', form);
  const gstAmount = Form.useWatch('gst_amount', form);
  const gstShown = Form.useWatch('gst_shown_separately', form);

  useEffect(() => {
    if (!open) return undefined;
    let live = true;
    form.resetFields();
    form.setFieldsValue({ period: lastCalendarMonth(), gst_shown_separately: true });
    setHours(null);
    setHoursError(null);
    setPreview(null);
    setPreviewError(null);
    setSaveError(null);
    setPayeesLoaded(false);
    payeeService
      .list({ status: 'ACTIVE' })
      .then((list) => {
        if (live) setPayees(billableFromTimesheet(list));
      })
      .catch(() => {
        if (live) setPayees([]);
      })
      .finally(() => {
        if (live) setPayeesLoaded(true);
      });
    return () => {
      live = false;
    };
  }, [open, form]);

  const from = iso(period?.[0]);
  const to = iso(period?.[1]);

  // The hours of the chosen payee and period.
  useEffect(() => {
    if (!open || !payeeId || !from || !to) {
      setHours(null);
      setHoursError(null);
      return undefined;
    }
    let live = true;
    setLoadingHours(true);
    setHoursError(null);
    payeeBillService
      .timesheetHours(payeeId, from, to)
      .then((h) => {
        if (live) setHours(h ?? null);
      })
      .catch((err) => {
        if (!live) return;
        setHours(null);
        if (isNotAvailable(err)) {
          setUnavailable(true);
          onUnavailable?.();
        } else {
          setHoursError(errorText(err, 'Could not read the timesheet hours'));
        }
      })
      .finally(() => {
        if (live) setLoadingHours(false);
      });
    return () => {
      live = false;
    };
  }, [open, payeeId, from, to, onUnavailable]);

  const canBill = !!hours?.can_bill && !unavailable;

  const body = useMemo(
    () =>
      toTimesheetRequest({
        payee_id: payeeId,
        period,
        credit_date: creditDate,
        invoice_number: invoiceNumber,
        gst_amount: gstAmount,
        gst_shown_separately: gstShown,
      }),
    [payeeId, period, creditDate, invoiceNumber, gstAmount, gstShown]
  );

  // The TDS the bill would get, asked for once the hours allow a bill and typing stops.
  useEffect(() => {
    if (!open || !canBill || !body.payee_id || !body.from || !body.to) {
      setPreview(null);
      setPreviewError(null);
      return undefined;
    }
    let live = true;
    const timer = setTimeout(async () => {
      setPreviewing(true);
      try {
        const p = await payeeBillService.previewFromTimesheet(body);
        if (live) {
          setPreview(p ?? null);
          setPreviewError(null);
        }
      } catch (err) {
        if (live) {
          setPreview(null);
          setPreviewError(errorText(err, 'Could not work out the TDS'));
        }
      } finally {
        if (live) setPreviewing(false);
      }
    }, previewDelayMs);
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [open, canBill, body, previewDelayMs]);

  const create = async () => {
    try {
      await form.validateFields();
    } catch {
      return;
    }
    if (!canBill) return;
    setSaving(true);
    setSaveError(null);
    try {
      const saved = await payeeBillService.createFromTimesheet(toTimesheetRequest(form.getFieldsValue(true)));
      message.success('Bill saved as a draft');
      onCreated?.(saved);
    } catch (err) {
      if (isNotAvailable(err)) {
        setUnavailable(true);
        onUnavailable?.();
      }
      setSaveError(errorText(err, 'Could not create the bill'));
    } finally {
      setSaving(false);
    }
  };

  const warnings = Array.isArray(hours?.warnings) ? hours.warnings : [];

  return (
    <Drawer
      title="New bill – from timesheet"
      open={open}
      onClose={onClose}
      width={680}
      destroyOnClose
      extra={
        !unavailable && (
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!canBill}
            onClick={create}
            data-testid="btn-create-timesheet-bill"
          >
            Create
          </Button>
        )
      }
    >
      {unavailable ? (
        <Alert type="info" showIcon message={NOT_AVAILABLE} data-testid="timesheets-unavailable" />
      ) : (
        <>
          <Text type="secondary" style={{ display: 'block', marginBottom: 12 }}>
            Bills a consultant for approved timesheet hours times the hourly or daily rate on the payee. Hours still
            waiting for approval are left out; to change hours, reject and resubmit the timesheet, then make a new bill.
          </Text>
          {saveError && <Alert type="error" showIcon message={saveError} style={{ marginBottom: 12 }} />}
          <Form form={form} layout="vertical">
            <Row gutter={12}>
              <Col span={12}>
                <Form.Item
                  name="payee_id"
                  label="Payee"
                  rules={[{ required: true, message: 'Choose the payee' }]}
                  extra={
                    payeesLoaded && !payees.length
                      ? 'No payee can be billed this way: link one to an employee and set an hourly or daily rate'
                      : 'Payees linked to an employee, with an hourly or daily rate'
                  }
                >
                  <Select
                    aria-label="Payee"
                    showSearch
                    optionFilterProp="label"
                    options={payees.map((p) => ({ value: p.id, label: p.name || p.legal_name || p.id }))}
                  />
                </Form.Item>
              </Col>
              <Col span={12}>
                <Form.Item name="period" label="Period" rules={[{ required: true, message: 'Choose the period' }]}>
                  <RangePicker aria-label="Period" style={{ width: '100%' }} format="D MMM YYYY" allowClear={false} />
                </Form.Item>
              </Col>
            </Row>

            {hoursError && <Alert type="error" showIcon message={hoursError} style={{ marginBottom: 12 }} />}
            {hours && (
              <Spin spinning={loadingHours}>
                {warnings.length > 0 && (
                  <Alert
                    type="warning"
                    showIcon
                    style={{ marginBottom: 12 }}
                    message={warnings.join(' ')}
                    data-testid="timesheet-warnings"
                  />
                )}
                {!hours.can_bill && (
                  <Alert
                    type="error"
                    showIcon
                    style={{ marginBottom: 12 }}
                    message={hours.blocked_reason || 'This period cannot be billed'}
                    data-testid="timesheet-blocked"
                  />
                )}
                <Text type="secondary" style={{ display: 'block', marginBottom: 8 }}>
                  {formatDate(hours.from)} to {formatDate(hours.to)}
                </Text>
                <HoursSummary hours={hours} />
              </Spin>
            )}
            {!hours && loadingHours && <Spin style={{ display: 'block', margin: '12px 0' }} />}

            <Divider orientation="left" plain>
              Bill details
            </Divider>
            <Row gutter={12}>
              <Col span={12}>
                <Form.Item name="credit_date" label="Credit date" extra="Left blank, today">
                  <Input type="date" aria-label="Credit date" />
                </Form.Item>
              </Col>
              <Col span={12}>
                <Form.Item name="invoice_number" label="Invoice number">
                  <Input aria-label="Invoice number" maxLength={60} />
                </Form.Item>
              </Col>
            </Row>
            <Row gutter={12} align="bottom">
              <Col span={12}>
                <Form.Item name="gst_amount" label="GST">
                  <InputNumber aria-label="GST" min={0} step={100} stringMode style={{ width: '100%' }} />
                </Form.Item>
              </Col>
              <Col span={12}>
                <Form.Item name="gst_shown_separately" valuePropName="checked">
                  <Checkbox>GST shown separately on the invoice</Checkbox>
                </Form.Item>
              </Col>
            </Row>
            <Form.Item name="description" label="Description">
              <Input.TextArea aria-label="Description" rows={2} maxLength={500} />
            </Form.Item>
          </Form>

          {canBill && (
            <>
              <Divider orientation="left" plain>
                TDS
              </Divider>
              {previewError && <Alert type="error" showIcon message={previewError} style={{ marginBottom: 8 }} />}
              {preview ? (
                <Spin spinning={previewing}>
                  <TdsPreview preview={preview} />
                </Spin>
              ) : (
                !previewError && <Text type="secondary">Working out the TDS…</Text>
              )}
            </>
          )}
        </>
      )}
    </Drawer>
  );
}

TimesheetBillDrawer.propTypes = {
  open: PropTypes.bool.isRequired,
  onClose: PropTypes.func.isRequired,
  onCreated: PropTypes.func,
  onUnavailable: PropTypes.func,
  previewDelayMs: PropTypes.number,
};

export default TimesheetBillDrawer;
