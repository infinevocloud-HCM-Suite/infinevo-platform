import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Button, Card, Col, DatePicker, Result, Row, Select, Table, Tag, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { claimService } from './claimService.js';
import { EmployeeSelect } from './EmployeeSelect.jsx';
import { CLAIM_STATUS_OPTIONS, claimStatus } from './claimLabels.js';
import { readError } from '../tax/apiError.js';
import { EMPTY, formatDate, formatMonth } from '@shared/ui/format.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { MoneyText } from '@shared/ui/MoneyText.jsx';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;
const { RangePicker } = DatePicker;

const DEFAULT_PAGE_SIZE = 25;

export function readClaimListView(params) {
  const from = parseIsoDate(params.get('from'));
  const to = parseIsoDate(params.get('to'));
  return {
    page: parsePositiveInt(params.get('page'), 1),
    pageSize: parsePositiveInt(params.get('size'), DEFAULT_PAGE_SIZE),
    employeeId: params.get('employeeId') || undefined,
    status: params.get('status') || undefined,
    range: from && to ? [from, to] : null,
    focusId: params.get('focus') || null,
  };
}

export function writeClaimListView(view) {
  const next = {};
  if (view.employeeId) next.employeeId = view.employeeId;
  if (view.status) next.status = view.status;
  if (view.range?.[0] && view.range?.[1]) {
    next.from = view.range[0].format('YYYY-MM-DD');
    next.to = view.range[1].format('YYYY-MM-DD');
  }
  if (view.page > 1) next.page = String(view.page);
  if (view.pageSize !== DEFAULT_PAGE_SIZE) next.size = String(view.pageSize);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

/** `/payroll/claims` (W-47.4 §5): the officer's claim list. No mock rows on failure (DEBT-031). */
export function ClaimList() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  // The picker searches core's employee directory (`GET /v1/employees`, core.employee.read). A role
  // that reads claims but not the directory - finance - would get a 403 behind an empty picker, so
  // the filter is shown only to a role that can fill it (D-82). Each row still names its employee.
  const canSearchEmployees = useCan('core.employee.read');
  const view = readClaimListView(searchParams);
  const { page, pageSize, employeeId, status, range, focusId } = view;
  const fromStr = range?.[0] ? range[0].format('YYYY-MM-DD') : undefined;
  const toStr = range?.[1] ? range[1].format('YYYY-MM-DD') : undefined;

  const setView = useCallback(
    (changes) => {
      const current = readClaimListView(searchParams);
      setSearchParams(writeClaimListView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [rows, setRows] = useState([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, rows);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await claimService.list({
        employeeId,
        status,
        from: fromStr,
        to: toStr,
        page: page - 1,
        size: pageSize,
      });
      setRows(data?.content ?? []);
      setTotal(data?.totalElements ?? 0);
    } catch (err) {
      setRows([]);
      setTotal(0);
      setError(readError(err, 'Could not load the claims').message);
    } finally {
      setLoading(false);
    }
  }, [employeeId, status, fromStr, toStr, page, pageSize]);

  useEffect(() => {
    load();
  }, [load]);

  const columns = [
    { title: 'Employee', dataIndex: 'employee_name', key: 'employee_name', render: (v) => <Text strong>{v || EMPTY}</Text> },
    { title: 'Component', dataIndex: 'component_name', key: 'component_name', render: (v) => v || EMPTY },
    { title: 'Bill date', dataIndex: 'bill_date', key: 'bill_date', render: (v) => formatDate(v) },
    {
      title: 'Requested',
      dataIndex: 'requested_amount',
      key: 'requested_amount',
      align: 'right',
      render: (v) => <MoneyText value={v} />,
    },
    {
      title: 'Approved',
      dataIndex: 'approved_amount',
      key: 'approved_amount',
      align: 'right',
      render: (v) => <MoneyText value={v} />,
    },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (s) => {
        const tag = claimStatus(s);
        return <Tag color={tag.color}>{tag.label}</Tag>;
      },
    },
    { title: 'Posted period', dataIndex: 'posted_period', key: 'posted_period', render: (v) => formatMonth(v) },
  ];

  return (
    <div className="saas-page-container fadeSlideUp" style={{ padding: 24, maxWidth: 1200, margin: '0 auto' }}>
      <PageHeader
        title="Reimbursement claims"
        actions={
          <Button icon={<ReloadOutlined />} className="btn-spring" onClick={load} loading={loading}>
            Refresh
          </Button>
        }
      />

      <Card variant="borderless" className="saas-card" style={{ marginBottom: 16 }}>
        <Row gutter={[16, 16]}>
          {canSearchEmployees && (
            <Col xs={24} md={8}>
              <Text type="secondary">Employee</Text>
              <EmployeeSelect
                ariaLabel="Employee filter"
                value={employeeId}
                onChange={(v) => setView({ employeeId: v, page: 1, focusId: null })}
                style={{ width: '100%' }}
              />
            </Col>
          )}
          <Col xs={24} md={6}>
            <Text type="secondary">Status</Text>
            <Select
              aria-label="Status filter"
              allowClear
              placeholder="All statuses"
              options={CLAIM_STATUS_OPTIONS}
              value={status}
              onChange={(v) => setView({ status: v, page: 1, focusId: null })}
              style={{ width: '100%' }}
            />
          </Col>
          <Col xs={24} md={10}>
            <Text type="secondary">Bill date</Text>
            <RangePicker
              value={range}
              format="YYYY-MM-DD"
              onChange={(v) => setView({ range: v, page: 1, focusId: null })}
              style={{ width: '100%' }}
            />
          </Col>
        </Row>
      </Card>

      {error ? (
        <Result
          status="error"
          title="Could not load the claims"
          subTitle={error}
          extra={
            <Button type="primary" onClick={load}>
              Retry
            </Button>
          }
        />
      ) : (
        <Card variant="borderless" className="saas-card">
          <Table
            className="saas-table"
            rowKey="id"
            dataSource={rows}
            columns={columns}
            loading={loading}
            rowClassName={(record) => rowClassName(record)}
            onRow={(record) => ({
              onClick: () => {
                const from = buildReturnUrl('/payroll/claims', writeClaimListView({ ...view, focusId: record.id }));
                navigate(`/payroll/claims/${record.id}`, { state: { from } });
              },
              style: { cursor: 'pointer' },
              'data-testid': `claim-row-${record.id}`,
              ref: rowRefFor(record.id),
            })}
            pagination={{
              current: page,
              pageSize,
              total,
              showSizeChanger: true,
              onChange: (p, ps) => setView({ page: ps === pageSize ? p : 1, pageSize: ps, focusId: null }),
            }}
          />
        </Card>
      )}
    </div>
  );
}
