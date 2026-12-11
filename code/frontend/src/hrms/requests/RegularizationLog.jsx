import { useCallback, useEffect, useMemo, useState } from 'react';
import { Alert, Card, DatePicker, Select, Space, Table, Tag, Typography, theme } from 'antd';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { NotEntitled, useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { requestService } from './requestService.js';
import { FMT, MAX_RANGE_DAYS, STATUS_COLOR, presets, spanDays, stamp, timeOf } from './range.js';
import { formatDate, statusLabel } from '@shared/ui/format.js';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

const STATUS_VALUES = ['PENDING', 'APPROVED', 'REJECTED'];
const STATUSES = STATUS_VALUES.map((s) => ({ value: s, label: s }));

export function readRegularizationLogView(params) {
  const from = parseIsoDate(params.get('from'));
  const to = parseIsoDate(params.get('to'));
  const statusParam = params.get('status');
  return {
    range: from && to ? [from, to] : null,
    status: STATUS_VALUES.includes(statusParam) ? statusParam : undefined,
    employeeId: params.get('employeeId') || undefined,
    page: parsePositiveInt(params.get('page'), 1),
    focusId: params.get('focus') || null,
  };
}

export function writeRegularizationLogView(view) {
  const next = {};
  if (view.range?.[0] && view.range?.[1]) {
    next.from = view.range[0].format(FMT);
    next.to = view.range[1].format(FMT);
  }
  if (view.status) next.status = view.status;
  if (view.employeeId) next.employeeId = view.employeeId;
  if (view.page > 1) next.page = String(view.page);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

/** HR: everyone's regularization requests for a range (W-48.5 §5). */
export function RegularizationLog() {
  const { token } = theme.useToken();
  const canRead = useCan('core.attendance.read');
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();

  const view = readRegularizationLogView(searchParams);
  const { range, status, employeeId, page, focusId } = view;
  const fromStr = range?.[0] ? range[0].format(FMT) : null;
  const toStr = range?.[1] ? range[1].format(FMT) : null;

  const setView = useCallback(
    (changes) => {
      const current = readRegularizationLogView(searchParams);
      setSearchParams(writeRegularizationLogView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [rows, setRows] = useState([]);
  const [names, setNames] = useState({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, rows);

  const load = useCallback(async (from, to, st, emp) => {
    setLoading(true);
    setError(null);
    try {
      const data = await requestService.allRegularizations(from, to, st, emp);
      const list = Array.isArray(data) ? data : [];
      setRows(list);
      setNames((prev) => {
        const next = { ...prev };
        for (const x of list) if (x.employeeId) next[x.employeeId] = x.employeeName || x.employeeId;
        return next;
      });
    } catch (err) {
      setRows([]);
      setError(err?.message || 'Could not load requests');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (canRead && fromStr && toStr) load(fromStr, toStr, status, employeeId);
  }, [canRead, load, fromStr, toStr, status, employeeId]);

  const options = useMemo(
    () =>
      Object.entries(names)
        .map(([value, label]) => ({ value, label }))
        .sort((a, b) => a.label.localeCompare(b.label)),
    [names]
  );

  if (!canRead) return <NotEntitled />;

  const onRange = (value) => {
    if (!value || !value[0] || !value[1]) return;
    if (spanDays(value[0], value[1]) > MAX_RANGE_DAYS) {
      setError(`Pick at most ${MAX_RANGE_DAYS} days.`);
      return;
    }
    setView({ range: [value[0], value[1]], page: 1, focusId: null });
  };

  const columns = [
    { title: 'Employee', key: 'employee', render: (_, r) => <Text strong>{r.employeeName || r.employeeId}</Text> },
    { title: 'Date', dataIndex: 'date', key: 'date', render: (d) => formatDate(d) },
    { title: 'In', key: 'in', render: (_, r) => timeOf(r.inAt) },
    { title: 'Out', key: 'out', render: (_, r) => timeOf(r.outAt) },
    { title: 'Reason', dataIndex: 'reason', key: 'reason', ellipsis: true },
    { title: 'Status', key: 'status', render: (_, r) => <Tag color={STATUS_COLOR[r.status]}>{statusLabel(r.status)}</Tag> },
    { title: 'Decided at', key: 'decidedAt', render: (_, r) => stamp(r.decidedAt) },
  ];

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title="Everyone's regularizations"
          subtitle="Audit and manage all employee attendance regularization submissions."
          count={range ? String(rows.length) : undefined}
        />
        <Space direction="vertical" style={{ width: '100%' }}>
          <Space wrap>
            <DatePicker.RangePicker
              value={range}
              onChange={onRange}
              allowClear={false}
              aria-label="Range"
              placeholder={['Pick a range', `at most ${MAX_RANGE_DAYS} days`]}
              presets={presets}
              style={{ borderRadius: 8 }}
            />
            <Select
              allowClear
              placeholder="All statuses"
              style={{ minWidth: 160 }}
              options={STATUSES}
              value={status}
              onChange={(v) => setView({ status: v || undefined, page: 1, focusId: null })}
              aria-label="Status"
            />
            <Select
              allowClear
              showSearch
              optionFilterProp="label"
              placeholder="All employees"
              style={{ minWidth: 220 }}
              options={options}
              value={employeeId}
              onChange={(v) => setView({ employeeId: v || undefined, page: 1, focusId: null })}
              aria-label="Employee"
            />
          </Space>
          {error && <Alert type="error" message={error} showIcon style={{ marginBottom: token.margin }} />}
          <Table
            className="saas-table"
            rowKey="id"
            columns={columns}
            dataSource={rows}
            loading={loading}
            rowClassName={(r) => rowClassName(r)}
            pagination={{
              current: page,
              onChange: (p) => setView({ page: p, focusId: null }),
            }}
            onRow={(r) => ({
              onClick: () => {
                const from = buildReturnUrl(
                  '/hrms/regularizations/all',
                  writeRegularizationLogView({ ...view, focusId: r.id })
                );
                navigate(`/hrms/regularizations/${r.id}`, { state: { from } });
              },
              style: { cursor: 'pointer' },
              ref: rowRefFor(r.id),
            })}
            locale={{ emptyText: range ? 'No requests in this range' : 'Pick a range to load requests' }}
          />
        </Space>
      </Card>
    </div>
  );
}
