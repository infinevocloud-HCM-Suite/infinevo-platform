import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Card, DatePicker, Drawer, Space, Table, Tag, Typography, theme } from 'antd';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { requestService } from './requestService.js';
import { RegularizationForm } from './RegularizationForm.jsx';
import { FMT, MAX_RANGE_DAYS, STATUS_COLOR, presets, spanDays, stamp, timeOf } from './range.js';
import { formatDate, statusLabel } from '@shared/ui/format.js';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

function readMyRegularizationsView(params) {
  const from = parseIsoDate(params.get('from'));
  const to = parseIsoDate(params.get('to'));
  return {
    range: from && to ? [from, to] : null,
    page: parsePositiveInt(params.get('page'), 1),
    focusId: params.get('focus') || null,
  };
}

function writeMyRegularizationsView(view) {
  const next = {};
  if (view.range?.[0] && view.range?.[1]) {
    next.from = view.range[0].format(FMT);
    next.to = view.range[1].format(FMT);
  }
  if (view.page > 1) next.page = String(view.page);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

/** The caller's regularization requests, newest first, and a form to ask for one (W-48.5 §5). */
export function MyRegularizations() {
  const { token } = theme.useToken();
  const canMark = useCan('hrms.attendance.mark');
  const canReadAll = useCan('core.attendance.read');
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();

  const view = readMyRegularizationsView(searchParams);
  const { range, page, focusId } = view;
  const fromStr = range?.[0] ? range[0].format(FMT) : null;
  const toStr = range?.[1] ? range[1].format(FMT) : null;

  const setView = useCallback(
    (changes) => {
      const current = readMyRegularizationsView(searchParams);
      setSearchParams(writeMyRegularizationsView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [open, setOpen] = useState(false);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, rows);

  const load = useCallback(async (from, to) => {
    setLoading(true);
    setError(null);
    try {
      const data = await requestService.myRegularizations(from, to);
      const list = Array.isArray(data) ? [...data] : [];
      list.sort((a, b) => String(b.createdAt || '').localeCompare(String(a.createdAt || '')));
      setRows(list);
    } catch (err) {
      setRows([]);
      setError(err?.message || 'Could not load requests');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (fromStr && toStr) load(fromStr, toStr);
  }, [load, fromStr, toStr]);

  const onRange = (value) => {
    if (!value || !value[0] || !value[1]) return;
    if (spanDays(value[0], value[1]) > MAX_RANGE_DAYS) {
      setError(`Pick at most ${MAX_RANGE_DAYS} days.`);
      return;
    }
    setView({ range: [value[0], value[1]], page: 1, focusId: null });
  };

  const columns = [
    { title: 'Date', dataIndex: 'date', key: 'date', render: (d) => <Text strong>{formatDate(d)}</Text> },
    { title: 'In', key: 'in', render: (_, r) => timeOf(r.inAt) },
    { title: 'Out', key: 'out', render: (_, r) => timeOf(r.outAt) },
    { title: 'Reason', dataIndex: 'reason', key: 'reason', ellipsis: true },
    { title: 'Status', key: 'status', render: (_, r) => <Tag color={STATUS_COLOR[r.status]}>{statusLabel(r.status)}</Tag> },
    { title: 'Decided at', key: 'decidedAt', render: (_, r) => stamp(r.decidedAt) },
  ];

  const actions = (
    <Space>
      {canReadAll && <Link to="/hrms/regularizations/all">Everyone&apos;s requests</Link>}
      {canMark && (
        <Button type="primary" className="btn-spring" onClick={() => setOpen(true)}>
          New request
        </Button>
      )}
    </Space>
  );

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title="Regularizations"
          subtitle="Submit and track punch corrections, missed swipes, and attendance regularizations."
          count={range ? String(rows.length) : undefined}
          actions={actions}
        />
        <Space direction="vertical" style={{ width: '100%' }}>
          <DatePicker.RangePicker
            value={range}
            onChange={onRange}
            allowClear={false}
            aria-label="Range"
            placeholder={['Pick a range', `at most ${MAX_RANGE_DAYS} days`]}
            presets={presets}
            style={{ borderRadius: 8 }}
          />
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
                const from = buildReturnUrl('/hrms/regularizations', writeMyRegularizationsView({ ...view, focusId: r.id }));
                navigate(`/hrms/regularizations/${r.id}`, { state: { from } });
              },
              style: { cursor: 'pointer' },
              ref: rowRefFor(r.id),
            })}
            locale={{ emptyText: range ? 'No requests in this range' : 'Pick a range to load requests' }}
          />
        </Space>
        <Drawer title="New regularization" open={open} onClose={() => setOpen(false)} destroyOnClose width={420}>
          <RegularizationForm
            onSaved={() => {
              setOpen(false);
              if (fromStr && toStr) load(fromStr, toStr);
            }}
          />
        </Drawer>
      </Card>
    </div>
  );
}
