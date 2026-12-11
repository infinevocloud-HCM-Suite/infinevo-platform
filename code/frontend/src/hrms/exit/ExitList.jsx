import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Button, Card, Segmented, Table, Typography, theme } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { exitService } from './exitService.js';
import { reasonLabel } from './exitLabels.js';
import { buildReturnUrl, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

const FILTERS = [
  { label: 'Open', value: 'open' },
  { label: 'Due to be marked as left', value: 'due' },
  { label: 'All', value: 'all' },
];

/**
 * Exits (W-103 §11): HR and the tenant admin see every exit, a manager their direct reports. "Due to be marked as
 * left" lists confirmed exits whose last working day has passed (W-103.3). A row opens the exit page.
 */
const VALID_FILTERS = ['open', 'due', 'all'];

export function readExitListView(params) {
  const filter = params.get('filter');
  return {
    filter: VALID_FILTERS.includes(filter) ? filter : 'open',
    page: parsePositiveInt(params.get('page'), 1),
    focusId: params.get('focus') || null,
  };
}

export function writeExitListView(view) {
  const next = {};
  if (view.filter && view.filter !== 'open') next.filter = view.filter;
  if (view.page > 1) next.page = String(view.page);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

export function ExitList() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const { token } = theme.useToken();
  const canManage = useCan('hrms.exit.manage');

  const view = readExitListView(searchParams);
  const { filter, page, focusId } = view;
  const setView = useCallback(
    (changes) => {
      const current = readExitListView(searchParams);
      setSearchParams(writeExitListView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, rows);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setRows(await exitService.list(filter));
    } catch (err) {
      setRows([]);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, [filter]);

  useEffect(() => {
    load();
  }, [load]);

  const columns = [
    {
      title: 'Employee',
      key: 'employee',
      render: (_, row) => (
        <span>
          <Text strong>{row.employeeName || EMPTY}</Text>
          {row.employeeNumber && <Text type="secondary"> ({row.employeeNumber})</Text>}
        </span>
      ),
    },
    { title: 'Reason', dataIndex: 'reason', key: 'reason', render: (r) => reasonLabel(r) },
    { title: 'Last working day', dataIndex: 'lastWorkingDay', key: 'lastWorkingDay', render: (d) => formatDate(d) },
    {
      title: 'Stage',
      key: 'status',
      render: (_, row) => (
        <span>
          <StatusTag status={row.status} />
          {row.dueToBeMarkedAsLeft && <Text type="warning">Due to be marked as left</Text>}
        </span>
      ),
    },
    {
      title: 'Clearance',
      key: 'clearance',
      render: (_, row) => (row.clearanceTotal > 0 ? `${row.clearanceDone} of ${row.clearanceTotal}` : EMPTY),
    },
    {
      title: 'Final settlement',
      dataIndex: 'settlementStatus',
      key: 'settlementStatus',
      render: (s) => (s ? <StatusTag status={s} /> : EMPTY),
    },
  ];

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG }}>
      <PageHeader
        title="Exits"
        subtitle="Resignations and other exits, from the notice to the last working day and the letters."
        count={loading ? undefined : rows.length}
        actions={
          canManage ? (
            <Button type="primary" icon={<PlusOutlined />} onClick={() => navigate('/hrms/exits/new')}>
              Record an exit
            </Button>
          ) : null
        }
      />
      <Card variant="borderless">
        <Segmented
          options={FILTERS}
          value={filter}
          onChange={(val) => setView({ filter: val, page: 1, focusId: null })}
          style={{ marginBottom: token.margin }}
          aria-label="Which exits"
        />
        {error ? (
          <LoadError title="Could not load the exits" error={error} onRetry={load} />
        ) : (
          <Table
            rowKey="id"
            loading={loading}
            columns={columns}
            dataSource={rows}
            rowClassName={(row) => rowClassName(row)}
            pagination={{
              current: page,
              pageSize: 20,
              hideOnSinglePage: true,
              onChange: (p) => setView({ page: p, focusId: null }),
            }}
            locale={{ emptyText: filter === 'due' ? 'Nobody is due to be marked as left.' : 'No exits.' }}
            onRow={(row) => ({
              onClick: () => {
                const from = buildReturnUrl('/hrms/exits', writeExitListView({ ...view, focusId: row.id }));
                navigate(`/hrms/exits/${encodeURIComponent(row.id)}`, { state: { from } });
              },
              style: { cursor: 'pointer' },
              ref: rowRefFor(row.id),
            })}
            scroll={{ x: 'max-content' }}
          />
        )}
      </Card>
    </div>
  );
}

export default ExitList;
