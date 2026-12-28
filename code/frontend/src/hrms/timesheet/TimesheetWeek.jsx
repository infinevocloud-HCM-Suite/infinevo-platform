import { useCallback, useEffect, useMemo, useState } from 'react';
import PropTypes from 'prop-types';
import { Link, Navigate, useLocation, useNavigate, useParams } from 'react-router-dom';
import {
  Alert,
  Button,
  Card,
  DatePicker,
  Input,
  InputNumber,
  Popconfirm,
  Result,
  Select,
  Skeleton,
  Space,
  Table,
  Tag,
  Typography,
  theme,
} from 'antd';
import { DeleteOutlined, LeftOutlined, PlusOutlined, RightOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { NotEntitled, useCan } from '@shell/screens';
import { successMsg } from '@shared/ui/msgHelper.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { resolveBackTarget } from '@shared/ui/listView.js';
import { timesheetService } from './timesheetService.js';
import {
  DAY_LIMIT_HUNDREDTHS,
  STATUS_COLOR,
  STATUS_LABEL,
  addWeeks,
  dayTotals,
  emptyRow,
  formatHours,
  formatHundredths,
  gridTotal,
  isIsoDate,
  isMonday,
  mondayOf,
  projectStatuses,
  rowTotal,
  rowsFromResponse,
  toRequestBody,
  validate,
  weekDates,
} from './weekGrid.js';
import { statusLabel } from '@shared/ui/format.js';

const { Text, Title } = Typography;

const weekPath = (weekStart) => `/hrms/timesheets/week/${weekStart}`;

/**
 * D-157: Read-only card layout for locked (approved/submitted) timesheets.
 * Renders one card per project+task row with a vertical Day/Date/Hours/Description table,
 * matching the HR "Timesheet Details" view style.
 */
function LockedTimesheetView({ rows, dates, projectName, taskName, statuses, formatHours, formatHundredths, rowTotal, gridTotal }) {  const { token } = theme.useToken();

  const dayColumns = [
    {
      title: 'Day',
      dataIndex: 'day',
      key: 'day',
      width: 110,
      render: (val) => <Text strong style={{ textTransform: 'uppercase' }}>{val}</Text>,
    },
    {
      title: 'Date',
      dataIndex: 'date',
      key: 'date',
      width: 140,
      render: (val) => <Text type="secondary">{val}</Text>,
    },
    {
      title: 'Hours',
      dataIndex: 'hours',
      key: 'hours',
      width: 80,
      align: 'center',
      render: (val) => (
        <Text strong style={{ color: val === '-' ? token.colorTextDisabled : token.colorPrimary }}>
          {val}
        </Text>
      ),
    },
    {
      title: 'Description',
      dataIndex: 'description',
      key: 'description',
      render: (val) =>
        val ? (
          <Text style={{ wordBreak: 'break-word', whiteSpace: 'pre-wrap' }}>{val}</Text>
        ) : (
          <Text type="secondary">—</Text>
        ),
    },
  ];

  const totalHours = formatHundredths(gridTotal(rows));

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {rows.map((row) => {
        const proj = projectName(row.projectId);
        const task = taskName(row.projectId, row.taskId);
        const status = statuses[row.projectId];
        const tableData = dates.map((date) => {
          const cell = row.cells[date] || { hours: '', description: '' };
          const isWeekend = dayjs(date).day() === 0 || dayjs(date).day() === 6;
          const hoursVal =
            cell.hours !== '' && cell.hours != null
              ? formatHours(cell.hours, { keepZero: Boolean(cell.description) })
              : '-';
          return {
            key: date,
            day: dayjs(date).format('dddd'),
            date: dayjs(date).format('DD MMM YYYY'),
            hours: hoursVal,
            description: cell.description || '',
            isWeekend,
          };
        });

        return (
          <Card
            key={row.key}
            size="small"
            style={{ borderRadius: token.borderRadiusLG, border: `1px solid ${token.colorBorderSecondary}` }}
          >
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 12, flexWrap: 'wrap', gap: 8 }}>
              <Space size={8} wrap>
                <Title level={5} style={{ margin: 0 }}>{proj}</Title>
                {status && (
                  <Tag color={STATUS_COLOR[status.status]}>
                    {STATUS_LABEL[status.status] || statusLabel(status.status)}
                  </Tag>
                )}
              </Space>
              <Text type="secondary" style={{ fontWeight: 600 }}>Task: {task}</Text>
              <Text strong>Total: {formatHundredths(rowTotal(row))} hrs</Text>
            </div>
            <Table
              rowKey="key"
              size="small"
              columns={dayColumns}
              dataSource={tableData}
              pagination={false}
              rowClassName={(record) => record.isWeekend ? 'timesheet-locked-weekend-row' : ''}
              onRow={(record) => ({
                style: record.isWeekend
                  ? { background: token.colorBgLayout, color: token.colorTextSecondary }
                  : {},
              })}
            />
          </Card>
        );
      })}

      {/* Week total summary */}
      <div style={{
        display: 'flex',
        justifyContent: 'flex-end',
        padding: '12px 16px',
        background: token.colorBgContainer,
        border: `1px solid ${token.colorBorderSecondary}`,
        borderRadius: token.borderRadiusLG,
      }}>
        <Text strong style={{ fontSize: 16 }}>
          Total Hours for Week: <span style={{ color: token.colorPrimary, fontSize: 20 }}>{totalHours}</span>
        </Text>
      </div>
    </div>
  );
}

LockedTimesheetView.propTypes = {
  rows: PropTypes.array.isRequired,
  dates: PropTypes.array.isRequired,
  projectName: PropTypes.func.isRequired,
  taskName: PropTypes.func.isRequired,
  statuses: PropTypes.object.isRequired,
  formatHours: PropTypes.func.isRequired,
  formatHundredths: PropTypes.func.isRequired,
  rowTotal: PropTypes.func.isRequired,
  gridTotal: PropTypes.func.isRequired,
};

/** A rejected call as `{ message, fieldErrors }`, from the flattened envelope `apiClient` rejects with. */
function readError(err, fallback) {
  return {
    message: err?.message || fallback,
    fieldErrors: err?.fieldErrors || {},
    isModuleNotEntitled: Boolean(err?.isModuleNotEntitled),
  };
}

/**
 * One week of the caller's timesheet as a grid (W-48.2 §5): rows are project → task, columns Monday to Sunday.
 * Create, edit and view are this one screen (§13 decision 1). A non-Monday date in the URL goes to its Monday.
 */
export function TimesheetWeek() {
  const { weekStart } = useParams();
  if (!isIsoDate(weekStart)) {
    return <Navigate to={weekPath(mondayOf(dayjs()))} replace />;
  }
  if (!isMonday(weekStart)) {
    return <Navigate to={weekPath(mondayOf(weekStart))} replace />;
  }
  return <WeekGrid key={weekStart} weekStart={weekStart} />;
}

function WeekGrid({ weekStart }) {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const location = useLocation();
  const backTo = resolveBackTarget(location.state?.from, ['/hrms/timesheets'], '/hrms/timesheets');
  const canSubmit = useCan('hrms.timesheet.submit');
  const dates = useMemo(() => weekDates(weekStart), [weekStart]);

  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [timesheet, setTimesheet] = useState(null);
  const [rows, setRows] = useState([]);
  const [projects, setProjects] = useState([]);
  const [tasksByProject, setTasksByProject] = useState({});
  const [currentEmployee, setCurrentEmployee] = useState(null);
  const [busy, setBusy] = useState(false);
  const [problems, setProblems] = useState(null); // { message, list: string[] }
  const [addProject, setAddProject] = useState(null);
  const [addTask, setAddTask] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const [week, mine, empProfile] = await Promise.all([
        timesheetService.week(weekStart),
        timesheetService.myProjects(),
        timesheetService.myProfile ? timesheetService.myProfile().catch(() => null) : Promise.resolve(null),
      ]);
      const projectList = Array.isArray(mine) ? mine : [];
      const ids = [
        ...new Set([
          ...projectList.map((p) => p.id),
          ...((week && week.projects) || []).map((p) => p.project_id),
        ]),
      ];
      const lists = await Promise.all(
        ids.map((id) => timesheetService.tasks(id).catch(() => []))
      );
      setProjects(projectList);
      setTasksByProject(Object.fromEntries(ids.map((id, i) => [id, Array.isArray(lists[i]) ? lists[i] : []])));
      setCurrentEmployee(empProfile);
      setTimesheet(week);
      setRows(rowsFromResponse(week));
    } catch (err) {
      setLoadError(readError(err, 'Could not load this week'));
    } finally {
      setLoading(false);
    }
  }, [weekStart]);

  useEffect(() => {
    load();
  }, [load]);

  const statuses = useMemo(() => projectStatuses(timesheet), [timesheet]);
  const weekStatus = timesheet?.status || 'NOT_STARTED';
  const mode = !timesheet
    ? 'new'
    : timesheet.status === 'DRAFT'
      ? 'draft'
      : timesheet.status === 'REJECTED'
        ? 'rejected'
        : 'locked';
  const rejectedIds = Object.keys(statuses).filter((id) => statuses[id].status === 'REJECTED');

  const isEditable = (projectId) => {
    if (!canSubmit) return false;
    if (mode === 'new' || mode === 'draft') return true;
    if (mode === 'rejected') return statuses[projectId]?.status === 'REJECTED';
    return false;
  };
  const anyEditable = canSubmit && (mode === 'new' || mode === 'draft' || mode === 'rejected');

  // A task's own project_name (W-48.1) when the server sends it, else the name from /projects/mine.
  const projectName = (projectId) => {
    const fromTask = (tasksByProject[projectId] || []).find((t) => t.project_name)?.project_name;
    return fromTask || projects.find((p) => p.id === projectId)?.name || 'Unknown project';
  };
  const taskName = (projectId, taskId) =>
    (tasksByProject[projectId] || []).find((t) => t.id === taskId)?.title || 'Unknown task';

  const live = validate(weekStart, rows);
  const totals = dayTotals(rows, dates);

  const apply = (saved) => {
    setTimesheet(saved);
    setRows(rowsFromResponse(saved));
  };

  const updateCell = (key, date, patch) => {
    setRows((current) =>
      current.map((row) =>
        row.key === key
          ? {
              ...row,
              cells: {
                ...row.cells,
                [date]: { hours: '', description: '', ...row.cells[date], ...patch },
              },
            }
          : row
      )
    );
  };

  const check = (onlyEditable) => {
    const result = validate(weekStart, rows, {
      assignedProjectIds: onlyEditable ? undefined : projects.map((p) => p.id),
    });
    if (!result.ok) {
      setProblems({ message: 'Fix these before sending', list: result.errors });
      return false;
    }
    return true;
  };

  const fail = (err, fallback) => {
    const { message, fieldErrors } = readError(err, fallback);
    setProblems({
      message,
      list: Object.entries(fieldErrors).map(([field, reason]) => `${field}: ${reason}`),
    });
  };

  /** Saves the grid: POST on the first save, PUT on a draft. Returns the saved week, or null. */
  const persist = async () => {
    if (!check(false)) return null;
    const body = toRequestBody(weekStart, rows);
    const saved = timesheet
      ? await timesheetService.replace(timesheet.id, body)
      : await timesheetService.create(body);
    apply(saved);
    return saved;
  };

  const run = async (action, fallback) => {
    setBusy(true);
    setProblems(null);
    try {
      await action();
    } catch (err) {
      fail(err, fallback);
    } finally {
      setBusy(false);
    }
  };

  const handleSave = () =>
    run(async () => {
      const saved = await persist();
      if (saved) successMsg('Draft saved');
    }, 'Could not save the week');

  // Submit always saves first, so an unsaved edit is never left behind (§9).
  const handleSubmit = () =>
    run(async () => {
      const saved = await persist();
      if (!saved) return;
      const submitted = await timesheetService.submit(saved.id);
      apply(submitted);
      successMsg('Week submitted for approval');
    }, 'Could not submit the week');

  // A resubmit sends the rejected projects only (W-42-3-timesheet-submit-approve.md §4).
  const handleResubmit = () =>
    run(async () => {
      if (!check(true)) return;
      const body = toRequestBody(weekStart, rows, { onlyProjects: rejectedIds });
      if (body.projects.length === 0) {
        setProblems({ message: 'Enter hours on the rejected projects before resubmitting', list: [] });
        return;
      }
      const saved = await timesheetService.replace(timesheet.id, body);
      apply(saved);
      successMsg('Rejected projects resubmitted');
    }, 'Could not resubmit the week');

  const handleDelete = () =>
    run(async () => {
      await timesheetService.remove(timesheet.id);
      setTimesheet(null);
      setRows([]);
      successMsg('Draft deleted');
    }, 'Could not delete the draft');

  const handleAddRow = (projectId, taskId) => {
    if (!projectId || !taskId) return;
    // A task may be added again: legacy HRMS kept a row per piece of work, each with its own description.
    setRows((current) => [...current, emptyRow(projectId, taskId, current)]);
    setAddTask(null);
  };

  if (loading) {
    return (
      <Card data-testid="timesheet-week-loading">
        <Skeleton active paragraph={{ rows: 8 }} />
      </Card>
    );
  }
  if (loadError) {
    if (loadError.isModuleNotEntitled) return <NotEntitled />;
    return (
      <Result
        status="error"
        title="Could not load this week"
        subTitle={loadError.message}
        extra={
          <Button type="primary" onClick={load}>
            Retry
          </Button>
        }
      />
    );
  }

  const addableProjects = (mode === 'rejected'
    ? rejectedIds.map((id) => ({ id, name: projectName(id) }))
    : projects
  ).map((p) => ({ value: p.id, label: p.name || projectName(p.id) }));
  const currentEmployeeId = currentEmployee?.id || timesheet?.employee_id || null;
  // Pre-select: the first project and its first task are chosen until the employee picks others, so the
  // pickers never look empty or switched off and "Add row" works with one click.
  const selectedProject = addableProjects.some((o) => o.value === addProject)
    ? addProject
    : addableProjects[0]?.value ?? null;
  const projectTasks = tasksByProject[selectedProject] || [];
  const addableTasks = projectTasks
    .filter((t) => {
      if (!currentEmployeeId) return true;
      // Filter tasks assigned to the current employee, or general unassigned tasks
      return !t.assignee_employee_id || t.assignee_employee_id === currentEmployeeId;
    })
    .map((t) => ({
      value: t.id,
      label: t.title,
    }));
  const selectedTask = addableTasks.some((o) => o.value === addTask) ? addTask : addableTasks[0]?.value ?? null;

  const dayColumns = dates.map((date) => {
    const isWeekend = dayjs(date).day() === 0 || dayjs(date).day() === 6;
    return {
      title: (
        <span
          data-testid={`day-header-${date}`}
          className={`timesheet-day-header ${isWeekend ? 'timesheet-day-header-weekend' : 'timesheet-day-header-workday'}`}
          style={isWeekend ? { color: token.colorTextSecondary, fontWeight: 600 } : undefined}
        >
          {dayjs(date).format('ddd DD/MM')}
        </span>
      ),
      key: date,
      width: 145,
      render: (_, row) => {
        const cell = row.cells[date] || { hours: '', description: '' };
        const editable = isEditable(row.projectId);
        const label = `${projectName(row.projectId)} ${taskName(row.projectId, row.taskId)} ${date}`;
        const hoursInvalid =
          Boolean(live.cellErrors[`${row.key}|${date}`]) || totals[date] > DAY_LIMIT_HUNDREDTHS;
        const descInvalid = Boolean(live.cellErrors[`${row.key}|${date}|desc`]);
        return (
          <div
            data-testid={`day-box-${date}`}
            className={`timesheet-day-box ${isWeekend ? 'timesheet-day-box-weekend' : 'timesheet-day-box-workday'}`}
            style={{
              backgroundColor: isWeekend ? token.colorBgLayout : token.colorBgContainer,
              borderColor: isWeekend ? token.colorBorderSecondary : token.colorBorder,
            }}
          >
            {editable ? (
              <InputNumber
                aria-label={`Hours ${label}`}
                stringMode
                min="0"
                max="24"
                step="0.25"
                precision={2}
                value={cell.hours === '' ? null : cell.hours}
                status={hoursInvalid ? 'error' : undefined}
                className="timesheet-input-hours"
                placeholder="0"
                onChange={(value) => updateCell(row.key, date, { hours: value ?? '' })}
              />
            ) : (
              <div style={{ textAlign: 'center', padding: '4px 0' }}>
                <Text strong type={hoursInvalid ? 'danger' : undefined}>{formatHours(cell.hours)}</Text>
              </div>
            )}
            {editable ? (
              <Input.TextArea
                aria-label={`Description ${label}`}
                placeholder="Description"
                rows={2}
                maxLength={500}
                value={cell.description || ''}
                status={descInvalid ? 'error' : undefined}
                className="timesheet-input-desc"
                onChange={(e) => updateCell(row.key, date, { description: e.target.value })}
              />
            ) : (
              cell.description ? (
                <Text type="secondary" style={{ fontSize: 12, display: 'block', whiteSpace: 'pre-wrap', padding: '0 4px' }}>
                  {cell.description}
                </Text>
              ) : null
            )}
          </div>
        );
      },
    };
  });

  const columns = [
    {
      title: 'Project',
      key: 'project',
      render: (_, row) => (
        <Space size={4} wrap>
          <span>{projectName(row.projectId)}</span>
          {statuses[row.projectId] && (
            <Tag color={STATUS_COLOR[statuses[row.projectId].status]}>
              {STATUS_LABEL[statuses[row.projectId].status] || statusLabel(statuses[row.projectId].status)}
            </Tag>
          )}
        </Space>
      ),
    },
    { title: 'Task', key: 'task', render: (_, row) => taskName(row.projectId, row.taskId) },
    ...dayColumns,
    {
      title: 'Total',
      key: 'total',
      render: (_, row) => <Text strong>{formatHundredths(rowTotal(row))}</Text>,
    },
  ];
  if (anyEditable) {
    columns.push({
      title: 'Actions',
      key: 'remove',
      render: (_, row) =>
        isEditable(row.projectId) ? (
          <Button
            type="text"
            danger
            icon={<DeleteOutlined />}
            aria-label={`Remove ${projectName(row.projectId)} ${taskName(row.projectId, row.taskId)}`}
            onClick={() => setRows((current) => current.filter((r) => r.key !== row.key))}
          />
        ) : null,
    });
  }

  const summary = () => (
    <Table.Summary.Row className="timesheet-summary-row">
      <Table.Summary.Cell index={0} colSpan={2}>
        <div style={{ padding: '6px 8px', fontWeight: 700, color: token.colorText }}>Day total</div>
      </Table.Summary.Cell>
      {dates.map((date, i) => (
        <Table.Summary.Cell index={i + 2} key={date}>
          <div className="timesheet-day-total-pill">
            <Text
              strong
              type={totals[date] > DAY_LIMIT_HUNDREDTHS ? 'danger' : undefined}
              data-testid={`day-total-${date}`}
            >
              {formatHundredths(totals[date])}
            </Text>
          </div>
        </Table.Summary.Cell>
      ))}
      <Table.Summary.Cell index={9}>
        <div className="timesheet-week-total-badge">
          <span>Total:</span>
          <Text strong data-testid="week-total">{formatHundredths(gridTotal(rows))}</Text>
        </div>
      </Table.Summary.Cell>
      {anyEditable && <Table.Summary.Cell index={10} />}
    </Table.Summary.Row>
  );

  return (
    <Card variant="borderless" data-testid="timesheet-week">
      <PageHeader
        title={mode === 'new' ? 'Add New Timesheet' : 'Timesheet'}
        onBack={() => navigate(backTo)}
        backLabel="All weeks"
        actions={
          <Space>
            <Tag color={STATUS_COLOR[weekStatus]} data-testid="week-status">
              {STATUS_LABEL[weekStatus] || weekStatus}
            </Tag>
            <Link to={backTo}>All weeks</Link>
          </Space>
        }
      />

      {currentEmployee?.employeeNumber && (
        <div style={{ marginBottom: 16 }}>
          <Space align="center">
            <Text type="secondary" style={{ fontWeight: 600 }}>Employee ID:</Text>
            <Input
              readOnly
              value={currentEmployee.employeeNumber}
              className="timesheet-emp-pill"
              style={{ width: 110 }}
            />
          </Space>
        </div>
      )}

      <Space align="center" wrap style={{ marginBottom: 16, display: 'flex' }}>
        <Button
          icon={<LeftOutlined />}
          aria-label="Previous week"
          onClick={() => navigate(weekPath(addWeeks(weekStart, -1)), { state: location.state })}
        />
        <DatePicker
          value={dayjs(weekStart)}
          allowClear={false}
          format="[Week of] D MMM YYYY"
          disabledDate={(d) => d.day() !== 1}
          onChange={(d) => d && navigate(weekPath(mondayOf(d)), { state: location.state })}
        />
        <Button
          icon={<RightOutlined />}
          aria-label="Next week"
          onClick={() => navigate(weekPath(addWeeks(weekStart, 1)), { state: location.state })}
        />
      </Space>

      {mode === 'locked' && (
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 16 }}
          message={
            weekStatus === 'APPROVED'
              ? 'This week is approved and can no longer be changed.'
              : 'This week has been submitted for approval and is read-only.'
          }
        />
      )}

      {rejectedIds.map((id) => (
        <Alert
          key={id}
          type="warning"
          showIcon
          style={{ marginBottom: 8 }}
          message={`${projectName(id)} was rejected`}
          description={statuses[id].rejectionReason || 'No reason was given.'}
          data-testid={`rejected-${id}`}
        />
      ))}

      {problems && (
        <Alert
          type="error"
          showIcon
          closable
          onClose={() => setProblems(null)}
          style={{ marginBottom: 16 }}
          message={problems.message}
          description={
            problems.list.length > 0 ? (
              <ul style={{ margin: 0, paddingLeft: 20 }}>
                {problems.list.map((p) => (
                  <li key={p}>{p}</li>
                ))}
              </ul>
            ) : undefined
          }
          data-testid="timesheet-problems"
        />
      )}

      <Card variant="borderless" className="saas-card saas-page-container">
        {mode === 'locked' ? (
          rows.length === 0 ? (
            <Text type="secondary">No hours logged this week.</Text>
          ) : (
            <LockedTimesheetView
              rows={rows}
              dates={dates}
              projectName={projectName}
              taskName={taskName}
              statuses={statuses}
              formatHours={formatHours}
              formatHundredths={formatHundredths}
              rowTotal={rowTotal}
              gridTotal={gridTotal}
            />
          )
        ) : (
          <Table
            rowKey="key"
            size="small"
            columns={columns}
            dataSource={rows}
            pagination={false}
            scroll={{ x: 'max-content' }}
            summary={summary}
            locale={{ emptyText: anyEditable ? 'No rows yet. Add a project and task below.' : 'No hours this week.' }}
          />
        )}

        {anyEditable && (
          <Space wrap style={{ marginTop: 16 }}>
            <Text strong>Project</Text>
            <Select
              aria-label="Project"
              placeholder={addableProjects.length ? 'Choose a project' : 'No project assigned'}
              style={{ width: 260 }}
              value={selectedProject}
              options={addableProjects}
              notFoundContent="You are not on any project yet. Ask your manager to add you."
              onChange={(value) => {
                setAddProject(value);
                setAddTask(null);
              }}
            />
            <Text strong>Task</Text>
            <Select
              aria-label="Task"
              placeholder={selectedProject ? 'Choose a task' : 'Choose a project first'}
              style={{ width: 260 }}
              value={selectedTask}
              options={addableTasks}
              notFoundContent="This project has no task you can log time on."
              onChange={setAddTask}
            />
            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={() => handleAddRow(selectedProject, selectedTask)}
              disabled={!selectedProject || !selectedTask}
            >
              Add row
            </Button>
          </Space>
        )}
        {anyEditable && !addableProjects.length && (
          <Alert
            style={{ marginTop: 12 }}
            type="info"
            showIcon
            message="You are not on any project yet, so there is nothing to log time against. Ask your manager to add you to a project."
          />
        )}

        {anyEditable && (
          <Space wrap style={{ marginTop: 16, display: 'flex', justifyContent: 'flex-end' }}>
            <Button onClick={() => navigate(backTo)} disabled={busy}>
              Cancel
            </Button>
            {mode === 'draft' && (
              <Popconfirm
                title="Delete this draft week?"
                okText="Yes"
                cancelText="No"
                onConfirm={handleDelete}
                disabled={busy}
              >
                <Button danger disabled={busy}>
                  Delete draft
                </Button>
              </Popconfirm>
            )}
            {mode !== 'rejected' && (
              <Button onClick={handleSave} loading={busy}>
                Save draft
              </Button>
            )}
            {mode !== 'rejected' && (
              <Popconfirm
                title="Submit this week for approval? It cannot be changed afterwards."
                okText="Yes"
                cancelText="No"
                onConfirm={handleSubmit}
                disabled={busy}
              >
                <Button type="primary" disabled={busy}>
                  Submit
                </Button>
              </Popconfirm>
            )}
            {mode === 'rejected' && (
              <Popconfirm
                title="Resubmit the rejected projects for approval?"
                okText="Yes"
                cancelText="No"
                onConfirm={handleResubmit}
                disabled={busy}
              >
                <Button type="primary" disabled={busy}>
                  Resubmit
                </Button>
              </Popconfirm>
            )}
          </Space>
        )}
        {live.errors.length > 0 && Object.keys(live.dayErrors).length > 0 && (
          <Text type="danger" style={{ display: 'block', marginTop: 8 }}>
            {Object.values(live.dayErrors).join(' ')}
          </Text>
        )}
      </Card>
    </Card>
  );
}

WeekGrid.propTypes = {
  weekStart: PropTypes.string.isRequired,
};

export default TimesheetWeek;
