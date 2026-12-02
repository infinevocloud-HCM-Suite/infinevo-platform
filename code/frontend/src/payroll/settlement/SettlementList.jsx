import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Button, Card, Select, Space, Table, Typography, theme } from 'antd';
import { PlusOutlined, ReloadOutlined, WarningOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { MoneyText } from '@shared/ui/MoneyText.jsx';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { formatDate } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { settlementService } from './settlementService.js';
import {
  STATUS_OPTIONS,
  employeeTitle,
  isPositive,
  reasonLabel,
  unpaidSalaryShort,
  unpaidSalaryWarning,
} from './settlementLabels.js';

const { Text } = Typography;

/**
 * Final settlements (W-90 §10): every settlement of the company with its status and what is paid
 * or still owed by the employee. "Start settlement" needs `payroll.settlement.manage`.
 */
export function SettlementList() {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canManage = useCan('payroll.settlement.manage');

  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [status, setStatus] = useState('ALL');

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const data = await settlementService.list(status === 'ALL' ? undefined : status);
      setRows(Array.isArray(data) ? data : []);
    } catch (err) {
      setRows([]);
      setLoadError(readError(err, 'Could not load the settlements'));
    } finally {
      setLoading(false);
    }
  }, [status]);

  useEffect(() => {
    load();
  }, [load]);

  const columns = [
    {
      title: 'Employee',
      key: 'employee',
      render: (_, row) => (
        <Link to={`/payroll/settlements/${encodeURIComponent(row.id)}`}>{employeeTitle(row.employee)}</Link>
      ),
    },
    {
      title: 'Last working day',
      dataIndex: 'lastWorkingDay',
      key: 'lastWorkingDay',
      render: (value) => formatDate(value),
    },
    { title: 'Reason', dataIndex: 'reason', key: 'reason', render: (value) => reasonLabel(value) },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (value, row) => (
        <Space direction="vertical" size={token.marginXXS}>
          <StatusTag status={value} />
          {row.unpaidSalaryMonth && (
            <Text
              style={{ color: token.colorWarning }}
              title={unpaidSalaryWarning(row.unpaidSalaryMonth)}
              data-testid={`unpaid-salary-${row.id}`}
            >
              <WarningOutlined /> {unpaidSalaryShort(row.unpaidSalaryMonth)}
            </Text>
          )}
        </Space>
      ),
    },
    {
      title: 'Net payable',
      key: 'net',
      align: 'right',
      render: (_, row) => {
        const totals = row.totals || {};
        if (isPositive(totals.recoverableFromEmployee)) {
          return (
            <Text style={{ color: token.colorWarning }} data-testid={`to-recover-${row.id}`}>
              To recover <MoneyText value={totals.recoverableFromEmployee} />
            </Text>
          );
        }
        return <MoneyText value={totals.netPayable} />;
      },
    },
    { title: 'Created on', dataIndex: 'createdAt', key: 'createdAt', render: (value) => formatDate(value) },
  ];

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG, maxWidth: 1200, margin: '0 auto' }}>
      <PageHeader
        title="Final settlements"
        count={loading || loadError ? undefined : String(rows.length)}
        subtitle="The last pay of employees who are leaving: unused leave, gratuity, notice, recoveries and tax."
        actions={
          <Space wrap>
            <Button icon={<ReloadOutlined />} onClick={load} loading={loading} className="btn-spring">
              Refresh
            </Button>
            {canManage && (
              <Button
                type="primary"
                icon={<PlusOutlined />}
                className="btn-spring"
                onClick={() => navigate('/payroll/settlements/new')}
              >
                Start settlement
              </Button>
            )}
          </Space>
        }
      />

      <Card variant="borderless" style={{ marginBottom: token.margin }}>
        <Space align="center">
          <Text type="secondary">Status:</Text>
          <Select
            aria-label="Status"
            options={STATUS_OPTIONS}
            value={status}
            onChange={setStatus}
            style={{ width: 180 }}
          />
        </Space>
      </Card>

      {loadError ? (
        <LoadError title="Could not load the settlements" error={loadError} onRetry={load} />
      ) : (
        <Card variant="borderless">
          <Table
            dataSource={rows}
            columns={columns}
            rowKey="id"
            loading={loading}
            pagination={rows.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
            scroll={{ x: 'max-content' }}
            locale={{
              emptyText:
                status === 'ALL'
                  ? 'No final settlements yet. Start one when an employee is leaving.'
                  : 'No settlements with this status.',
            }}
          />
        </Card>
      )}
    </div>
  );
}

export default SettlementList;
