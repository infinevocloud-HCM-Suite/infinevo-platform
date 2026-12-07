import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import {
  Alert,
  Button,
  Card,
  Drawer,
  Empty,
  Form,
  Input,
  InputNumber,
  Modal,
  Space,
  Spin,
  Table,
  Tag,
  Timeline,
  Typography,
  message,
  theme,
} from 'antd';
import { AuditOutlined, EditOutlined, HistoryOutlined, UndoOutlined, WarningOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { formatDateTime, formatMoney, EMPTY } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { tdsRateService } from './tdsRateService.js';

const { Text } = Typography;

export const MANAGE_ACTION = 'payroll.tds_rate.manage';

/** The four values of a kind, in display order. `kind` says how a value prints and which way is a warning. */
export const FIELDS = [
  { key: 'rate_percent', label: 'Rate', kind: 'percent', warnWhen: 'below' },
  { key: 'single_bill_threshold', label: 'Single-bill threshold', kind: 'money', warnWhen: 'above' },
  { key: 'annual_threshold', label: 'Yearly threshold', kind: 'money', warnWhen: 'above' },
  { key: 'no_pan_rate_percent', label: 'No-PAN rate', kind: 'percent', warnWhen: 'below' },
];

const FIELD_LABEL = Object.fromEntries(FIELDS.map((f) => [f.key, f.label]));

/** Which threshold inputs a kind's rule allows (W-125.5 §2): NONE has none, ANNUAL the yearly, the contractor rule both. */
export function fieldsFor(thresholdRule) {
  return FIELDS.filter((f) => {
    if (f.key === 'single_bill_threshold') return thresholdRule === 'SINGLE_OR_ANNUAL';
    if (f.key === 'annual_threshold') return thresholdRule === 'ANNUAL' || thresholdRule === 'SINGLE_OR_ANNUAL';
    return true;
  });
}

const isBlank = (v) => v === null || v === undefined || v === '';

/**
 * Compares two non-negative decimals by their digits, not as floating point, so 10 and 10.00 are equal.
 * Returns -1, 0 or 1; null when either side is blank or not a plain decimal.
 */
export function compareDecimal(a, b) {
  if (isBlank(a) || isBlank(b)) return null;
  const parse = (v) => {
    const s = String(v).trim();
    if (!/^\d+(\.\d+)?$/.test(s)) return null;
    const [int, frac = ''] = s.split('.');
    return { int: int.replace(/^0+(?=\d)/, ''), frac };
  };
  const x = parse(a);
  const y = parse(b);
  if (!x || !y) return null;
  if (x.int.length !== y.int.length) return x.int.length < y.int.length ? -1 : 1;
  if (x.int !== y.int) return x.int < y.int ? -1 : 1;
  const len = Math.max(x.frac.length, y.frac.length);
  const fx = x.frac.padEnd(len, '0');
  const fy = y.frac.padEnd(len, '0');
  if (fx === fy) return 0;
  return fx < fy ? -1 : 1;
}

export function formatPercent(value) {
  if (isBlank(value)) return EMPTY;
  const s = String(value);
  if (!/^\d+(\.\d+)?$/.test(s)) return EMPTY;
  const [int, frac = ''] = s.split('.');
  return `${int}.${frac.padEnd(2, '0')}%`;
}

const formatValue = (field, value) => (field.kind === 'percent' ? formatPercent(value) : formatMoney(value));

/**
 * The fields that need a reason, as the server decides (W-125.5 §2 row 3): a rate below the suggestion or a
 * threshold above it. Returns `[{ key, text }]`, empty when nothing departs from the suggestion.
 */
export function deviationsFor(suggested, values, thresholdRule) {
  if (!suggested || !values) return [];
  const out = [];
  fieldsFor(thresholdRule).forEach((f) => {
    const cmp = compareDecimal(values[f.key], suggested[f.key]);
    if (cmp === null) return;
    if (f.warnWhen === 'below' && cmp < 0) {
      out.push({
        key: f.key,
        text: `${f.label} ${formatValue(f, values[f.key])} is below the suggested ${formatValue(f, suggested[f.key])}`,
      });
    }
    if (f.warnWhen === 'above' && cmp > 0) {
      out.push({
        key: f.key,
        text: `${f.label} ${formatValue(f, values[f.key])} is above the suggested ${formatValue(f, suggested[f.key])}`,
      });
    }
  });
  return out;
}

/** The PUT body: only the thresholds the rule allows, the rest null; a blank reason is null. */
export function toRateRequest(values, thresholdRule) {
  const allowed = new Set(fieldsFor(thresholdRule).map((f) => f.key));
  const body = {};
  FIELDS.forEach((f) => {
    body[f.key] = allowed.has(f.key) && !isBlank(values[f.key]) ? values[f.key] : null;
  });
  const reason = typeof values.reason === 'string' ? values.reason.trim() : '';
  body.reason = reason || null;
  return body;
}

const actRef = (row) => [row.table_sl_no && `Sl. ${row.table_sl_no}`, row.sub_item].filter(Boolean).join(' ');

/** "Professional fees" etc. with the Act reference under it. */
function KindCell({ row }) {
  return (
    <Space direction="vertical" size={0}>
      <Text strong>{row.name}</Text>
      <Text type="secondary" style={{ fontSize: 12 }}>
        {[row.act_section, actRef(row)].filter(Boolean).join(', ')}
      </Text>
    </Space>
  );
}

KindCell.propTypes = { row: PropTypes.object.isRequired };

/** One value of the effective row, with the suggestion beside it when the company's value differs. */
function ValueCell({ row, field }) {
  const allowed = fieldsFor(row.threshold_rule).some((f) => f.key === field.key);
  if (!allowed) return <Text type="secondary">Not used</Text>;
  const value = row.effective?.[field.key];
  const suggested = row.suggested?.[field.key];
  const differs = row.company && compareDecimal(value, suggested) !== 0;
  return (
    <Space direction="vertical" size={0}>
      <span style={{ fontVariantNumeric: 'tabular-nums' }}>{formatValue(field, value)}</span>
      {differs && (
        <Text type="secondary" style={{ fontSize: 12 }}>
          Suggested {formatValue(field, suggested)}
        </Text>
      )}
    </Space>
  );
}

ValueCell.propTypes = { row: PropTypes.object.isRequired, field: PropTypes.object.isRequired };

/** Before → after for each field a history entry changed. */
function HistoryChanges({ entry }) {
  const lines = FIELDS.filter((f) => {
    const b = entry.before?.[f.key];
    const a = entry.after?.[f.key];
    if (isBlank(b) && isBlank(a)) return false;
    return compareDecimal(b, a) !== 0;
  });
  if (lines.length === 0) return <Text type="secondary">No value changed</Text>;
  return (
    <Space direction="vertical" size={0}>
      {lines.map((f) => (
        <span key={f.key} data-testid={`history-change-${f.key}`}>
          {f.label}: {entry.before ? formatValue(f, entry.before[f.key]) : 'suggestion'} →{' '}
          {entry.after ? formatValue(f, entry.after[f.key]) : 'suggestion'}
        </span>
      ))}
    </Space>
  );
}

HistoryChanges.propTypes = { entry: PropTypes.object.isRequired };

/**
 * Payroll › Settings › TDS › Consultant rates (W-125.5): per payment kind, the company's TDS rate, thresholds and no-PAN rate
 * beside the legal suggestion. A rate below or a threshold above the suggestion warns and needs a reason; every save
 * and reset is in the history.
 */
export function TdsRatesScreen() {
  const { token } = theme.useToken();
  const canManage = useCan(MANAGE_ACTION);
  const [form] = Form.useForm();

  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const [editing, setEditing] = useState(null);
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState(null);

  const [resetting, setResetting] = useState(null);
  const [resetReason, setResetReason] = useState('');
  const [resetBusy, setResetBusy] = useState(false);

  const [historyKind, setHistoryKind] = useState(null);
  const [history, setHistory] = useState([]);
  const [historyLoading, setHistoryLoading] = useState(false);

  const watched = Form.useWatch([], form);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await tdsRateService.list();
      setRows(Array.isArray(list) ? list : []);
    } catch (err) {
      setError(readError(err, 'Failed to load the TDS rates').message);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const replaceRow = (saved) => {
    if (!saved?.kind_code) return;
    setRows((prev) => prev.map((r) => (r.kind_code === saved.kind_code ? saved : r)));
  };

  const openEdit = (row) => {
    setEditing(row);
    setSaveError(null);
    form.resetFields();
    form.setFieldsValue({ ...Object.fromEntries(FIELDS.map((f) => [f.key, row.effective?.[f.key] ?? null])), reason: '' });
  };

  const deviations = editing ? deviationsFor(editing.suggested, watched || {}, editing.threshold_rule) : [];
  const needsReason = deviations.length > 0;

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
      const saved = await tdsRateService.save(editing.kind_code, toRateRequest(values, editing.threshold_rule));
      replaceRow(saved);
      message.success(`TDS values saved for ${editing.name}`);
      setEditing(null);
    } catch (err) {
      const { message: msg, fieldErrors } = readError(err, 'Failed to save the TDS values');
      const named = Object.entries(fieldErrors || {});
      if (named.length) form.setFields(named.map(([name, errors]) => ({ name, errors: [String(errors)] })));
      setSaveError(msg);
    } finally {
      setSaving(false);
    }
  };

  const confirmReset = async () => {
    setResetBusy(true);
    try {
      await tdsRateService.reset(resetting.kind_code, resetReason);
      message.success(`${resetting.name} is back to the suggestion`);
      setResetting(null);
      await load();
    } catch (err) {
      message.error(readError(err, 'Failed to reset').message);
    } finally {
      setResetBusy(false);
    }
  };

  const openHistory = async (row) => {
    setHistoryKind(row);
    setHistory([]);
    setHistoryLoading(true);
    try {
      const list = await tdsRateService.history(row.kind_code);
      setHistory(Array.isArray(list) ? list : []);
    } catch (err) {
      message.error(readError(err, 'Failed to load the history').message);
    } finally {
      setHistoryLoading(false);
    }
  };

  const columns = [
    { title: 'Payment kind', key: 'name', width: 260, render: (_, row) => <KindCell row={row} /> },
    ...FIELDS.map((f) => ({
      title: f.label,
      key: f.key,
      width: 130,
      onHeaderCell: () => ({ style: { whiteSpace: 'nowrap' } }),
      onCell: () => ({ style: { whiteSpace: 'nowrap' } }),
      render: (_, row) => <ValueCell row={row} field={f} />,
    })),
    {
      title: 'Source',
      key: 'source',
      width: 150,
      render: (_, row) => (
        <Space direction="vertical" size={4}>
          <Tag color={row.source === 'COMPANY' ? 'blue' : 'default'}>
            {row.source === 'COMPANY' ? 'Company' : 'Suggested'}
          </Tag>
          {Array.isArray(row.warnings) && row.warnings.length > 0 && (
            <Tag
              color="warning"
              icon={<WarningOutlined />}
              data-testid={`warning-${row.kind_code}`}
              title={row.warnings.map((w) => FIELD_LABEL[w] || w).join(', ')}
            >
              {row.warnings.map((w) => FIELD_LABEL[w] || w).join(', ')} off the suggestion
            </Tag>
          )}
        </Space>
      ),
    },
    {
      title: 'Actions',
      key: 'actions',
      align: 'right',
      fixed: 'right',
      render: (_, row) => (
        <Space wrap={false}>
          {canManage && (
            <Button size="small" icon={<EditOutlined />} onClick={() => openEdit(row)} data-testid={`edit-${row.kind_code}`}>
              Edit
            </Button>
          )}
          {canManage && row.company && (
            <Button
              size="small"
              icon={<UndoOutlined />}
              onClick={() => {
                setResetReason('');
                setResetting(row);
              }}
              data-testid={`reset-${row.kind_code}`}
            >
              Reset to suggestion
            </Button>
          )}
          <Button
            size="small"
            icon={<HistoryOutlined />}
            onClick={() => openHistory(row)}
            data-testid={`history-${row.kind_code}`}
          >
            History
          </Button>
        </Space>
      ),
    },
  ];

  if (loading) return <Spin />;

  return (
    <Card
      variant="borderless"
      title={
        <Space>
          <AuditOutlined style={{ color: token.colorPrimary }} />
          <span>Consultant rates</span>
        </Space>
      }
    >
      <Text type="secondary" style={{ display: 'block', marginBottom: 16 }}>
        The TDS rate and thresholds for payments to consultants and contractors, per payment kind. The app suggests the
        legal figure; the company may set its own. A rate below the suggestion or a threshold above it needs a reason,
        and every change is kept in the history. Salary TDS is not set here: it is worked out from each employee&apos;s tax
        declaration and switched on or off under Salary TDS.
      </Text>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
      <Table
        rowKey="kind_code"
        columns={columns}
        dataSource={rows}
        pagination={false}
        size="middle"
        scroll={{ x: 'max-content' }}
        data-testid="tds-rates-table"
      />

      <Drawer
        title={editing ? `Edit TDS values — ${editing.name}` : ''}
        open={Boolean(editing)}
        onClose={() => setEditing(null)}
        width={480}
        destroyOnClose
        extra={
          <Button type="primary" loading={saving} onClick={save} data-testid="btn-save-tds-rate">
            Save
          </Button>
        }
      >
        {editing && (
          <>
            <Text type="secondary" style={{ display: 'block', marginBottom: 16 }}>
              {[editing.act_section, actRef(editing)].filter(Boolean).join(', ')}
            </Text>
            {saveError && <Alert type="error" showIcon message={saveError} style={{ marginBottom: 16 }} />}
            {needsReason && (
              <Alert
                type="warning"
                showIcon
                data-testid="deviation-warning"
                message="These values depart from the suggestion"
                description={
                  <ul style={{ margin: 0, paddingLeft: 18 }}>
                    {deviations.map((d) => (
                      <li key={d.key}>{d.text}</li>
                    ))}
                  </ul>
                }
                style={{ marginBottom: 16 }}
              />
            )}
            <Form form={form} layout="vertical" preserve={false}>
              {fieldsFor(editing.threshold_rule).map((f) => (
                <Form.Item
                  key={f.key}
                  name={f.key}
                  label={`${f.label} (${f.kind === 'percent' ? '%' : '₹'})`}
                  extra={`Suggested ${formatValue(f, editing.suggested?.[f.key])}`}
                  rules={[{ required: true, message: `${f.label} is required` }]}
                >
                  <InputNumber
                    aria-label={f.label}
                    min={0}
                    max={f.kind === 'percent' ? 100 : undefined}
                    precision={2}
                    style={{ width: '100%' }}
                  />
                </Form.Item>
              ))}
              {needsReason && (
                <Form.Item
                  name="reason"
                  label="Reason"
                  rules={[
                    { required: true, whitespace: true, message: 'A reason is required for these values' },
                    { max: 500, message: 'The reason must be at most 500 characters' },
                  ]}
                >
                  <Input.TextArea aria-label="Reason" rows={3} maxLength={500} />
                </Form.Item>
              )}
            </Form>
          </>
        )}
      </Drawer>

      <Modal
        title={resetting ? `Reset ${resetting.name} to the suggestion?` : ''}
        open={Boolean(resetting)}
        onCancel={() => setResetting(null)}
        onOk={confirmReset}
        okText="Reset"
        okButtonProps={{ danger: true, loading: resetBusy, 'data-testid': 'btn-confirm-reset' }}
        destroyOnClose
      >
        <Text style={{ display: 'block', marginBottom: 12 }}>
          The company&apos;s values are removed and the suggested rate and thresholds apply again.
        </Text>
        <Input.TextArea
          aria-label="Reason for the reset (optional)"
          placeholder="Reason (optional)"
          rows={2}
          maxLength={500}
          value={resetReason}
          onChange={(e) => setResetReason(e.target.value)}
        />
      </Modal>

      <Drawer
        title={historyKind ? `History — ${historyKind.name}` : ''}
        open={Boolean(historyKind)}
        onClose={() => setHistoryKind(null)}
        width={520}
        destroyOnClose
      >
        {historyLoading && <Spin />}
        {!historyLoading && history.length === 0 && <Empty description="No changes yet" />}
        {!historyLoading && history.length > 0 && (
          <Timeline
            data-testid="tds-rate-history"
            items={history.map((h) => ({
              key: h.id,
              color: h.operation === 'RESET' ? 'orange' : h.below_suggestion ? 'gold' : 'blue',
              children: (
                <Space direction="vertical" size={2} style={{ width: '100%' }}>
                  <Space wrap>
                    <Tag color={h.operation === 'RESET' ? 'orange' : 'blue'}>
                      {h.operation === 'RESET' ? 'Reset' : 'Set'}
                    </Tag>
                    <Text strong>{formatDateTime(h.changed_at)}</Text>
                    <Text type="secondary">by {h.changed_by_name || 'an unknown user'}</Text>
                  </Space>
                  <HistoryChanges entry={h} />
                  {h.reason && (
                    <Text type="secondary" italic>
                      Reason: {h.reason}
                    </Text>
                  )}
                </Space>
              ),
            }))}
          />
        )}
      </Drawer>
    </Card>
  );
}
