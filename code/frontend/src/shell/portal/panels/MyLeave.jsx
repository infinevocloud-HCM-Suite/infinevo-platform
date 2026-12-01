import { useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Card, Table, Row, Col, Skeleton, Result, Button, Typography, Space, Progress, Tag, theme } from 'antd';
import { CalendarOutlined, PlusOutlined, ClockCircleOutlined } from '@ant-design/icons';
import { portalService } from '../portalService.js';
import { EMPTY, formatDate } from '../../../shared/ui/format.js';
import { renderStatus } from '../../../shared/ui/StatusTag.jsx';

const { Text } = Typography;

/** Requests per page read from the server; Load more asks for the next page (D-80). */
export const REQUESTS_PAGE_SIZE = 25;

/** The rows and total of a Spring page, or of a bare array. */
function pageOf(value) {
  if (Array.isArray(value)) return { rows: value, total: value.length };
  const rows = value?.content || [];
  return { rows, total: value?.totalElements ?? rows.length };
}

/** A day count from the server's BigDecimal, or 0 when it is missing. Days, not money. */
function days(value) {
  const n = Number(value);
  return Number.isFinite(n) ? n : 0;
}

/** "10" or "2.5": a whole day count without a trailing ".0". */
function showDays(value) {
  const n = days(value);
  return Number.isInteger(n) ? String(n) : n.toFixed(1);
}

/**
 * One leave type's balance as an equal-height card with a meter of days used out of the year's
 * total (D-53). Total is what was used plus what remains, which is the server's own working:
 * remaining = entitlement + accrued + carried forward - consumed (LeaveBalanceResponse).
 * D-138: available = remaining - pending. Displays availableDays as the primary metric,
 * with a badge indicating pending approval days.
 * A balance on an ended or switched-off leave type is tagged Expired (W-77.2).
 */
function BalanceCard({ balance, token }) {
  const used = days(balance.consumedDays);
  const remaining = days(balance.remainingDays);
  const pending = days(balance.pendingDays);
  const available = balance.availableDays !== undefined ? days(balance.availableDays) : Math.max(0, remaining - pending);
  const total = used + remaining;
  const percent = total > 0 ? Math.round((used / total) * 100) : 0;
  return (
    <Card
      type="inner"
      variant="borderless"
      className="saas-card card-lift"
      data-testid="leave-balance-card"
      style={{
        width: '100%',
        height: '100%',
        border: '1px solid rgba(186,230,253,0.6)',
        background: `linear-gradient(180deg, ${token.colorBgContainer} 0%, ${token.colorFillAlter} 100%)`,
        overflow: 'hidden',
        borderRadius: token.borderRadiusLG,
      }}
      styles={{
        body: {
          height: '100%',
          display: 'flex',
          flexDirection: 'column',
          gap: token.marginXS,
          padding: 16,
        },
      }}
    >
      <div
        style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          gap: 6,
          width: '100%',
          minWidth: 0,
        }}
      >
        <Text
          strong
          ellipsis={{ tooltip: balance.leaveTypeName || balance.leaveTypeCode || 'Leave' }}
          style={{
            flex: 1,
            minWidth: 0,
            color: balance.expired ? token.colorTextSecondary : token.colorText,
          }}
        >
          {balance.leaveTypeName || balance.leaveTypeCode || 'Leave'}
        </Text>
        {balance.expired && (
          <Tag
            color="error"
            style={{
              margin: 0,
              flexShrink: 0,
              fontSize: 11,
              lineHeight: '18px',
              padding: '0 6px',
              borderRadius: token.borderRadiusSM || 4,
            }}
          >
            Expired
          </Tag>
        )}
      </div>
      <div>
        <Text
          style={{
            fontSize: token.fontSizeHeading3,
            fontWeight: 600,
            color: balance.expired ? token.colorTextDisabled : token.colorPrimary,
          }}
        >
          {showDays(available)}
        </Text>
        <Text type="secondary">{balance.expired ? ' days (expired)' : ' days available'}</Text>
      </div>
      {pending > 0 && (
        <div>
          <Tag color="warning" icon={<ClockCircleOutlined />}>
            {showDays(pending)} pending
          </Tag>
        </div>
      )}
      <Progress
        percent={percent}
        showInfo={false}
        size="small"
        aria-label={`${showDays(used)} of ${showDays(total)} days used`}
        style={{ marginTop: 'auto', marginBottom: 0 }}
      />
      <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
        Used: {showDays(used)} of {showDays(total)} days
      </Text>
    </Card>
  );
}

BalanceCard.propTypes = {
  balance: PropTypes.object.isRequired,
  token: PropTypes.object.isRequired,
};

export function MyLeave({ actions, onNavigate }) {
  const [requests, setRequests] = useState([]);
  // D-80: the server pages the requests; the panel used to show the first 25 and nothing past them.
  const [requestTotal, setRequestTotal] = useState(0);
  const [requestPage, setRequestPage] = useState(0);
  const [loadingMore, setLoadingMore] = useState(false);
  const [balances, setBalances] = useState([]);
  const [showExpired, setShowExpired] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const { token } = theme.useToken();

  const fetchLeaveData = async () => {
    setLoading(true);
    setError(null);
    try {
      const [reqData, balData] = await Promise.allSettled([
        portalService.getLeaveRequests({ page: 0, size: REQUESTS_PAGE_SIZE }),
        portalService.getLeaveBalances(),
      ]);

      if (reqData.status === 'fulfilled') {
        // GET /me/leave-requests answers with a Spring page: the rows are under `content`.
        const { rows, total } = pageOf(reqData.value);
        setRequests(rows);
        setRequestTotal(total);
        setRequestPage(0);
      }
      if (balData.status === 'fulfilled') {
        setBalances(Array.isArray(balData.value) ? balData.value : []);
      }

      if (reqData.status === 'rejected' && balData.status === 'rejected') {
        throw reqData.reason || balData.reason;
      }
    } catch (err) {
      setError(err?.response?.data?.message || err.message || 'Failed to load leave data');
    } finally {
      setLoading(false);
    }
  };

  const loadMoreRequests = async () => {
    setLoadingMore(true);
    try {
      const next = requestPage + 1;
      const { rows, total } = pageOf(
        await portalService.getLeaveRequests({ page: next, size: REQUESTS_PAGE_SIZE }),
      );
      setRequests((prev) => [...prev, ...rows.filter((r) => !prev.some((p) => p.id && p.id === r.id))]);
      setRequestTotal(total);
      setRequestPage(next);
    } catch (err) {
      setError(err?.response?.data?.message || err.message || 'Failed to load leave data');
    } finally {
      setLoadingMore(false);
    }
  };

  useEffect(() => {
    fetchLeaveData();
  }, []);

  if (loading) {
    return (
      <Card variant="borderless" data-testid="panel-leave-loading">
        <Skeleton active paragraph={{ rows: 5 }} />
      </Card>
    );
  }

  if (error) {
    return (
      <Card variant="borderless">
        <Result
          status="error"
          title="Unable to Load Leave Data"
          subTitle={error}
          extra={
            <Button type="primary" onClick={fetchLeaveData}>
              Retry
            </Button>
          }
        />
      </Card>
    );
  }

  // A request carries only the leave type's id; the balances name it.
  const leaveTypeNames = new Map(
    (balances || []).map((bal) => [bal.leaveTypeId, bal.leaveTypeName || bal.leaveTypeCode]),
  );

  const columns = [
    {
      title: 'Leave Type',
      dataIndex: 'leaveTypeId',
      key: 'leaveTypeId',
      render: (leaveTypeId, row) => row.leaveTypeName || leaveTypeNames.get(leaveTypeId) || EMPTY,
    },
    {
      title: 'From Date',
      dataIndex: 'fromDate',
      key: 'fromDate',
      render: formatDate,
    },
    {
      title: 'To Date',
      dataIndex: 'toDate',
      key: 'toDate',
      render: formatDate,
    },
    {
      title: 'Days',
      dataIndex: 'workingDays',
      key: 'workingDays',
      render: (count) => (count !== undefined && count !== null ? `${count} day(s)` : EMPTY),
    },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: renderStatus,
    },
    {
      title: 'Reason',
      dataIndex: 'reason',
      key: 'reason',
      render: (reason) => reason || EMPTY,
    },
  ];

  // Calculate total leave allocation and total remaining active leaves
  const totalAllocation = (balances || []).reduce((sum, b) => {
    const used = days(b.consumedDays);
    const remaining = days(b.remainingDays);
    return sum + (used + remaining);
  }, 0);

  const totalRemainingActive = (balances || [])
    .filter((b) => !b.expired)
    .reduce((sum, b) => {
      const remaining = days(b.remainingDays);
      const pending = days(b.pendingDays);
      const available = b.availableDays !== undefined ? days(b.availableDays) : Math.max(0, remaining - pending);
      return sum + available;
    }, 0);

  // D-158: Hide expired leave balances by default; reveal them only when Expired Leave is toggled on.
  const expiredCount = (balances || []).filter((b) => Boolean(b.expired)).length;
  const visibleBalances = [...(balances || [])]
    .filter((b) => showExpired || !b.expired)
    .sort((a, b) => Number(Boolean(a.expired)) - Number(Boolean(b.expired)));

  return (
    <Space direction="vertical" size="large" style={{ width: '100%' }} data-testid="panel-leave" className="fadeSlideUp">
      {balances && balances.length > 0 && (
        <Card
          variant="borderless"
          className="saas-card"
          title="Leave Balances"
          extra={
            <Space size="small" wrap>
              {expiredCount > 0 && (
                <Button
                  id="btn-expired-leave"
                  type={showExpired ? 'primary' : 'default'}
                  icon={<ClockCircleOutlined aria-hidden="true" />}
                  aria-pressed={showExpired}
                  onClick={() => setShowExpired((prev) => !prev)}
                >
                  {showExpired ? 'Hide Expired Leave' : 'Expired Leave'}
                </Button>
              )}
              <Button
                id="btn-leave-balance"
                icon={<CalendarOutlined />}
                onClick={() => {
                  if (onNavigate) {
                    onNavigate('/me/leave-balance');
                  } else if (typeof window !== 'undefined') {
                    window.location.href = '/me/leave-balance';
                  }
                }}
              >
                Leave Balance
              </Button>
            </Space>
          }
          style={{ borderRadius: token.borderRadiusLG }}
        >
          {/* Top Summary Cards: Total Allocation & Total Remaining (Active) */}
          <Row gutter={[16, 16]} style={{ marginBottom: token.marginLG }}>
            <Col xs={24} sm={12}>
              <Card
                variant="borderless"
                className="saas-card card-lift"
                data-testid="total-leave-allocation-card"
                style={{
                  borderRadius: token.borderRadiusLG,
                  border: '1px solid rgba(186,230,253,0.6)',
                  background: `linear-gradient(135deg, ${token.colorBgContainer} 0%, rgba(239,246,255,0.7) 100%)`,
                }}
                styles={{ body: { padding: '18px 24px' } }}
              >
                <Space size={16} align="center">
                  <div
                    style={{
                      width: 48,
                      height: 48,
                      borderRadius: token.borderRadiusLG,
                      background: token.colorInfoBg,
                      border: `1px solid ${token.colorInfoBorder}`,
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                      color: token.colorPrimary,
                      fontSize: 24,
                      flexShrink: 0,
                    }}
                  >
                    <CalendarOutlined />
                  </div>
                  <div>
                    <Text type="secondary" style={{ fontSize: token.fontSizeSM, display: 'block' }}>
                      Total Leave Allocation
                    </Text>
                    <Text strong style={{ fontSize: token.fontSizeHeading2, lineHeight: 1.2 }}>
                      {showDays(totalAllocation)}{' '}
                      <span style={{ fontSize: token.fontSize, fontWeight: 'normal', color: token.colorTextSecondary }}>
                        days
                      </span>
                    </Text>
                  </div>
                </Space>
              </Card>
            </Col>

            <Col xs={24} sm={12}>
              <Card
                variant="borderless"
                className="saas-card card-lift"
                data-testid="total-remaining-active-card"
                style={{
                  borderRadius: token.borderRadiusLG,
                  border: '1px solid rgba(187,247,208,0.6)',
                  background: `linear-gradient(135deg, ${token.colorBgContainer} 0%, rgba(240,253,244,0.7) 100%)`,
                }}
                styles={{ body: { padding: '18px 24px' } }}
              >
                <Space size={16} align="center">
                  <div
                    style={{
                      width: 48,
                      height: 48,
                      borderRadius: token.borderRadiusLG,
                      background: token.colorSuccessBg,
                      border: `1px solid ${token.colorSuccessBorder}`,
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                      color: token.colorSuccess,
                      fontSize: 24,
                      flexShrink: 0,
                    }}
                  >
                    <ClockCircleOutlined />
                  </div>
                  <div>
                    <Text type="secondary" style={{ fontSize: token.fontSizeSM, display: 'block' }}>
                      Total Remaining (Active)
                    </Text>
                    <Text strong style={{ fontSize: token.fontSizeHeading2, lineHeight: 1.2, color: token.colorText }}>
                      {showDays(totalRemainingActive)}{' '}
                      <span style={{ fontSize: token.fontSize, fontWeight: 'normal', color: token.colorTextSecondary }}>
                        days
                      </span>
                    </Text>
                  </div>
                </Space>
              </Card>
            </Col>
          </Row>

          {visibleBalances.length > 0 ? (
            <Row gutter={[16, 16]} align="stretch">
              {visibleBalances.map((bal, idx) => (
                <Col xs={24} sm={12} md={8} lg={6} key={bal.leaveTypeId || bal.leaveTypeCode || idx} style={{ display: 'flex' }}>
                  <BalanceCard balance={bal} token={token} />
                </Col>
              ))}
            </Row>
          ) : (
            <Text type="secondary" data-testid="no-active-leave-balances">
              No active leave balances. Click Expired Leave to view expired leave types.
            </Text>
          )}
        </Card>
      )}

      <Card
        variant="borderless"
        className="saas-card"
        title={
          <Space>
            <CalendarOutlined />
            <span>My Leave Requests</span>
          </Space>
        }
        extra={
          actions?.ApplyLeave ? (
            <Button
              type="primary"
              className="btn-spring"
              icon={<PlusOutlined />}
              onClick={() => {
                if (onNavigate) {
                  onNavigate('/me/leave/apply');
                } else if (typeof window !== 'undefined') {
                  window.location.href = '/me/leave/apply';
                }
              }}
              id="btn-apply-leave"
            >
              Apply for Leave
            </Button>
          ) : null
        }
        style={{ borderRadius: token.borderRadiusLG }}
      >
        {actions?.MyRequests ? (
          <actions.MyRequests
            requests={requests.map((r) => ({
              ...r,
              leaveTypeName: r.leaveTypeName || leaveTypeNames.get(r.leaveTypeId),
            }))}
            onRefresh={fetchLeaveData}
          />
        ) : (
          <Table
            className="saas-table"
            dataSource={requests}
            columns={columns}
            rowKey={(r, index) => r.id || index}
            pagination={{ pageSize: 10 }}
            locale={{ emptyText: 'No leave requests submitted yet.' }}
          />
        )}
        {requests.length < requestTotal && (
          <div style={{ textAlign: 'center', marginTop: token.marginSM }}>
            <Button onClick={loadMoreRequests} loading={loadingMore} className="btn-spring" id="btn-leave-load-more">
              Load more ({requests.length} of {requestTotal})
            </Button>
          </div>
        )}
      </Card>
    </Space>
  );
}

MyLeave.propTypes = {
  actions: PropTypes.shape({
    ApplyLeave: PropTypes.elementType,
    MyRequests: PropTypes.elementType,
  }),
  onNavigate: PropTypes.func,
};

export default MyLeave;
