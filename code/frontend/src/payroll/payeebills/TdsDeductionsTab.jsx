import { useCallback, useEffect, useState } from 'react';
import { Button, Card, Select, Space, Table, Tag, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { PanStatusTag } from '../payees/PanStatusTag.jsx';
import { payeeBillService } from './payeeBillService.js';
import { QUARTER_OPTIONS, quarterOf, reasonText, shortPercent, yearOptions } from './payeeBillLabels.js';

const { Text } = Typography;

const GREY = { opacity: 0.5 };

/**
 * TDS deductions (W-125.7 §2 row 7): the deduction ledger of a quarter, with the deposit due date (the 7th of next
 * month; 30 April for March). A below-threshold row later taxed by a catch-up is greyed and marked superseded.
 */
export function TdsDeductionsTab() {
  const years = yearOptions();
  const [year, setYear] = useState(years[0]?.value);
  const [quarter, setQuarter] = useState(quarterOf());
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const list = await payeeBillService.deductions(year, quarter);
      setRows(Array.isArray(list) ? list : []);
    } catch (err) {
      setRows([]);
      setLoadError(readError(err, 'Could not load the TDS deductions'));
    } finally {
      setLoading(false);
    }
  }, [year, quarter]);

  useEffect(() => {
    load();
  }, [load]);

  const columns = [
    {
      title: 'Payee',
      key: 'payee',
      render: (_, r) => (
        <Space direction="vertical" size={0}>
          <Text>{r.payee_name || EMPTY}</Text>
          {r.invoice_number && (
            <Text type="secondary" style={{ fontSize: 12 }}>
              {r.invoice_number}
            </Text>
          )}
        </Space>
      ),
    },
    { title: 'Payment kind', key: 'kind', render: (_, r) => r.kind_name || r.kind_code || EMPTY },
    { title: 'PAN', dataIndex: 'pan_status', key: 'pan', render: (v) => <PanStatusTag status={v} /> },
    { title: 'Amount', dataIndex: 'amount', key: 'amount', align: 'right', render: (v) => formatMoney(v) },
    { title: 'Rate', dataIndex: 'rate_percent', key: 'rate', align: 'right', render: (v) => shortPercent(v) },
    { title: 'Why', key: 'reason', render: (_, r) => reasonText(r) },
    { title: 'TDS', dataIndex: 'tds_amount', key: 'tds', align: 'right', render: (v) => formatMoney(v) },
    { title: 'Deducted on', dataIndex: 'deduction_date', key: 'deducted', render: (v) => formatDate(v) },
    {
      title: 'Deposit by',
      dataIndex: 'deposit_due_date',
      key: 'due',
      render: (v) => <span data-testid="deposit-due">{formatDate(v)}</span>,
    },
    {
      title: '',
      key: 'tags',
      render: (_, r) => (
        <Space size={4} wrap>
          {r.catch_up && <Tag color="purple">Catch-up</Tag>}
          {r.source === 'OPENING' && <Tag>Opening entry</Tag>}
          {r.bill_source === 'TIMESHEET' && <Tag>Timesheet</Tag>}
          {r.superseded_by && <Tag data-testid="superseded-tag">Superseded by catch-up</Tag>}
        </Space>
      ),
    },
  ];

  return (
    <>
      <Card variant="borderless" style={{ marginBottom: 12 }}>
        <Space wrap>
          <Select aria-label="Tax year" options={years} value={year} onChange={setYear} style={{ width: 130 }} />
          <Select
            aria-label="Quarter"
            options={QUARTER_OPTIONS}
            value={quarter}
            onChange={setQuarter}
            style={{ width: 150 }}
          />
          <Button icon={<ReloadOutlined />} onClick={load} loading={loading}>
            Refresh
          </Button>
        </Space>
      </Card>
      {loadError ? (
        <LoadError title="Could not load the TDS deductions" error={loadError} onRetry={load} />
      ) : (
        <Card variant="borderless">
          <Table
            dataSource={rows}
            columns={columns}
            rowKey="id"
            loading={loading}
            onRow={(r) => (r.superseded_by ? { style: GREY, 'data-superseded': 'true' } : {})}
            pagination={rows.length > 50 ? { pageSize: 50, showSizeChanger: false } : false}
            scroll={{ x: 'max-content' }}
            locale={{ emptyText: 'No TDS deductions in this quarter. Approved bills write them.' }}
          />
        </Card>
      )}
    </>
  );
}

export default TdsDeductionsTab;
