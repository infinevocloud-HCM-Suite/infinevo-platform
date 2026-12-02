import PropTypes from 'prop-types';
import { Card, Col, Row, Typography, theme } from 'antd';
import { chartColors } from '@shared/ui/chartColors.js';
import { hmm } from '../attendance/format.js';
import { STATUS_LABEL } from '../timesheet/weekGrid.js';

const { Text, Title } = Typography;

export function formatFullDayHours(fullDayMinutes) {
  if (!Number.isFinite(fullDayMinutes) || fullDayMinutes <= 0) return '9';
  return String(Number((fullDayMinutes / 60).toFixed(2)));
}

/**
 * Top KPI tiles for `/hrms/dashboard` (W-122 §4, §6):
 * Today's hours, Open tasks, This week's timesheet, and Team clocked in (for managers) or Active projects.
 * Each tile hides when its backing block is null.
 */
export function HrmsKpiRow({ me, team }) {
  const { token } = theme.useToken();
  const colors = chartColors(token);

  const tiles = [];

  if (me?.today) {
    tiles.push(
      <Col key="today" xs={24} sm={12} lg={6}>
        <Card variant="borderless" size="small" data-testid="kpi-today-hours">
          <Text type="secondary">{"Today's hours"}</Text>
          <Title level={4} style={{ margin: '4px 0' }}>
            {hmm(me.today.worked_minutes)}
          </Title>
          <Text type="secondary" style={{ fontSize: 12 }}>
            {`Full day: ${formatFullDayHours(me.today.full_day_minutes)} h · ${me.today.clocked_in ? 'Clocked in' : 'Not clocked in'}`}
          </Text>
        </Card>
      </Col>,
    );
  }

  if (me?.tasks) {
    const overdue = me.tasks.overdue ?? 0;
    tiles.push(
      <Col key="tasks" xs={24} sm={12} lg={6}>
        <Card variant="borderless" size="small" data-testid="kpi-open-tasks">
          <Text type="secondary">Open tasks</Text>
          <Title level={4} style={{ margin: '4px 0' }}>
            {me.tasks.open ?? 0}
          </Title>
          <Text style={{ fontSize: 12, color: overdue > 0 ? colors.danger : colors.muted }}>
            {`${overdue} overdue`}
          </Text>
        </Card>
      </Col>,
    );
  }

  if (me?.timesheets) {
    const tw = me.timesheets.this_week;
    const statusText = tw?.timesheet_id && tw?.status ? (STATUS_LABEL[tw.status] ?? tw.status) : 'Not started';
    tiles.push(
      <Col key="timesheets" xs={24} sm={12} lg={6}>
        <Card variant="borderless" size="small" data-testid="kpi-timesheet">
          <Text type="secondary">{"This week's timesheet"}</Text>
          <Title level={4} style={{ margin: '4px 0' }}>
            {`${tw?.hours ?? '0.00'} h`}
          </Title>
          <Text type="secondary" style={{ fontSize: 12 }}>
            {statusText}
          </Text>
        </Card>
      </Col>,
    );
  }

  if (team?.reports) {
    const totalActive = team.reports.active_reports ?? team.reports.reports ?? 0;
    const clockedIn = team.reports.clocked_in_today ?? 0;
    const notClockedIn = team.reports.not_clocked_in_today ?? Math.max(0, totalActive - clockedIn);
    tiles.push(
      <Col key="team-reports" xs={24} sm={12} lg={6}>
        <Card variant="borderless" size="small" data-testid="kpi-team-clocked-in">
          <Text type="secondary">Team clocked in</Text>
          <Title level={4} style={{ margin: '4px 0' }}>
            {`${clockedIn} / ${totalActive}`}
          </Title>
          <Text type="secondary" style={{ fontSize: 12 }}>
            {`${notClockedIn} not clocked in`}
          </Text>
        </Card>
      </Col>,
    );
  } else if (me?.projects) {
    tiles.push(
      <Col key="projects" xs={24} sm={12} lg={6}>
        <Card variant="borderless" size="small" data-testid="kpi-active-projects">
          <Text type="secondary">Active projects</Text>
          <Title level={4} style={{ margin: '4px 0' }}>
            {me.projects.active ?? 0}
          </Title>
          <Text type="secondary" style={{ fontSize: 12 }}>
            Assigned projects
          </Text>
        </Card>
      </Col>,
    );
  }

  if (tiles.length === 0) return null;

  return (
    <Row gutter={[16, 16]} style={{ marginTop: 16 }} data-testid="hrms-kpi-row">
      {tiles}
    </Row>
  );
}

HrmsKpiRow.propTypes = {
  me: PropTypes.shape({
    today: PropTypes.shape({
      clocked_in: PropTypes.bool,
      worked_minutes: PropTypes.number,
      full_day_minutes: PropTypes.number,
    }),
    tasks: PropTypes.shape({
      open: PropTypes.number,
      overdue: PropTypes.number,
    }),
    timesheets: PropTypes.shape({
      this_week: PropTypes.shape({
        timesheet_id: PropTypes.string,
        status: PropTypes.string,
        hours: PropTypes.oneOfType([PropTypes.string, PropTypes.number]),
      }),
    }),
    projects: PropTypes.shape({
      active: PropTypes.number,
    }),
  }),
  team: PropTypes.shape({
    reports: PropTypes.shape({
      reports: PropTypes.number,
      active_reports: PropTypes.number,
      clocked_in_today: PropTypes.number,
      not_clocked_in_today: PropTypes.number,
    }),
  }),
};
