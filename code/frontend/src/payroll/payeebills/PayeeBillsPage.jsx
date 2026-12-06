import { useCallback, useEffect, useState } from 'react';
import { Button, Card, Dropdown, Select, Space, Table, Tabs, Tag, Typography, theme } from 'antd';
import { DownOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { payeeService } from '../payees/payeeService.js';
import { payeeBillService } from './payeeBillService.js';
import { BillStatusTag, PayeeBillDrawer } from './PayeeBillDrawer.jsx';
import { OpeningEntryDrawer } from './OpeningEntryDrawer.jsx';
import { TimesheetBillDrawer } from './TimesheetBillDrawer.jsx';
import { TdsDeductionsTab } from './TdsDeductionsTab.jsx';
import { MANAGE_ACTION, QUARTER_OPTIONS, SOURCE_LABELS, STATUS_FILTER_OPTIONS, yearOptions } from './payeeBillLabels.js';

const { Text } = Typography;

/**
 * Payroll → Payee bills (W-125.7 §5): bills of consultants, contractors and directors paid outside the pay run, with
 * the TDS worked out on each, and the TDS deductions tab (the ledger by quarter). "New bill" needs
 * `payroll.payee_bill.manage`; reading needs `payroll.payee.read`, which HR holds too. The New bill menu offers Fixed
 * fee, From timesheet (W-125.9) and Opening entry. From timesheet stays until the hours endpoint answers 409
 * "Timesheets are not available" (a build without HRMS); after that the drawer has said so and the entry is hidden.
 */
export function PayeeBillsPage() {
  const { token } = theme.useToken();
  const canManage = useCan(MANAGE_ACTION);

  const years = yearOptions();
  const [tab, setTab] = useState('bills');
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [payees, setPayees] = useState([]);
  const [kinds, setKinds] = useState([]);
  const [filters, setFilters] = useState({
    payee_id: 'ALL',
    kind: 'ALL',
    status: 'ALL',
    financial_year: years[0]?.value ?? 'ALL',
    quarter: 'ALL',
  });
  const [drawer, setDrawer] = useState({ open: false, id: null });
  const [opening, setOpening] = useState(false);
  const [fromTimesheet, setFromTimesheet] = useState(false);
  const [timesheetsAvailable, setTimesheetsAvailable] = useState(true);
  const markTimesheetsUnavailable = useCallback(() => setTimesheetsAvailable(false), []);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const list = await payeeBillService.list(filters);
      setRows(Array.isArray(list) ? list : []);
    } catch (err) {
      setRows([]);
      setLoadError(readError(err, 'Could not load the bills'));
    } finally {
      setLoading(false);
    }
  }, [filters]);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    let live = true;
    payeeService.kinds().then((list) => {
      if (live) setKinds(list);
    });
    payeeService
      .list()
      .then((list) => {
        if (live) setPayees(Array.isArray(list) ? list : []);
      })
      .catch(() => {
        if (live) setPayees([]);
      });
    return () => {
      live = false;
    };
  }, []);

  const setFilter = (key) => (value) => setFilters((prev) => ({ ...prev, [key]: value }));

  const columns = [
    {
      title: 'Credit date',
      dataIndex: 'credit_date',
      key: 'credit_date',
      render: (v, row) => (
        <Button
          type="link"
          style={{ padding: 0, height: 'auto' }}
          onClick={() => setDrawer({ open: true, id: row.id })}
          data-testid={`open-bill-${row.id}`}
        >
          {formatDate(v)}
        </Button>
      ),
    },
    {
      title: 'Payee',
      key: 'payee',
      render: (_, row) => (
        <Space direction="vertical" size={0}>
          <Text>{row.payee_name || EMPTY}</Text>
          {row.invoice_number && (
            <Text type="secondary" style={{ fontSize: 12 }}>
              {row.invoice_number}
            </Text>
          )}
        </Space>
      ),
    },
    { title: 'Payment kind', key: 'kind', render: (_, row) => row.kind_name || row.kind_code || EMPTY },
    {
      title: 'Source',
      dataIndex: 'source',
      key: 'source',
      render: (v) => (v === 'FIXED_FEE' ? SOURCE_LABELS[v] : <Tag>{SOURCE_LABELS[v] || v || EMPTY}</Tag>),
    },
    { title: 'Bill total', dataIndex: 'total_amount', key: 'total', align: 'right', render: (v) => formatMoney(v) },
    { title: 'TDS', dataIndex: 'tds_amount', key: 'tds', align: 'right', render: (v) => formatMoney(v) },
    { title: 'Net payable', dataIndex: 'net_payable', key: 'net', align: 'right', render: (v) => formatMoney(v) },
    {
      title: 'Status',
      key: 'status',
      render: (_, row) => (
        <Space size={4} wrap>
          <BillStatusTag status={row.status} />
          {row.caught_up_by_bill_id && <Tag color="purple">Caught up</Tag>}
        </Space>
      ),
    },
  ];

  const newBillMenu = {
    items: [
      { key: 'fixed-fee', label: 'Fixed fee' },
      ...(timesheetsAvailable ? [{ key: 'from-timesheet', label: 'From timesheet' }] : []),
      { type: 'divider' },
      { key: 'opening', label: 'Opening entry' },
    ],
    onClick: ({ key }) => {
      if (key === 'fixed-fee') setDrawer({ open: true, id: null });
      if (key === 'from-timesheet') setFromTimesheet(true);
      if (key === 'opening') setOpening(true);
    },
  };

  const billsTab = (
    <>
      <Card variant="borderless" style={{ marginBottom: token.margin }}>
        <Space wrap>
          <Select
            aria-label="Payee filter"
            showSearch
            optionFilterProp="label"
            options={[
              { value: 'ALL', label: 'All payees' },
              ...payees.map((p) => ({ value: p.id, label: p.name || p.legal_name || p.id })),
            ]}
            value={filters.payee_id}
            onChange={setFilter('payee_id')}
            style={{ width: 220 }}
          />
          <Select
            aria-label="Payment kind filter"
            options={[{ value: 'ALL', label: 'All payment kinds' }, ...kinds.map((k) => ({ value: k.kind_code, label: k.name }))]}
            value={filters.kind}
            onChange={setFilter('kind')}
            style={{ width: 240 }}
          />
          <Select
            aria-label="Status"
            options={STATUS_FILTER_OPTIONS}
            value={filters.status}
            onChange={setFilter('status')}
            style={{ width: 150 }}
          />
          <Select
            aria-label="Tax year"
            options={[{ value: 'ALL', label: 'All years' }, ...years]}
            value={filters.financial_year}
            onChange={setFilter('financial_year')}
            style={{ width: 130 }}
          />
          <Select
            aria-label="Quarter"
            options={[{ value: 'ALL', label: 'All quarters' }, ...QUARTER_OPTIONS]}
            value={filters.quarter}
            onChange={setFilter('quarter')}
            style={{ width: 150 }}
          />
        </Space>
      </Card>
      {loadError ? (
        <LoadError title="Could not load the bills" error={loadError} onRetry={load} />
      ) : (
        <Card variant="borderless">
          <Table
            dataSource={rows}
            columns={columns}
            rowKey="id"
            loading={loading}
            pagination={rows.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
            scroll={{ x: 'max-content' }}
            locale={{ emptyText: 'No bills match. Raise a payee bill with New bill.' }}
          />
        </Card>
      )}
    </>
  );

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG, maxWidth: 1280, margin: '0 auto' }}>
      <PageHeader
        title="Payee bills"
        count={tab !== 'bills' || loading || loadError ? undefined : String(rows.length)}
        subtitle="Bills of consultants, contractors and directors paid outside the salary pay run, with the TDS worked out on each."
        actions={
          <Space wrap>
            {tab === 'bills' && (
              <Button icon={<ReloadOutlined />} onClick={load} loading={loading} className="btn-spring">
                Refresh
              </Button>
            )}
            {canManage && (
              <Dropdown menu={newBillMenu} trigger={['click']}>
                <Button type="primary" icon={<PlusOutlined />} className="btn-spring" data-testid="btn-new-bill">
                  New bill <DownOutlined />
                </Button>
              </Dropdown>
            )}
          </Space>
        }
      />

      <Tabs
        activeKey={tab}
        onChange={setTab}
        items={[
          { key: 'bills', label: 'Bills', children: billsTab },
          { key: 'deductions', label: 'TDS deductions', children: <TdsDeductionsTab /> },
        ]}
      />

      <PayeeBillDrawer
        open={drawer.open}
        billId={drawer.id}
        onClose={() => setDrawer({ open: false, id: null })}
        onSaved={(saved) => {
          if (saved?.id && !drawer.id) setDrawer({ open: true, id: saved.id });
          load();
        }}
      />
      <OpeningEntryDrawer open={opening} onClose={() => setOpening(false)} onSaved={load} />
      <TimesheetBillDrawer
        open={fromTimesheet}
        onClose={() => setFromTimesheet(false)}
        onUnavailable={markTimesheetsUnavailable}
        onCreated={(saved) => {
          setFromTimesheet(false);
          if (saved?.id) setDrawer({ open: true, id: saved.id });
          load();
        }}
      />
    </div>
  );
}

export default PayeeBillsPage;
