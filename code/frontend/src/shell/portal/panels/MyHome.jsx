import { useEffect, useMemo, useState } from 'react';
import PropTypes from 'prop-types';
import { useNavigate } from 'react-router-dom';
import { Alert, Button, Card, Col, Empty, List, Row, Skeleton, Space, Tag, Typography, theme } from 'antd';
import {
  CalendarOutlined,
  CheckSquareOutlined,
  ClockCircleOutlined,
  DollarOutlined,
  HomeOutlined,
  PlusOutlined,
} from '@ant-design/icons';
import dayjs from 'dayjs';
import { portalService } from '../portalService.js';
import { leaveTotals, days } from '../leaveTotals.js';
import { formatPeriod } from '../PayslipPage.jsx';
import { holidayService } from '../../../core/holiday/holidayService.js';
import { onboardingService } from '../../../core/onboarding/onboardingService.js';
import { ClockCard } from '../../../hrms/index.js';
import { useNavigation } from '../../navigation/useNavigation.js';
import { useCan } from '../../navigation/useCan.js';
import { useHasModule } from '../../navigation/useHasModule.js';
import { MoneyText } from '../../../shared/ui/MoneyText.jsx';
import { formatDate } from '../../../shared/ui/format.js';

const { Title, Text } = Typography;

/** At most this many pending requests are listed; "See all" opens the tab (W-123 §3). */
export const PENDING_ROWS = 10;
/** Holidays shown under Coming up, read from today to this many days ahead (W-123 §3). */
const HOLIDAY_ROWS = 3;
const HOLIDAY_DAYS_AHEAD = 90;
/** Timesheet states that still need the employee to submit. */
const UNSUBMITTED = new Set(['DRAFT', 'REJECTED']);
// Onboarding task states that leave nothing for the employee to do (MyOnboarding.jsx treats
// COMPLETED and WAIVED as done; SUBMITTED waits on HR).
const ONBOARDING_SETTLED = new Set(['COMPLETED', 'WAIVED', 'SUBMITTED']);

const REGULARIZE_PATH = '/hrms/regularizations';

/** Does the navigation feed hold this path, at any depth? The shell mounts a route only then. */
function feedHasPath(items, path) {
  return (items || []).some((item) => item?.path === path || feedHasPath(item?.children, path));
}

/** The rows of a Spring page, or of a bare array. */
function rowsOf(value) {
  if (Array.isArray(value)) return value;
  return Array.isArray(value?.content) ? value.content : [];
}

/** "10" or "2.5": a whole day count without a trailing ".0". */
function showDays(value) {
  const n = days(value);
  return Number.isInteger(n) ? String(n) : n.toFixed(1);
}

function dateRange(from, to) {
  return !to || from === to ? formatDate(from) : `${formatDate(from)} – ${formatDate(to)}`;
}

/** One Home block with its own loading, empty and error state (W-123 §3 "Loading"). */
function Block({ title, testId, loading, error, extra, children }) {
  return (
    <Card variant="borderless" className="saas-card" title={title} extra={extra} data-testid={testId} style={{ height: '100%' }}>
      {loading ? (
        <Skeleton active paragraph={{ rows: 2 }} />
      ) : error ? (
        <Alert type="error" showIcon message={error} data-testid={`${testId}-error`} />
      ) : (
        children
      )}
    </Card>
  );
}

Block.propTypes = {
  title: PropTypes.node,
  testId: PropTypes.string.isRequired,
  loading: PropTypes.bool,
  error: PropTypes.string,
  extra: PropTypes.node,
  children: PropTypes.node,
};

function errorText(reason, fallback) {
  return reason?.message || fallback;
}

/**
 * The portal's Home tab (W-123 §2): greeting and clock, quick actions, Leave / WFH / Payslip tiles,
 * pending requests, coming up and to do. Each block is drawn only from what the caller holds: the
 * panel codes the server returned from GET /api/v1/me/panels, and nothing is read for a panel the
 * caller does not hold. Every read settles on its own, so one failure hides only its block.
 */
export function MyHome({ panels }) {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const { items } = useNavigation();
  const hasHrms = useHasModule('HRMS');
  const canMark = useCan('hrms.attendance.mark');
  const canReadHolidays = useCan('core.holiday.read');
  const canRegularize = feedHasPath(items, REGULARIZE_PATH);

  const codes = useMemo(() => (panels || []).map((p) => p?.code).filter(Boolean).sort().join(','), [panels]);
  const held = useMemo(() => new Set(codes ? codes.split(',') : []), [codes]);
  const hasLeave = held.has('leave');
  const hasWfh = held.has('wfh');
  const hasPayslips = held.has('payslips');
  const hasTimesheet = held.has('timesheet');
  const hasOnboarding = held.has('onboarding');

  // key -> { loading, value, error }
  const [reads, setReads] = useState({});

  useEffect(() => {
    let live = true;
    const today = dayjs();
    // One profile read, shared: the holiday read needs the employee's own work location.
    const profileRead = portalService.getProfile();
    profileRead.catch(() => {});
    const calls = { profile: () => profileRead };
    if (hasLeave) {
      calls.leaveBalances = () => portalService.getLeaveBalances();
      calls.leavePending = () => portalService.getLeaveRequests({ status: 'PENDING' });
      calls.leaveApproved = () => portalService.getLeaveRequests({ status: 'APPROVED' });
    }
    if (hasWfh) {
      calls.wfhBalance = () => portalService.getWfhBalance();
      calls.wfhRequests = () => portalService.getWfhRequests();
    }
    if (hasPayslips) calls.payslips = () => portalService.getPayslips(0, 1);
    if (hasTimesheet) calls.timesheet = () => portalService.getTimesheet();
    // The onboarding panel is returned for any task, finished ones included
    // (OnboardingPanelProvider counts every task), so the tasks are read to see what still waits.
    if (hasOnboarding) calls.onboarding = () => onboardingService.getMyProgress();
    if (canReadHolidays) {
      // Dates are passed: with none the endpoint answers this calendar year only, so December would
      // miss January's holidays (HolidayCalendarController.java:80-92).
      // The employee's own work location: with none the endpoint answers the default calendar.
      calls.holidays = () =>
        profileRead
          .catch(() => null)
          .then((p) =>
            holidayService.between({
              workLocationId: p?.workLocationId || undefined,
              from: today.format('YYYY-MM-DD'),
              to: today.add(HOLIDAY_DAYS_AHEAD, 'day').format('YYYY-MM-DD'),
            })
          );
    }

    setReads(Object.fromEntries(Object.keys(calls).map((key) => [key, { loading: true }])));
    Promise.allSettled(
      Object.entries(calls).map(([key, call]) =>
        Promise.resolve()
          .then(call)
          .then(
            (value) => live && setReads((prev) => ({ ...prev, [key]: { loading: false, value } })),
            (error) => live && setReads((prev) => ({ ...prev, [key]: { loading: false, error: error || {} } }))
          )
      )
    );
    return () => {
      live = false;
    };
  }, [hasLeave, hasWfh, hasPayslips, hasTimesheet, hasOnboarding, canReadHolidays]);

  const read = (key) => reads[key] || { loading: true };
  const todayIso = dayjs().format('YYYY-MM-DD');

  // Greeting
  const profile = read('profile').value;
  const name = profile ? [profile.firstName, profile.lastName].filter(Boolean).join(' ') : '';

  // Onboarding: waiting means a task the employee still has to do (SUBMITTED waits on HR).
  const onboarding = read('onboarding');
  const onboardingWaiting =
    hasOnboarding &&
    (onboarding.value?.tasks || []).some((t) => !ONBOARDING_SETTLED.has(t?.status));

  // Payslip
  const payslips = read('payslips');
  const latest = rowsOf(payslips.value)[0];

  // Pending requests: leave and WFH in one list, oldest start date first.
  const leavePending = read('leavePending');
  const wfhRequests = read('wfhRequests');
  const pendingRows = [
    ...(hasLeave ? rowsOf(leavePending.value).map((r) => ({ ...r, kind: 'leave' })) : []),
    ...(hasWfh
      ? rowsOf(wfhRequests.value)
          .filter((r) => r?.status === 'PENDING')
          .map((r) => ({ ...r, kind: 'wfh' }))
      : []),
  ].sort((a, b) => String(a.fromDate || '').localeCompare(String(b.fromDate || '')));
  const pendingLoading = (hasLeave && leavePending.loading) || (hasWfh && wfhRequests.loading);
  const pendingFailed = [hasLeave && leavePending.error, hasWfh && wfhRequests.error].filter(Boolean);
  const pendingSources = (hasLeave ? 1 : 0) + (hasWfh ? 1 : 0);

  // Coming up
  const holidays = read('holidays');
  const leaveApproved = read('leaveApproved');
  const nextHolidays = rowsOf(holidays.value)
    .filter((h) => String(h?.to || h?.from || '') >= todayIso)
    .sort((a, b) => String(a.from || '').localeCompare(String(b.from || '')))
    .slice(0, HOLIDAY_ROWS);
  const upcomingLeave = rowsOf(leaveApproved.value)
    .filter((r) => r?.toDate && r.toDate >= todayIso)
    .sort((a, b) => String(a.fromDate || '').localeCompare(String(b.fromDate || '')));

  // To do
  const timesheet = read('timesheet');
  const sheet = timesheet.value && 'data' in Object(timesheet.value) ? timesheet.value.data : timesheet.value;

  const quickActions = [
    hasLeave && { key: 'leave', label: 'Apply leave', icon: <PlusOutlined />, to: '/me/leave/apply' },
    hasWfh && { key: 'wfh', label: 'Apply WFH', icon: <HomeOutlined />, to: '/me/wfh/apply' },
    hasPayslips &&
      latest?.payrun_id && {
        key: 'payslip',
        label: 'View payslip',
        icon: <DollarOutlined />,
        to: `/me/payslips/${encodeURIComponent(latest.payrun_id)}`,
      },
    canRegularize && { key: 'regularize', label: 'Regularize', icon: <ClockCircleOutlined />, to: REGULARIZE_PATH },
  ].filter(Boolean);

  const leave = leaveTotals(rowsOf(read('leaveBalances').value));
  const wfhBalance = read('wfhBalance').value;

  return (
    <Space direction="vertical" size="large" style={{ width: '100%' }} data-testid="panel-home" className="fadeSlideUp">
      <Row gutter={[16, 16]}>
        <Col xs={24} lg={hasHrms && canMark ? 12 : 24}>
          <Card variant="borderless" className="saas-card" data-testid="home-greeting" style={{ height: '100%' }}>
            <Title level={3} style={{ margin: 0 }}>
              {name ? `Hello, ${name}` : 'Hello'}
            </Title>
            <Text type="secondary">{dayjs().format('dddd, D MMM YYYY')}</Text>
            {quickActions.length > 0 && (
              <div style={{ marginTop: token.marginMD }} data-testid="home-quick-actions">
                <Space wrap>
                  {quickActions.map((a) => (
                    <Button key={a.key} id={`home-action-${a.key}`} icon={a.icon} onClick={() => navigate(a.to)}>
                      {a.label}
                    </Button>
                  ))}
                </Space>
              </div>
            )}
          </Card>
        </Col>
        {hasHrms && canMark && (
          <Col xs={24} lg={12} data-testid="home-clock">
            <ClockCard />
          </Col>
        )}
      </Row>

      {(hasLeave || hasWfh || hasPayslips) && (
        <Row gutter={[16, 16]}>
          {hasLeave && (
            <Col xs={24} md={8}>
              <Block
                title={
                  <Space>
                    <CalendarOutlined />
                    Leave
                  </Space>
                }
                testId="home-tile-leave"
                loading={read('leaveBalances').loading}
                error={read('leaveBalances').error && errorText(read('leaveBalances').error, 'Could not load leave balances')}
                extra={
                  <Button size="small" type="link" onClick={() => navigate('/me/leave/apply')}>
                    Apply
                  </Button>
                }
              >
                <Text style={{ fontSize: token.fontSizeHeading2, fontWeight: 700, color: token.colorPrimary }}>
                  {showDays(leave.totalRemainingActive)}
                </Text>
                <Text type="secondary"> days available</Text>
                <div>
                  <Text type="secondary">{showDays(leave.pendingDays)} days pending</Text>
                </div>
              </Block>
            </Col>
          )}
          {hasWfh && (
            <Col xs={24} md={8}>
              <Block
                title={
                  <Space>
                    <HomeOutlined />
                    WFH
                  </Space>
                }
                testId="home-tile-wfh"
                loading={read('wfhBalance').loading}
                error={read('wfhBalance').error && errorText(read('wfhBalance').error, 'Could not load WFH balance')}
                extra={
                  <Button size="small" type="link" onClick={() => navigate('/me/wfh/apply')}>
                    Apply
                  </Button>
                }
              >
                <Text style={{ fontSize: token.fontSizeHeading2, fontWeight: 700, color: token.colorPrimary }}>
                  {showDays(wfhBalance?.availableDays)}
                </Text>
                <Text type="secondary"> days left</Text>
              </Block>
            </Col>
          )}
          {hasPayslips && (
            <Col xs={24} md={8}>
              <Block
                title={
                  <Space>
                    <DollarOutlined />
                    Last payslip
                  </Space>
                }
                testId="home-tile-payslip"
                loading={payslips.loading}
                error={payslips.error && errorText(payslips.error, 'Could not load payslips')}
                extra={
                  latest?.payrun_id ? (
                    <Button
                      size="small"
                      type="link"
                      onClick={() => navigate(`/me/payslips/${encodeURIComponent(latest.payrun_id)}`)}
                    >
                      View
                    </Button>
                  ) : null
                }
              >
                {latest ? (
                  <>
                    <Text type="secondary">{formatPeriod(latest.period)}</Text>
                    <div>
                      <Text style={{ fontSize: token.fontSizeHeading3, fontWeight: 600 }}>
                        <MoneyText value={latest.net_pay} />
                      </Text>
                    </div>
                  </>
                ) : (
                  <Text type="secondary">No payslip yet</Text>
                )}
              </Block>
            </Col>
          )}
        </Row>
      )}

      <Row gutter={[16, 16]}>
        {pendingSources > 0 && (
          <Col xs={24} lg={8}>
            <Block
              title="My pending requests"
              testId="home-pending"
              loading={pendingLoading}
              error={pendingFailed.length === pendingSources ? errorText(pendingFailed[0], 'Could not load requests') : null}
              extra={
                <Button size="small" type="link" onClick={() => navigate(hasLeave ? '/me/leave' : '/me/wfh')}>
                  See all
                </Button>
              }
            >
              {pendingFailed.length > 0 && (
                <Alert type="warning" showIcon message="Some requests could not be loaded" style={{ marginBottom: token.marginSM }} />
              )}
              {pendingRows.length === 0 ? (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="No pending requests" />
              ) : (
                <List
                  size="small"
                  dataSource={pendingRows.slice(0, PENDING_ROWS)}
                  rowKey={(r) => `${r.kind}-${r.id}`}
                  renderItem={(r) => (
                    <List.Item
                      data-testid="home-pending-row"
                      style={{ cursor: 'pointer' }}
                      onClick={() =>
                        navigate(r.kind === 'leave' ? `/me/leave/requests/${encodeURIComponent(r.id)}` : '/me/wfh')
                      }
                    >
                      <Space size="small" wrap>
                        <Tag color={r.kind === 'leave' ? 'blue' : 'cyan'}>
                          {r.kind === 'leave' ? r.leaveTypeName || 'Leave' : 'WFH'}
                        </Tag>
                        <Text>{dateRange(r.fromDate, r.toDate)}</Text>
                      </Space>
                    </List.Item>
                  )}
                />
              )}
            </Block>
          </Col>
        )}

        {(canReadHolidays || hasLeave) && (
          <Col xs={24} lg={8}>
            <Card variant="borderless" className="saas-card" title="Coming up" data-testid="home-coming-up" style={{ height: '100%' }}>
              <Space direction="vertical" style={{ width: '100%' }}>
                {canReadHolidays &&
                  (holidays.loading ? (
                    <Skeleton active paragraph={{ rows: 1 }} />
                  ) : holidays.error ? (
                    <Alert type="error" showIcon message={errorText(holidays.error, 'Could not load holidays')} />
                  ) : nextHolidays.length === 0 ? (
                    <Text type="secondary">No holidays in the next {HOLIDAY_DAYS_AHEAD} days</Text>
                  ) : (
                    nextHolidays.map((h) => (
                      <div key={h.id || `${h.name}-${h.from}`} data-testid="home-holiday">
                        <Text strong>{h.name}</Text> <Text type="secondary">{dateRange(h.from, h.to)}</Text>
                      </div>
                    ))
                  ))}
                {hasLeave &&
                  (leaveApproved.loading ? (
                    <Skeleton active paragraph={{ rows: 1 }} />
                  ) : leaveApproved.error ? (
                    <Alert type="error" showIcon message={errorText(leaveApproved.error, 'Could not load approved leave')} />
                  ) : upcomingLeave.length === 0 ? (
                    <Text type="secondary">No approved leave coming up</Text>
                  ) : (
                    upcomingLeave.map((r) => (
                      <div key={r.id} data-testid="home-upcoming-leave">
                        <Tag color="green">{r.leaveTypeName || 'Leave'}</Tag>
                        <Text>{dateRange(r.fromDate, r.toDate)}</Text>
                      </div>
                    ))
                  ))}
              </Space>
            </Card>
          </Col>
        )}

        {(hasTimesheet || hasOnboarding) && (
          <Col xs={24} lg={8}>
            <Card variant="borderless" className="saas-card" title="To do" data-testid="home-todo" style={{ height: '100%' }}>
              <Space direction="vertical" style={{ width: '100%' }}>
                {hasTimesheet &&
                  (timesheet.loading ? (
                    <Skeleton active paragraph={{ rows: 1 }} />
                  ) : timesheet.error ? (
                    <Alert type="error" showIcon message={errorText(timesheet.error, 'Could not load your timesheet')} />
                  ) : sheet === null || sheet === undefined ? (
                    <Button type="link" icon={<ClockCircleOutlined />} onClick={() => navigate('/me/timesheet')} style={{ padding: 0 }}>
                      Start this week&apos;s timesheet
                    </Button>
                  ) : UNSUBMITTED.has(sheet.status) ? (
                    <Button type="link" icon={<ClockCircleOutlined />} onClick={() => navigate('/me/timesheet')} style={{ padding: 0 }}>
                      Submit this week&apos;s timesheet
                    </Button>
                  ) : !onboardingWaiting ? (
                    <Text type="secondary">Nothing to do this week</Text>
                  ) : null)}
                {onboardingWaiting && (
                  <Button type="link" icon={<CheckSquareOutlined />} onClick={() => navigate('/me/onboarding')} style={{ padding: 0 }}>
                    Finish your onboarding tasks
                  </Button>
                )}
              </Space>
            </Card>
          </Col>
        )}
      </Row>
    </Space>
  );
}

MyHome.propTypes = {
  panels: PropTypes.arrayOf(PropTypes.shape({ code: PropTypes.string })),
};

export default MyHome;
