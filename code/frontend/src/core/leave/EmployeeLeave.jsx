import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { useState, useEffect, useCallback } from 'react';
import { useParams, useNavigate, useLocation, useSearchParams } from 'react-router-dom';
import {
  Card,
  Table,
  Button,
  Space,
  Typography,
  Row,
  Col,
  Statistic,
  DatePicker,
  Tag,
  theme,
} from 'antd';

import dayjs from 'dayjs';
import { useCan, NotEntitled } from '@shell/screens';
import { errorMsg } from '@shared/ui/msgHelper.js';
import { leaveConsumptionService } from './leaveConsumptionService.js';
import { employeeService } from '../employee/employeeService.js';
import { EMPTY, formatDate, formatDateTime, formatMonth } from '@shared/ui/format.js';
import { buildReturnUrl, parsePositiveInt, resolveBackTarget, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

export function EmployeeLeave() {
  const { id } = useParams();
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const canRead = useCan('core.leave.read');
  const { token } = theme.useToken();

  const employeeBackTo = resolveBackTarget(location.state?.from, ['/employees', '/users'], `/employees/${id}`);
  const defaultYear = dayjs().year();
  const defaultMonth = dayjs().format('YYYY-MM');
  const selectedYear = parsePositiveInt(searchParams.get('year'), defaultYear);
  const monthParam = searchParams.get('month');
  const selectedMonth = monthParam && /^\d{4}-\d{2}$/.test(monthParam) ? monthParam : defaultMonth;
  const focusId = searchParams.get('focus') || null;

  const setView = useCallback(
    (changes) => {
      const next = {
        year: selectedYear,
        month: selectedMonth,
        focus: focusId,
        ...changes,
      };
      const out = {};
      if (next.year !== defaultYear) out.year = String(next.year);
      if (next.month !== defaultMonth) out.month = next.month;
      if (next.focus) out.focus = next.focus;
      setSearchParams(out, { replace: true });
    },
    [selectedYear, selectedMonth, focusId, defaultYear, defaultMonth, setSearchParams]
  );

  const [employee, setEmployee] = useState(null);
  const [consumptionLoading, setConsumptionLoading] = useState(false);
  const [consumptionRows, setConsumptionRows] = useState([]);
  const { isFocusedRow, focusedRowRef } = useRowFocus(focusId, consumptionLoading, consumptionRows);

  const [lopLoading, setLopLoading] = useState(false);
  const [lopData, setLopData] = useState(null);

  useEffect(() => {
    if (!id) return;
    employeeService
      .get(id)
      .then(setEmployee)
      .catch(() => {});
  }, [id]);

  const loadConsumption = useCallback(async () => {
    if (!id) return;
    setConsumptionLoading(true);
    try {
      const rows = await leaveConsumptionService.rows(id, selectedYear);
      setConsumptionRows(Array.isArray(rows) ? rows : []);
    } catch (err) {
      await errorMsg(err);
    } finally {
      setConsumptionLoading(false);
    }
  }, [id, selectedYear]);

  const loadLop = useCallback(async () => {
    if (!id || !selectedMonth) return;
    setLopLoading(true);
    try {
      const data = await leaveConsumptionService.lop(id, selectedMonth);
      setLopData(data);
    } catch {
      setLopData(null);
    } finally {
      setLopLoading(false);
    }
  }, [id, selectedMonth]);

  useEffect(() => {
    if (canRead) {
      loadConsumption();
    }
  }, [canRead, loadConsumption]);

  useEffect(() => {
    if (canRead) {
      loadLop();
    }
  }, [canRead, loadLop]);

  if (!canRead) {
    return <NotEntitled />;
  }

  const consumptionColumns = [
    {
      title: 'Consumed On',
      dataIndex: 'consumedOn',
      key: 'consumedOn',
      render: (d) => formatDate(d),
    },
    {
      title: 'Period',
      dataIndex: 'period',
      key: 'period',
      render: (p) => <Text strong>{formatMonth(p)}</Text>,
    },
    {
      title: 'Days',
      dataIndex: 'consumedDays',
      key: 'consumedDays',
      render: (days) => <Text>{days}</Text>,
    },
    {
      title: 'Reason',
      dataIndex: 'reason',
      key: 'reason',
      render: (r) => r || EMPTY,
    },
    {
      title: 'Request ID',
      dataIndex: 'leaveRequestId',
      key: 'leaveRequestId',
      render: (reqId) =>
        reqId ? (
          <Button
            type="link"
            size="small"
            onClick={() => {
              const out = {};
              if (selectedYear !== defaultYear) out.year = String(selectedYear);
              if (selectedMonth !== defaultMonth) out.month = selectedMonth;
              out.focus = reqId;
              const from = buildReturnUrl(`/employees/${id}/leave`, out);
              navigate(`/leave/requests/${reqId}`, { state: { from } });
            }}
          >
            {reqId.substring(0, 8)}...
          </Button>
        ) : (
          '-'
        ),
    },
    {
      title: 'Type',
      key: 'type',
      render: (_, r) =>
        r.reversesId ? <Tag color="warning">Reversal</Tag> : <Tag color="blue">Debit</Tag>,
    },
  ];

  const lopColumns = [
    { title: 'Period', dataIndex: 'period', key: 'period', render: (p) => <Text strong>{formatMonth(p)}</Text> },
    {
      title: 'LOP Days',
      dataIndex: 'lopDays',
      key: 'lopDays',
      render: (d) => <Text type="danger">{d}</Text>,
    },
    {
      title: 'Type',
      key: 'lopType',
      render: (_, r) =>
        r.reversesId ? <Tag color="orange">Reversal</Tag> : <Tag color="red">Deduction</Tag>,
    },
    {
      title: 'Created At',
      dataIndex: 'createdAt',
      key: 'createdAt',
      render: (dt) => formatDateTime(dt),
    },
  ];

  return (
    <Card variant="borderless" className="saas-card saas-page-container">
      <Space direction="vertical" style={{ width: '100%' }} size="large">
        <PageHeader
          title={
            employee
              ? `Leave & Loss of Pay: ${employee.firstName || ''} ${employee.lastName || ''}`.trim()
              : 'Employee Leave & LOP'
          }
          count={employee?.employeeNumber}
          onBack={() => navigate(`/employees/${id}`, { state: { from: employeeBackTo } })}
          backLabel="Back"
        />

        {/* Loss of Pay Section */}
        <Card
          type="inner"
          variant="borderless"
          title="Monthly Loss of Pay (LOP)"
          extra={
            <DatePicker
              picker="month"
              value={dayjs(selectedMonth, 'YYYY-MM')}
              onChange={(d) => {
                if (d) setView({ month: d.format('YYYY-MM'), focus: null });
              }}
              format="YYYY-MM"
              allowClear={false}
            />
          }
        >
          <Row gutter={24} align="middle" style={{ marginBottom: 16 }}>
            <Col span={8}>
              <Statistic
                title={`Total LOP for ${selectedMonth}`}
                value={lopData?.totalLopDays ?? 0}
                precision={1}
                valueStyle={{ color: token.colorError }}
                suffix="day(s)"
              />
            </Col>
            <Col span={16}>
              <Text type="secondary">
                Loss of pay (LOP) is automatically counted when leave balance falls below limit or
                policy dictates MARK_AS_LOP. These figures are sent directly to payroll for
                salary deductions.
              </Text>
            </Col>
          </Row>

          <Table
            rowKey="id"
            columns={lopColumns}
            dataSource={lopData?.deltaRows || []}
            loading={lopLoading}
            pagination={false}
            size="small"
          />
        </Card>

        {/* Consumption Ledger Section */}
        <Card
          type="inner"
          variant="borderless"
          title="Consumption Ledger"
          extra={
            <DatePicker
              picker="year"
              value={dayjs(String(selectedYear), 'YYYY')}
              onChange={(d) => {
                if (d) setView({ year: d.year(), focus: null });
              }}
              format="YYYY"
              allowClear={false}
            />
          }
        >
          <Table
            rowKey="id"
            columns={consumptionColumns}
            dataSource={consumptionRows}
            loading={consumptionLoading}
            pagination={{ pageSize: 10 }}
            rowClassName={(r) => (isFocusedRow(r?.leaveRequestId) ? 'row-focused' : '')}
            onRow={(r) => ({
              ref: isFocusedRow(r?.leaveRequestId) ? focusedRowRef : undefined,
            })}
          />
        </Card>
      </Space>
    </Card>
  );
}
