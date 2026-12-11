import { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Card, DatePicker, Drawer, Space, Table, Tag, Typography, theme } from 'antd';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { requestService } from './requestService.js';
import { OvertimeForm } from './OvertimeForm.jsx';
import { FMT, MAX_RANGE_DAYS, STATUS_COLOR, presets, spanDays } from './range.js';
import { formatDate, orEmpty, statusLabel } from '@shared/ui/format.js';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

function readMyOvertimeView(params) {
  const from = parseIsoDate(params.get('from'));
  const to = parseIsoDate(params.get('to'));
  return {
    range: from && to ? [from, to] : null,
    page: parsePositiveInt(params.get('page'), 1),
    focusId: params.get('focus') || null,
  };
}

function writeMyOvertimeView(view) {
  const next = {};
  if (view.range?.[0] && view.range?.[1]) {
    next.from = view.range[0].format(FMT);
    next.to = view.range[1].format(FMT);
  }
  if (view.page > 1) next.page = String(view.page);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

/** The caller's overtime requests and a form to ask for one (W-48.5 §5). */
export function MyOvertime() {
  const { token } = theme.useToken();
  const canRequest = useCan('hrms.overtime.request');
  const canReadAll = useCan('core.overtime.read');
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();

  const view = readMyOvertimeView(searchParams);
  const { range, page, focusId } = view;
  const fromStr = range?.[0] ? range[0].format(FMT) : null;
  const toStr = range?.[1] ? range[1].format(FMT) : null;

  const setView = useCallback(
    (changes) => {
      const current = readMyOvertimeView(searchParams);
      setSearchParams(writeMyOvertimeView({ ...current, ...changes }), { replace: true });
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
      const list = await requestService.myOvertime(from, to);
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
    { title: 'Date', dataIndex: 'overtimeDate', key: 'date', render: (d) => <Text strong>{formatDate(d)}</Text> },
    { title: 'Hours', dataIndex: 'hours', key: 'hours' },
    { title: 'Remarks', dataIndex: 'remarks', key: 'remarks', ellipsis: true, render: (v) => orEmpty(v) },
    { title: 'Status', key: 'status', render: (_, r) => <Tag color={STATUS_COLOR[r.status]}>{statusLabel(r.status)}</Tag> },
  ];

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title="Overtime requests"
          subtitle="Submit and monitor extra hours and overtime compensation claims."
          count={range ? String(rows.length) : undefined}
          actions={
            canRequest && (
              <Button type="primary" className="btn-spring" onClick={() => setOpen(true)}>
                New request
              </Button>
            )
          }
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
          {canReadAll && <Link to="/hrms/overtime-requests/all">Everyone&apos;s requests</Link>}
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
                const from = buildReturnUrl('/hrms/overtime-requests', writeMyOvertimeView({ ...view, focusId: r.id }));
                navigate(`/hrms/overtime-requests/${r.id}`, { state: { from } });
              },
              style: { cursor: 'pointer' },
              ref: rowRefFor(r.id),
            })}
            locale={{ emptyText: range ? 'No requests in this range' : 'Pick a range to load requests' }}
          />
        </Space>
        <Drawer title="New overtime request" open={open} onClose={() => setOpen(false)} destroyOnClose width={420}>
          <OvertimeForm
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
