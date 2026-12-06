import { useCallback, useEffect, useState } from 'react';
import { Button, Card, Input, Select, Space, Table, Tag, Typography, theme } from 'antd';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { formatPercent } from '../settings/TdsRatesScreen.jsx';
import { payeeService } from './payeeService.js';
import { PayeeDrawer } from './PayeeDrawer.jsx';
import { PanStatusTag } from './PanStatusTag.jsx';
import {
  MANAGE_ACTION,
  PAN_STATUS_FILTER_OPTIONS,
  STATUS_FILTER_OPTIONS,
  TYPE_FILTER_OPTIONS,
  TYPE_LABELS,
} from './payeeLabels.js';

const { Text } = Typography;

/**
 * Payroll → Payees (W-125.6 §5): consultants, contractors and directors paid outside the salary pay run. A linked
 * payee is a non-employee person whose name, PAN and bank are read from the employee record; an outside payee holds
 * its own. "New payee" and every write in the drawer need `payroll.payee.manage`.
 */
export function PayeesPage() {
  const { token } = theme.useToken();
  const canManage = useCan(MANAGE_ACTION);

  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [kinds, setKinds] = useState([]);
  const [filters, setFilters] = useState({ type: 'ALL', kind: 'ALL', status: 'ACTIVE', pan_status: 'ALL', q: '' });
  const [search, setSearch] = useState('');
  const [drawer, setDrawer] = useState({ open: false, id: null });

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const list = await payeeService.list(filters);
      setRows(Array.isArray(list) ? list : []);
    } catch (err) {
      setRows([]);
      setLoadError(readError(err, 'Could not load the payees'));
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
    return () => {
      live = false;
    };
  }, []);

  const setFilter = (key) => (value) => setFilters((prev) => ({ ...prev, [key]: value }));

  const columns = [
    {
      title: 'Name',
      key: 'name',
      render: (_, row) => (
        <Space direction="vertical" size={0}>
          <Button
            type="link"
            style={{ padding: 0, height: 'auto' }}
            onClick={() => setDrawer({ open: true, id: row.id })}
            data-testid={`open-payee-${row.id}`}
          >
            {row.name || row.legal_name || EMPTY}
          </Button>
          {row.employee_number && (
            <Text type="secondary" style={{ fontSize: 12 }}>
              {row.employee_number}
            </Text>
          )}
        </Space>
      ),
    },
    { title: 'Type', dataIndex: 'payee_type', key: 'type', render: (v) => TYPE_LABELS[v] || v || EMPTY },
    {
      title: 'Payment kind',
      key: 'kind',
      render: (_, row) => row.default_kind_name || row.default_kind_code || EMPTY,
    },
    { title: 'PAN', dataIndex: 'pan_status', key: 'pan_status', render: (v) => <PanStatusTag status={v} /> },
    {
      title: 'Own rate',
      dataIndex: 'own_rate_percent',
      key: 'own_rate',
      render: (v) => (v === null || v === undefined ? <Text type="secondary">Company rate</Text> : formatPercent(String(v))),
    },
    {
      title: 'Status',
      key: 'status',
      render: (_, row) =>
        row.status === 'CLOSED' ? (
          <Tag>Closed{row.closed_on ? ` from ${formatDate(row.closed_on)}` : ''}</Tag>
        ) : (
          <Tag color="green">Active</Tag>
        ),
    },
  ];

  const kindFilterOptions = [
    { value: 'ALL', label: 'All payment kinds' },
    ...kinds.map((k) => ({ value: k.kind_code, label: k.name })),
  ];

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG, maxWidth: 1200, margin: '0 auto' }}>
      <PageHeader
        title="Payees"
        count={loading || loadError ? undefined : String(rows.length)}
        subtitle="Consultants, contractors and directors paid outside the salary pay run, with their PAN, TDS rate and lower-deduction certificates."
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
                onClick={() => setDrawer({ open: true, id: null })}
                data-testid="btn-new-payee"
              >
                New payee
              </Button>
            )}
          </Space>
        }
      />

      <Card variant="borderless" style={{ marginBottom: token.margin }}>
        <Space wrap>
          <Input.Search
            aria-label="Search payees"
            placeholder="Search by name, number or PAN"
            allowClear
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            onSearch={(value) => setFilter('q')(value)}
            style={{ width: 260 }}
          />
          <Select aria-label="Type" options={TYPE_FILTER_OPTIONS} value={filters.type} onChange={setFilter('type')} style={{ width: 160 }} />
          <Select
            aria-label="Payment kind filter"
            options={kindFilterOptions}
            value={filters.kind}
            onChange={setFilter('kind')}
            style={{ width: 240 }}
          />
          <Select
            aria-label="PAN status"
            options={PAN_STATUS_FILTER_OPTIONS}
            value={filters.pan_status}
            onChange={setFilter('pan_status')}
            style={{ width: 170 }}
          />
          <Select
            aria-label="Status"
            options={STATUS_FILTER_OPTIONS}
            value={filters.status}
            onChange={setFilter('status')}
            style={{ width: 150 }}
          />
        </Space>
      </Card>

      {loadError ? (
        <LoadError title="Could not load the payees" error={loadError} onRetry={load} />
      ) : (
        <Card variant="borderless">
          <Table
            dataSource={rows}
            columns={columns}
            rowKey="id"
            loading={loading}
            pagination={rows.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
            scroll={{ x: 'max-content' }}
            locale={{ emptyText: 'No payees match. Add consultants, contractors and directors with New payee.' }}
          />
        </Card>
      )}

      <PayeeDrawer
        open={drawer.open}
        payeeId={drawer.id}
        onClose={() => setDrawer({ open: false, id: null })}
        onSaved={(saved) => {
          if (saved?.id && !drawer.id) setDrawer({ open: true, id: saved.id });
          load();
        }}
      />
    </div>
  );
}

export default PayeesPage;
