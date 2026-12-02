import PropTypes from 'prop-types';
import { useNavigate } from 'react-router-dom';
import { Card, Col, Divider, Empty, Row, Typography, theme } from 'antd';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Legend,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { chartColors } from '@shared/ui/chartColors.js';
import { hmm } from '../attendance/format.js';
import { formatFullDayHours } from './HrmsKpiRow.jsx';
import { LeaveBalanceBars } from './LeaveBalanceBars.jsx';

const { Text } = Typography;

function toNum(value) {
  const n = Number(value);
  return Number.isFinite(n) ? n : 0;
}

function parseUtcDay(isoDate) {
  if (typeof isoDate !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(isoDate)) return null;
  return Date.parse(`${isoDate}T00:00:00Z`);
}

/**
 * Project progress bar colour per W-122 §3:
 * red when `end_date < as_of` and `progress < 100`;
 * amber when `end_date` is within 7 days of `as_of` and `progress < 100`;
 * green otherwise.
 */
export function projectBarColor(endDate, progress, asOf, colors) {
  if (!endDate || !asOf || toNum(progress) >= 100) return colors.positive;
  const endMs = parseUtcDay(endDate);
  const asOfMs = parseUtcDay(asOf);
  if (endMs === null || asOfMs === null) return colors.positive;
  const daysUntilEnd = Math.round((endMs - asOfMs) / 86400000);
  if (daysUntilEnd < 0) return colors.danger;
  if (daysUntilEnd <= 7) return colors.warning;
  return colors.positive;
}

export function TodayHoursRing({ today }) {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const colors = chartColors(token);
  if (!today) return null;

  const worked = Math.max(0, today.worked_minutes ?? 0);
  const fullDay = Math.max(1, today.full_day_minutes ?? 540);
  const remaining = Math.max(0, fullDay - worked);
  const slices = [
    { name: 'Worked', value: worked, color: worked >= fullDay ? colors.positive : colors.primary },
    { name: 'Remaining', value: remaining, color: colors.muted },
  ];
  const openAttendance = () => navigate('/hrms/attendance');

  return (
    <Col xs={24} lg={12}>
      <Card
        variant="borderless"
        size="small"
        title="Today's hours"
        extra={<Text type="secondary">{`Full day: ${formatFullDayHours(today.full_day_minutes)} h`}</Text>}
        data-testid="chart-today-hours"
      >
        <div style={{ width: '100%', minHeight: 220 }}>
          <ResponsiveContainer width="100%" height={220}>
            <PieChart>
              <Pie
                data={slices}
                dataKey="value"
                nameKey="name"
                cx="50%"
                cy="50%"
                innerRadius={52}
                outerRadius={78}
                cursor="pointer"
                onClick={openAttendance}
              >
                {slices.map((s) => (
                  <Cell key={s.name} fill={s.color} />
                ))}
              </Pie>
              <Tooltip formatter={(v) => `${hmm(v)} h`} />
              <Legend />
            </PieChart>
          </ResponsiveContainer>
        </div>
        <Text type="secondary" style={{ display: 'block', textAlign: 'center', fontSize: 12 }}>
          {`${hmm(worked)} / ${formatFullDayHours(today.full_day_minutes)} h`}
        </Text>
      </Card>
    </Col>
  );
}

TodayHoursRing.propTypes = {
  today: PropTypes.shape({
    worked_minutes: PropTypes.number,
    full_day_minutes: PropTypes.number,
  }),
};

export function TasksDonutChart({ tasks }) {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const colors = chartColors(token);
  if (!tasks) return null;

  const byStatus = tasks.by_status ?? {};
  const overdue = tasks.overdue ?? 0;
  const slices = [
    { name: 'To do', value: byStatus.TODO ?? 0, color: colors.muted },
    { name: 'In progress', value: byStatus.IN_PROGRESS ?? 0, color: colors.primary },
    { name: 'In review', value: byStatus.IN_REVIEW ?? 0, color: colors.positive },
  ];
  const hasTasks = slices.some((s) => s.value > 0);
  const openWork = () => navigate('/hrms/my-work');

  return (
    <Col xs={24} lg={12}>
      <Card
        variant="borderless"
        size="small"
        title="Open tasks"
        extra={
          <Text style={{ color: overdue > 0 ? colors.danger : colors.muted }}>
            {`${overdue} overdue`}
          </Text>
        }
        data-testid="chart-tasks-donut"
      >
        {!hasTasks ? (
          <Empty description="No open tasks" />
        ) : (
          <div style={{ width: '100%', minHeight: 240 }}>
            <ResponsiveContainer width="100%" height={240}>
              <PieChart>
                <Pie
                  data={slices}
                  dataKey="value"
                  nameKey="name"
                  cx="50%"
                  cy="50%"
                  innerRadius={52}
                  outerRadius={78}
                  cursor="pointer"
                  onClick={openWork}
                >
                  {slices.map((s) => (
                    <Cell key={s.name} fill={s.color} />
                  ))}
                </Pie>
                <Tooltip />
                <Legend />
              </PieChart>
            </ResponsiveContainer>
          </div>
        )}
      </Card>
    </Col>
  );
}

TasksDonutChart.propTypes = {
  tasks: PropTypes.shape({
    open: PropTypes.number,
    overdue: PropTypes.number,
    by_status: PropTypes.object,
  }),
};

export function TimesheetWeekBars({ timesheets }) {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const colors = chartColors(token);
  if (!timesheets) return null;

  const rows = [
    timesheets.last_week && {
      label: 'Last week',
      hours: toNum(timesheets.last_week.hours),
      weekStart: timesheets.last_week.week_start,
      color: colors.muted,
    },
    timesheets.this_week && {
      label: 'This week',
      hours: toNum(timesheets.this_week.hours),
      weekStart: timesheets.this_week.week_start,
      color: colors.primary,
    },
  ].filter(Boolean);

  const openWeek = (entry) => {
    const weekStart = entry?.weekStart ?? entry?.payload?.weekStart;
    if (weekStart) navigate(`/hrms/timesheets/week/${weekStart}`);
  };

  return (
    <Col xs={24} lg={12}>
      <Card variant="borderless" size="small" title="Timesheet hours" data-testid="chart-timesheet-bars">
        {rows.length === 0 ? (
          <Empty description="No timesheet data" />
        ) : (
          <div style={{ width: '100%', minHeight: 240 }}>
            <ResponsiveContainer width="100%" height={240}>
              <BarChart data={rows} onClick={(state) => openWeek(state?.activePayload?.[0])}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="label" />
                <YAxis />
                <Tooltip formatter={(v) => `${v} h`} />
                <Bar dataKey="hours" name="Hours" cursor="pointer" onClick={openWeek}>
                  {rows.map((r) => (
                    <Cell key={r.label} fill={r.color} />
                  ))}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        )}
      </Card>
    </Col>
  );
}

TimesheetWeekBars.propTypes = {
  timesheets: PropTypes.shape({
    this_week: PropTypes.object,
    last_week: PropTypes.object,
  }),
};

export function ProjectProgressBars({ title, items, asOf, onOpenProject, testId }) {
  const { token } = theme.useToken();
  const colors = chartColors(token);

  const bars = (items ?? []).map((p) => ({
    projectId: p.project_id,
    name: p.name,
    progress: toNum(p.progress),
    color: projectBarColor(p.end_date, p.progress, asOf, colors),
  }));

  const handleSelect = (entry) => {
    const payload = entry?.payload ?? entry;
    if (payload?.projectId) onOpenProject(payload);
  };

  return (
    <Col xs={24} lg={12}>
      <Card variant="borderless" size="small" title={title} data-testid={testId}>
        {bars.length === 0 ? (
          <Empty description="No active projects" />
        ) : (
          <div style={{ width: '100%', minHeight: 240 }}>
            <ResponsiveContainer width="100%" height={240}>
              <BarChart data={bars} onClick={(state) => handleSelect(state?.activePayload?.[0])}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="name" />
                <YAxis domain={[0, 100]} tickFormatter={(v) => `${v}%`} />
                <Tooltip formatter={(v) => `${v}%`} />
                <Bar dataKey="progress" name="Progress" cursor="pointer" onClick={handleSelect}>
                  {bars.map((b) => (
                    <Cell key={b.projectId} fill={b.color} />
                  ))}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        )}
      </Card>
    </Col>
  );
}

ProjectProgressBars.propTypes = {
  title: PropTypes.string.isRequired,
  items: PropTypes.arrayOf(PropTypes.object),
  asOf: PropTypes.string,
  onOpenProject: PropTypes.func.isRequired,
  testId: PropTypes.string.isRequired,
};

export function TeamTodayChart({ reports }) {
  const { token } = theme.useToken();
  const colors = chartColors(token);
  if (!reports) return null;

  const active = reports.active_reports ?? reports.reports ?? 0;
  const hasAway =
    reports.wfh_today !== null &&
    reports.wfh_today !== undefined &&
    reports.on_leave_today !== null &&
    reports.on_leave_today !== undefined;

  const segments = [
    { name: 'Clocked in', value: reports.clocked_in_today ?? 0, color: colors.positive },
    ...(hasAway
      ? [
          { name: 'WFH', value: reports.wfh_today, color: colors.primary },
          { name: 'On leave', value: reports.on_leave_today, color: colors.muted },
        ]
      : []),
    { name: 'Not clocked in', value: reports.not_clocked_in_today ?? 0, color: colors.warning },
  ];

  return (
    <Col xs={24} lg={12}>
      <Card
        variant="borderless"
        size="small"
        title="Team today"
        extra={<Text type="secondary">{`${active} active`}</Text>}
        data-testid="chart-team-today"
      >
        {active === 0 ? (
          <Empty description="No active direct reports" />
        ) : (
          <div style={{ width: '100%', minHeight: 240 }}>
            <ResponsiveContainer width="100%" height={240}>
              <PieChart>
                <Pie data={segments} dataKey="value" nameKey="name" cx="50%" cy="50%" innerRadius={52} outerRadius={78}>
                  {segments.map((s) => (
                    <Cell key={s.name} fill={s.color} />
                  ))}
                </Pie>
                <Tooltip />
                <Legend />
              </PieChart>
            </ResponsiveContainer>
          </div>
        )}
      </Card>
    </Col>
  );
}

TeamTodayChart.propTypes = {
  reports: PropTypes.shape({
    reports: PropTypes.number,
    active_reports: PropTypes.number,
    clocked_in_today: PropTypes.number,
    wfh_today: PropTypes.number,
    on_leave_today: PropTypes.number,
    not_clocked_in_today: PropTypes.number,
  }),
};

/**
 * Middle charts grid for `/hrms/dashboard` (W-122 §4, §6).
 * Renders `[My day & work]` charts (including self-contained LeaveBalanceBars when `me` is present)
 * and `[Team]` charts (TeamTodayChart + ManagedProjectBars), hiding any `null` block.
 */
export function HrmsChartsSection({ me, team, asOf }) {
  const navigate = useNavigate();
  const hasMeSection = Boolean(me);
  const hasTeamCharts = Boolean(team && (team.reports || team.projects));

  if (!hasMeSection && !hasTeamCharts) return null;

  return (
    <>
      {hasMeSection && (
        <Row gutter={[16, 16]} style={{ marginTop: 16 }} data-testid="charts-me-section">
          {me.today && <TodayHoursRing today={me.today} />}
          {me.tasks && <TasksDonutChart tasks={me.tasks} />}
          {me.timesheets && <TimesheetWeekBars timesheets={me.timesheets} />}
          {me.projects && (
            <ProjectProgressBars
              title="My project progress"
              items={me.projects.items}
              asOf={asOf}
              onOpenProject={() => navigate('/hrms/my-work')}
              testId="chart-my-projects"
            />
          )}
          <LeaveBalanceBars />
        </Row>
      )}
      {hasTeamCharts && (
        <>
          <Divider orientation="left">Team charts</Divider>
          <Row gutter={[16, 16]} data-testid="charts-team-section">
            {team.reports && <TeamTodayChart reports={team.reports} />}
            {team.projects && (
              <ProjectProgressBars
                title="Managed project progress"
                items={team.projects.items}
                asOf={asOf}
                onOpenProject={(p) => navigate(`/hrms/projects/${p.projectId}`)}
                testId="chart-managed-projects"
              />
            )}
          </Row>
        </>
      )}
    </>
  );
}

HrmsChartsSection.propTypes = {
  me: PropTypes.shape({
    today: PropTypes.object,
    tasks: PropTypes.object,
    timesheets: PropTypes.object,
    projects: PropTypes.object,
  }),
  team: PropTypes.shape({
    reports: PropTypes.object,
    projects: PropTypes.object,
  }),
  asOf: PropTypes.string,
};
