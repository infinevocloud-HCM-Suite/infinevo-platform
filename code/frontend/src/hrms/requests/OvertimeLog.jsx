import { useCallback, useEffect, useMemo, useState } from 'react';
import { Alert, Card, DatePicker, Select, Space, Table, Tag, Typography, theme } from 'antd';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { NotEntitled, useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { requestService } from './requestService.js';
import { FMT, MAX_RANGE_DAYS, STATUS_COLOR, presets, spanDays } from './range.js';
import { formatDate, formatMoney, formatMonth, humanize, statusLabel } from '@shared/ui/format.js';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

export function readOvertimeLogView(params) {
  const from = parseIsoDate(params.get('from'));
  const to = parseIsoDate(params.get('to'));
  return {
    range: from && to ? [from, to] : null,
    employeeId: params.get('employeeId') || undefined,
    page: parsePositiveInt(params.get('page'), 1),
    focusId: params.get('focus') || null,
  };
}

export function writeOvertimeLogView(view) {
  const next = {};
  if (view.range?.[0] && view.range?.[1]) {
    next.from = view.range[0].format(FMT);
    next.to = view.range[1].format(FMT);
  }
  if (view.employeeId) next.employeeId = view.employeeId;
  if (view.page > 1) next.page = String(view.page);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

/** HR: everyone's overtime requests for a range (W-68 §5). Amount shown as sent. */
export function OvertimeLog() {
  const { token } = theme.useToken();
  const canRead = useCan('core.overtime.read');
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();

  const view = readOvertimeLogView(searchParams);
  const { range, employeeId, page, focusId } = view;
  const fromStr = range?.[0] ? range[0].format(FMT) : null;
  const toStr = range?.[1] ? range[1].format(FMT) : null;

  const setView = useCallback(
    (changes) => {
      const current = readOvertimeLogView(searchParams);
      setSearchParams(writeOvertimeLogView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [rows, setRows] = useState([]);
  const [names, setNames] = useState({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, rows);

  const load = useCallback(async (from, to, emp) => {
    setLoading(true);
    setError(null);
    try {
      const data = await requestService.allOvertime(from, to, emp);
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
    if (canRead && fromStr && toStr) load(fromStr, toStr, employeeId);
  }, [canRead, load, fromStr, toStr, employeeId]);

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
    {
      title: 'Employee',
      key: 'employee',
      render: (_, r) => <Text strong>{r.employeeName || r.employeeId}</Text>,
    },
    { title: 'Date', dataIndex: 'overtimeDate', key: 'date', render: (d) => formatDate(d) },
    { title: 'Hours', dataIndex: 'hours', key: 'hours' },
    { title: 'Amount', dataIndex: 'amount', key: 'amount', render: (v) => formatMoney(v) },
    {
      title: 'Status',
      key: 'status',
      render: (_, r) => <Tag color={STATUS_COLOR[r.status]}>{statusLabel(r.status)}</Tag>,
    },
    { title: 'Source', dataIndex: 'source', key: 'source', render: (v) => humanize(v) },
    { title: 'Posted period', dataIndex: 'postedPeriod', key: 'postedPeriod', render: (v) => formatMonth(v) },
  ];

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title="Everyone's overtime"
          subtitle="Audit and manage all employee overtime submissions across the organization."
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
                const from = buildReturnUrl('/hrms/overtime-requests/all', writeOvertimeLogView({ ...view, focusId: r.id }));
                navigate(`/hrms/overtime-requests/${r.id}`, { state: { from } });
              },
              style: { cursor: 'pointer' },
              ref: rowRefFor(r.id),
            })}
            locale={{
              emptyText: range ? 'No requests in this range' : 'Pick a range to load requests',
            }}
          />
        </Space>
      </Card>
    </div>
  );
}
