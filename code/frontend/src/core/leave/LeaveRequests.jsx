import { useState, useEffect, useCallback } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  Table,
  Button,
  Space,
  Typography,
  Card,
  Tag,
  Select,
  DatePicker,
  Row,
  Col,
  theme,
} from 'antd';
import { PlusOutlined, EyeOutlined, SearchOutlined } from '@ant-design/icons';
import { useCan, NotEntitled } from '@shell/screens';
import { errorMsg } from '@shared/ui/msgHelper.js';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { leaveRequestService } from './leaveRequestService.js';
import { EmployeePicker } from './EmployeePicker.jsx';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;
const { RangePicker } = DatePicker;

const STATUS_TAGS = {
  DRAFT: { color: 'default', label: 'Draft' },
  SUBMITTED: { color: 'blue', label: 'Submitted' },
  PENDING: { color: 'gold', label: 'Pending Approval' },
  APPROVED: { color: 'green', label: 'Approved' },
  REJECTED: { color: 'red', label: 'Rejected' },
  WITHDRAWN: { color: 'default', label: 'Withdrawn' },
  CANCELLED: { color: 'purple', label: 'Cancelled' },
};

const LEAVE_STATUSES = ['DRAFT', 'SUBMITTED', 'PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'CANCELLED'];
const DEFAULT_PAGE_SIZE = 15;

export function readLeaveRequestsView(params) {
  const from = parseIsoDate(params.get('from'));
  const to = parseIsoDate(params.get('to'));
  const status = params.get('status');
  return {
    employeeFilter: params.get('employeeId') || null,
    statusFilter: LEAVE_STATUSES.includes(status) ? status : null,
    dateRange: from && to ? [from, to] : null,
    page: parsePositiveInt(params.get('page'), 1),
    pageSize: parsePositiveInt(params.get('size'), DEFAULT_PAGE_SIZE),
    focusId: params.get('focus') || null,
  };
}

export function writeLeaveRequestsView(view) {
  const next = {};
  if (view.employeeFilter) next.employeeId = view.employeeFilter;
  if (view.statusFilter) next.status = view.statusFilter;
  if (view.dateRange?.[0] && view.dateRange?.[1]) {
    next.from = view.dateRange[0].format('YYYY-MM-DD');
    next.to = view.dateRange[1].format('YYYY-MM-DD');
  }
  if (view.page > 1) next.page = String(view.page);
  if (view.pageSize !== DEFAULT_PAGE_SIZE) next.size = String(view.pageSize);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

export function LeaveRequests() {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const canRead = useCan('core.leave.read');
  const canManage = useCan('core.leave.manage');

  const view = readLeaveRequestsView(searchParams);
  const { employeeFilter, statusFilter, dateRange, page, pageSize, focusId } = view;
  const fromDate = dateRange?.[0] ? dateRange[0].format('YYYY-MM-DD') : undefined;
  const toDate = dateRange?.[1] ? dateRange[1].format('YYYY-MM-DD') : undefined;

  const setView = useCallback(
    (changes) => {
      const current = readLeaveRequestsView(searchParams);
      setSearchParams(writeLeaveRequestsView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [loading, setLoading] = useState(false);
  const [requests, setRequests] = useState([]);
  const [total, setTotal] = useState(0);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, requests);

  // D-80: each row arrives with employeeName and leaveTypeName, read by the server in one batch per
  // page; the screen no longer loads a page of employees to label rows and misses everyone past it.

  const loadRequests = useCallback(
    async (targetPage = page, targetPageSize = pageSize) => {
      setLoading(true);
      try {
        const params = {
          page: targetPage - 1,
          size: targetPageSize,
        };
        if (employeeFilter) params.employeeId = employeeFilter;
        if (statusFilter) params.status = statusFilter;
        if (fromDate && toDate) {
          params.from = fromDate;
          params.to = toDate;
        }

        const data = await leaveRequestService.list(params);
        const content = Array.isArray(data) ? data : data?.content || [];
        const totalCount = data?.totalElements ?? content.length;

        setRequests(content);
        setTotal(totalCount);
      } catch (err) {
        await errorMsg(err);
      } finally {
        setLoading(false);
      }
    },
    [employeeFilter, statusFilter, fromDate, toDate, page, pageSize]
  );

  useEffect(() => {
    if (canRead) {
      loadRequests(page, pageSize);
    }
  }, [canRead, loadRequests, page, pageSize]);

  const handleTableChange = (newPagination) => {
    const nextSize = newPagination.pageSize || pageSize;
    setView({
      page: nextSize === pageSize ? newPagination.current : 1,
      pageSize: nextSize,
      focusId: null,
    });
  };

  const openDetail = (id) => {
    const from = buildReturnUrl('/leave/requests', writeLeaveRequestsView({ ...view, focusId: id }));
    navigate(`/leave/requests/${id}`, { state: { from } });
  };

  if (!canRead) {
    return <NotEntitled />;
  }

  const columns = [
    {
      title: 'Employee',
      key: 'employee',
      render: (_, record) => <Text strong>{record.employeeName || EMPTY}</Text>,
    },
    {
      title: 'Leave Type',
      key: 'leaveType',
      render: (_, record) => record.leaveTypeName || EMPTY,
    },
    {
      title: 'Dates',
      key: 'dates',
      render: (_, record) => {
        const isSameDay = record.fromDate === record.toDate;
        const dateStr = isSameDay
          ? formatDate(record.fromDate)
          : `${formatDate(record.fromDate)} to ${formatDate(record.toDate)}`;
        return (
          <Space>
            <span>{dateStr}</span>
            {record.isHalfDay && (
              <Tag color="cyan">
                {record.halfDayPeriod?.toUpperCase() === 'FIRST' ? '1st Half' : '2nd Half'}
              </Tag>
            )}
          </Space>
        );
      },
    },
    {
      title: 'Days',
      dataIndex: 'workingDays',
      key: 'workingDays',
      render: (days) => <Text>{days}</Text>,
    },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (status) => {
        const conf = STATUS_TAGS[status] || { color: 'default', label: status };
        return <Tag color={conf.color}>{conf.label}</Tag>;
      },
    },
    {
      title: 'Submitted On',
      dataIndex: 'createdAt',
      key: 'createdAt',
      render: (dt) => formatDate(dt),
    },
    {
      title: 'Actions',
      key: 'actions',
      render: (_, record) => (
        <Button
          type="link"
          icon={<EyeOutlined />}
          onClick={() => openDetail(record.id)}
        >
          View
        </Button>
      ),
    },
  ];

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless">
        <PageHeader
          title="Leave Requests"
          subtitle="Monitor and administer organizational leave applications and status tracking"
          count={`${total} leave requests`}
          actions={
            canManage && (
              <Button
                type="primary"
                className="btn-spring"
                icon={<PlusOutlined />}
                onClick={() =>
                  navigate('/leave/requests/new', {
                    state: { from: buildReturnUrl('/leave/requests', writeLeaveRequestsView(view)) },
                  })
                }
              >
                Record Leave
              </Button>
            )
          }
        />

        {/* Filter Bar */}
        <Card
          size="small"
          style={{
            marginBottom: 16,
            background: token.colorFillAlter,
            border: `1px solid ${token.colorBorderSecondary}`,
            borderRadius: 12,
          }}
        >
          <Row gutter={[16, 16]} align="middle">
            <Col xs={24} sm={8} md={6}>
              <EmployeePicker
                placeholder="Filter by employee"
                ariaLabel="Filter by employee"
                style={{ width: '100%' }}
                value={employeeFilter}
                onChange={(v) => setView({ employeeFilter: v ?? null, page: 1, focusId: null })}
              />
            </Col>
            <Col xs={24} sm={8} md={6}>
              <Select
                allowClear
                placeholder="Filter by status"
                style={{ width: '100%' }}
                value={statusFilter}
                onChange={(val) => setView({ statusFilter: val ?? null, page: 1, focusId: null })}
                options={[
                  { value: 'DRAFT', label: 'Draft' },
                  { value: 'PENDING', label: 'Pending Approval' },
                  { value: 'APPROVED', label: 'Approved' },
                  { value: 'REJECTED', label: 'Rejected' },
                  { value: 'WITHDRAWN', label: 'Withdrawn' },
                  { value: 'CANCELLED', label: 'Cancelled' },
                ]}
              />
            </Col>
            <Col xs={24} sm={8} md={8}>
              <RangePicker
                style={{ width: '100%' }}
                value={dateRange}
                onChange={(val) => setView({ dateRange: val ?? null, page: 1, focusId: null })}
                format="YYYY-MM-DD"
              />
            </Col>
            <Col xs={24} sm={24} md={4} style={{ textAlign: 'right' }}>
              <Button
                type="primary"
                className="btn-spring"
                icon={<SearchOutlined />}
                onClick={() => loadRequests(page, pageSize)}
              >
                Filter
              </Button>
            </Col>
          </Row>
        </Card>

        <Table
          className="saas-table"
          rowKey="id"
          columns={columns}
          dataSource={requests}
          loading={loading}
          pagination={{ current: page, pageSize, total }}
          rowClassName={(record) => rowClassName(record)}
          onRow={(record) => ({
            'data-testid': `leave-request-row-${record.id}`,
            ref: rowRefFor(record.id),
          })}
          onChange={handleTableChange}
        />
      </Card>
    </div>
  );
}
