import { useCallback, useEffect, useMemo, useState } from 'react';
import { Card, DatePicker, Select, Space, Table, Tabs, Tag, Typography, theme } from 'antd';
import { useNavigate, useSearchParams } from 'react-router-dom';
import dayjs from 'dayjs';
import { NotEntitled, useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { reviewService } from './reviewService.js';
import {
  DATE_FORMAT,
  STATUS_COLOR,
  STATUS_LABEL,
  formatHundredths,
  mondayOf,
  responseTotal,
} from '../timesheet/weekGrid.js';
import { formatDate, formatDateTime, statusLabel } from '@shared/ui/format.js';
import { buildReturnUrl, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { RangePicker } = DatePicker;

/** The server refuses DRAFT in a review list (`TimesheetReviewServiceImpl.java`, Filters.of). */
export const REVIEW_STATUSES = ['SUBMITTED', 'APPROVED', 'REJECTED'];
const PAGE_SIZE = 20;

const TABS = [
  { key: 'managed', label: 'My projects' },
  { key: 'team', label: 'My team' },
  { key: 'all', label: 'All' },
];

function defaultRange() {
  const end = dayjs();
  return [dayjs(mondayOf(end.subtract(21, 'day'))), end];
}

function parseDateParam(value) {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return null;
  const parsed = dayjs(value);
  return parsed.isValid() ? parsed : null;
}

/**
 * D-162 / D-163: keep the review filters (`tab`, date range, `status`, `projectId`, `employeeId`,
 * `page`) in the URL query so opening a timesheet and returning via "Back to review" restores the
 * exact filtered view.
 */
export function readReviewView(params, allowedTabs) {
  const defaultTab = allowedTabs[0]?.key;
  const tabParam = params.get('tab');
  const tab = allowedTabs.some((t) => t.key === tabParam) ? tabParam : defaultTab;

  const statusParam = params.get('status');
  const status = REVIEW_STATUSES.includes(statusParam) ? statusParam : 'SUBMITTED';

  const page = parsePositiveInt(params.get('page'), 1);

  const clearedRange = params.get('range') === 'none';
  const fromDate = parseDateParam(params.get('from'));
  const toDate = parseDateParam(params.get('to'));
  let range;
  if (clearedRange) {
    range = null;
  } else if (fromDate || toDate) {
    range = [fromDate, toDate];
  } else {
    range = defaultRange();
  }

  return {
    tab,
    range,
    hasCustomRange: clearedRange || Boolean(fromDate || toDate),
    status,
    projectId: tab === 'managed' ? params.get('projectId') || undefined : undefined,
    employeeId: params.get('employeeId') || undefined,
    page,
    focusId: params.get('focus') || null,
  };
}

/** Serialize review view into URL query params, omitting defaults on initial load. */
export function writeReviewView(view, defaultTab) {
  const next = {};
  if (view.tab && view.tab !== defaultTab) next.tab = view.tab;
  if (view.hasCustomRange) {
    if (view.range === null || (!view.range?.[0] && !view.range?.[1])) {
      next.range = 'none';
    } else {
      if (view.range?.[0]) next.from = view.range[0].format(DATE_FORMAT);
      if (view.range?.[1]) next.to = view.range[1].format(DATE_FORMAT);
    }
  }
  if (view.status && view.status !== 'SUBMITTED') next.status = view.status;
  if (view.tab === 'managed' && view.projectId) next.projectId = view.projectId;
  if (view.employeeId) next.employeeId = view.employeeId;
  if (view.page > 1) next.page = String(view.page);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

/** Timesheet review (W-48.3 §5): one tab per list the caller may see, shared filters, server paging. */
export function ReviewPage() {
  const { token } = theme.useToken();
  const canApprove = useCan('hrms.timesheet.approve');
  const canTeam = useCan('hrms.timesheet.read_team');
  const canAll = useCan('hrms.timesheet.read');
  const allowed = { managed: canApprove, team: canTeam, all: canAll };
  const tabs = TABS.filter((t) => allowed[t.key]);
  const defaultTab = tabs[0]?.key;
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();

  const view = readReviewView(params, tabs);
  const { tab, range, status, projectId, employeeId, page, focusId } = view;

  const setView = useCallback(
    (changes) => {
      const currentView = readReviewView(params, tabs);
      setParams(writeReviewView({ ...currentView, ...changes }, defaultTab), { replace: true });
    },
    [params, setParams, tabs, defaultTab]
  );

  const [data, setData] = useState({ content: [], total_elements: 0 });
  const [knownOptions, setKnownOptions] = useState({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, data.content);

  const current = TABS.find((t) => t.key === tab);
  const fromQuery = range?.[0] ? range[0].format(DATE_FORMAT) : undefined;
  const toQuery = range?.[1] ? range[1].format(DATE_FORMAT) : undefined;

  useEffect(() => {
    if (!current) return undefined;
    let live = true;
    const filters = {
      from: fromQuery,
      to: toQuery,
      status,
      projectId: current.key === 'managed' ? projectId : undefined,
      employeeId,
      page: page - 1,
      size: PAGE_SIZE,
    };
    setLoading(true);
    setError(null);
    reviewService[current.key](filters)
      .then((d) => {
        if (!live) return;
        const payload = d || { content: [], total_elements: 0 };
        setData(payload);
        // Remember seen project & employee labels per tab so selecting one filter doesn't wipe the other options.
        setKnownOptions((prev) => {
          const tabKnown = prev[current.key] || { projects: {}, employees: {} };
          const projects = { ...tabKnown.projects };
          const employees = { ...tabKnown.employees };
          for (const row of payload.content || []) {
            if (row.employee_id) employees[row.employee_id] = row.employee_name || row.employee_id;
            for (const p of row.projects || []) {
              if (p.project_id) projects[p.project_id] = p.project_name || p.project_id;
            }
          }
          return { ...prev, [current.key]: { projects, employees } };
        });
      })
      .catch(() => live && setError('Could not load timesheets.'))
      .finally(() => live && setLoading(false));
    return () => {
      live = false;
    };
  }, [current, fromQuery, toQuery, status, projectId, employeeId, page]);

  const { projectOptions, employeeOptions } = useMemo(() => {
    const tabKnown = knownOptions[current?.key] || { projects: {}, employees: {} };
    const projects = new Map(Object.entries(tabKnown.projects));
    const employees = new Map(Object.entries(tabKnown.employees));
    for (const row of data.content || []) {
      if (row.employee_id) employees.set(row.employee_id, row.employee_name || row.employee_id);
      for (const p of row.projects || []) {
        if (p.project_id) projects.set(p.project_id, p.project_name || p.project_id);
      }
    }
    if (projectId && !projects.has(projectId)) projects.set(projectId, projectId);
    if (employeeId && !employees.has(employeeId)) employees.set(employeeId, employeeId);
    return {
      projectOptions: [...projects].map(([value, label]) => ({ value, label })),
      employeeOptions: [...employees].map(([value, label]) => ({ value, label })),
    };
  }, [data, knownOptions, current?.key, projectId, employeeId]);

  if (tabs.length === 0) return <NotEntitled />;

  const columns = [
    {
      title: 'Employee',
      key: 'employee',
      render: (_, r) => <Typography.Text strong>{r.employee_name || r.employee_id}</Typography.Text>,
    },
    { title: 'Week', dataIndex: 'week_start_date', key: 'week', render: (d) => formatDate(d) },
    {
      title: 'Total hours',
      key: 'total',
      align: 'right',
      render: (_, r) => formatHundredths(responseTotal(r)),
    },
    {
      title: 'Status',
      key: 'status',
      render: (_, r) => <Tag color={STATUS_COLOR[r.status]}>{STATUS_LABEL[r.status] || statusLabel(r.status)}</Tag>,
    },
    {
      title: 'Projects',
      key: 'projects',
      render: (_, r) => (
        <Space wrap>
          {(r.projects || []).map((p) => (
            <Tag key={p.id} color={STATUS_COLOR[p.status]}>
              {p.project_name || p.project_id}: {STATUS_LABEL[p.status] || statusLabel(p.status)}
            </Tag>
          ))}
        </Space>
      ),
    },
    {
      title: 'Submitted at',
      key: 'submitted',
      render: (_, r) => formatDateTime(r.submitted_at),
    },
  ];

  const isManaged = current?.key === 'managed';

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title="Timesheet review"
          subtitle="Review and approve weekly employee timesheets with project cost allocations."
          count={data.total_elements != null ? String(data.total_elements) : undefined}
        />
        <Tabs
          activeKey={tab}
          onChange={(k) =>
            setView({
              tab: k,
              projectId: undefined,
              employeeId: undefined,
              page: 1,
              focusId: null,
            })
          }
          items={tabs.map((t) => ({ key: t.key, label: t.label }))}
        />
        <Space wrap style={{ marginBottom: token.margin }}>
          <RangePicker
            value={range}
            onChange={(nextRange) => setView({ range: nextRange, hasCustomRange: true, page: 1, focusId: null })}
          />
          <Select
            aria-label="Status"
            style={{ width: 160 }}
            value={status}
            onChange={(nextStatus) => setView({ status: nextStatus, page: 1, focusId: null })}
            options={REVIEW_STATUSES.map((s) => ({ value: s, label: STATUS_LABEL[s] }))}
          />
          {isManaged && (
            <Select
              aria-label="Project"
              placeholder="Any project"
              allowClear
              showSearch
              optionFilterProp="label"
              style={{ width: 220 }}
              value={projectId}
              onChange={(nextProject) => setView({ projectId: nextProject, page: 1, focusId: null })}
              options={projectOptions}
            />
          )}
          <Select
            aria-label="Employee"
            placeholder="Any employee"
            allowClear
            showSearch
            optionFilterProp="label"
            style={{ width: 220 }}
            value={employeeId}
            onChange={(nextEmployee) => setView({ employeeId: nextEmployee, page: 1, focusId: null })}
            options={employeeOptions}
          />
        </Space>
        {error && <Typography.Text type="danger">{error}</Typography.Text>}
        <Table
          className="saas-table"
          rowKey="id"
          loading={loading}
          columns={columns}
          dataSource={data.content || []}
          rowClassName={(r) => rowClassName(r)}
          onRow={(r) => ({
            onClick: () => {
              const from = buildReturnUrl('/hrms/timesheet-review', writeReviewView({ ...view, focusId: r.id }, defaultTab));
              navigate(`/hrms/timesheet-review/${r.id}`, { state: { from } });
            },
            style: { cursor: 'pointer' },
            'data-testid': `review-row-${r.id}`,
            ref: rowRefFor(r.id),
          })}
          pagination={{
            current: page,
            pageSize: PAGE_SIZE,
            total: data.total_elements || 0,
            showSizeChanger: false,
            onChange: (p) => setView({ page: p, focusId: null }),
          }}
        />
      </Card>
    </div>
  );
}
