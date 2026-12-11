import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Alert, Button, Card, DatePicker, Space, Table, Tag, Typography, theme } from 'antd';
import { CalendarOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { NotEntitled } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { timesheetService } from './timesheetService.js';
import {
  DATE_FORMAT,
  STATUS_COLOR,
  STATUS_LABEL,
  addWeeks,
  formatHundredths,
  mondayOf,
  responseTotal,
} from './weekGrid.js';
import { statusLabel } from '@shared/ui/format.js';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

/** The default range: the last 12 weeks, this one included (W-48.2 §3). */
function defaultRange() {
  const thisMonday = mondayOf(dayjs());
  return [dayjs(addWeeks(thisMonday, -11)), dayjs(thisMonday).add(6, 'day')];
}

export function readTimesheetListView(params) {
  const from = parseIsoDate(params.get('from'));
  const to = parseIsoDate(params.get('to'));
  const hasCustomRange = Boolean(from && to);
  return {
    range: hasCustomRange ? [from, to] : defaultRange(),
    hasCustomRange,
    page: parsePositiveInt(params.get('page'), 1),
    focusId: params.get('focus') || null,
  };
}

export function writeTimesheetListView(view) {
  const next = {};
  if (view.hasCustomRange && view.range?.[0] && view.range?.[1]) {
    next.from = view.range[0].format(DATE_FORMAT);
    next.to = view.range[1].format(DATE_FORMAT);
  }
  if (view.page > 1) next.page = String(view.page);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

/**
 * The caller's weeks, newest first, with each week's and each project's status (W-48.2 §5).
 */
export function TimesheetList() {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();

  const view = readTimesheetListView(searchParams);
  const { range, page, focusId } = view;
  const fromStr = range[0]?.format(DATE_FORMAT);
  const toStr = range[1]?.format(DATE_FORMAT);

  const setView = useCallback(
    (changes) => {
      const current = readTimesheetListView(searchParams);
      setSearchParams(writeTimesheetListView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [weeks, setWeeks] = useState([]);
  const [projectNames, setProjectNames] = useState({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [notEntitled, setNotEntitled] = useState(false);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, weeks);

  const load = useCallback(async (from, to) => {
    setLoading(true);
    setError(null);
    try {
      const data = await timesheetService.mine(from, to);
      setWeeks(Array.isArray(data) ? data : []);
    } catch (err) {
      setWeeks([]);
      if (err?.isModuleNotEntitled) setNotEntitled(true);
      setError(err?.message || 'Could not load your timesheets');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load(fromStr, toStr);
  }, [load, fromStr, toStr]);

  useEffect(() => {
    timesheetService
      .myProjects()
      .then((list) =>
        setProjectNames(Object.fromEntries((Array.isArray(list) ? list : []).map((p) => [p.id, p.name])))
      )
      .catch(() => setProjectNames({}));
  }, []);

  if (notEntitled) return <NotEntitled />;

  const columns = [
    {
      title: 'Week',
      dataIndex: 'week_start_date',
      key: 'week',
      render: (start, row) => (
        <Typography.Text strong>
          <Link
            to={`/hrms/timesheets/week/${start}`}
            state={{ from: buildReturnUrl('/hrms/timesheets', writeTimesheetListView({ ...view, focusId: row.id })) }}
          >
            {dayjs(start).format('D MMM YYYY')} – {dayjs(row.week_end_date || dayjs(start).add(6, 'day')).format('D MMM YYYY')}
          </Link>
        </Typography.Text>
      ),
    },
    {
      title: 'Total hours',
      key: 'total',
      render: (_, row) => formatHundredths(responseTotal(row)),
    },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (status) => <Tag color={STATUS_COLOR[status]}>{STATUS_LABEL[status] || statusLabel(status)}</Tag>,
    },
    {
      title: 'Projects',
      key: 'projects',
      render: (_, row) => (
        <Space size={4} wrap>
          {(row.projects || []).map((p) => (
            <Tag key={p.project_id} color={STATUS_COLOR[p.status]}>
              {projectNames[p.project_id] || 'Project'}: {STATUS_LABEL[p.status] || statusLabel(p.status)}
            </Tag>
          ))}
        </Space>
      ),
    },
  ];

  return (
    <Card variant="borderless" data-testid="timesheet-list">
      <PageHeader
        title="My timesheets"
        count={String(weeks.length)}
        actions={
          <Space align="center" wrap>
            <Button
              type="primary"
              icon={<CalendarOutlined />}
              onClick={() =>
                navigate(`/hrms/timesheets/week/${mondayOf(dayjs())}`, {
                  state: { from: buildReturnUrl('/hrms/timesheets', writeTimesheetListView(view)) },
                })
              }
            >
              Open this week
            </Button>
            <DatePicker.RangePicker
              value={range}
              allowClear={false}
              onChange={(value) => value && setView({ range: value, hasCustomRange: true, page: 1, focusId: null })}
            />
          </Space>
        }
      />

      {error && (
        <Alert type="error" showIcon message={error} style={{ marginBottom: token.margin }} />
      )}

      <Table
        rowKey="id"
        columns={columns}
        dataSource={weeks}
        loading={loading}
        rowClassName={(row) => rowClassName(row)}
        onRow={(row) => ({
          ref: rowRefFor(row.id),
        })}
        pagination={{
          current: page,
          pageSize: 20,
          onChange: (p) => setView({ page: p, focusId: null }),
        }}
        locale={{ emptyText: 'No timesheets in this range.' }}
      />
    </Card>
  );
}

export default TimesheetList;
