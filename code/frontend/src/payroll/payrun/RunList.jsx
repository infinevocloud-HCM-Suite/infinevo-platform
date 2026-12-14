import { useEffect, useState, useCallback } from 'react';
import { useNavigate, Link, useSearchParams } from 'react-router-dom';
import {
  Table,
  Button,
  Select,
  Segmented,
  Tag,
  Space,
  Typography,
  Card,
  Modal,
  DatePicker,
  Alert,
  Form,
  Row,
  Col,
} from 'antd';
import { PlusOutlined, ThunderboltOutlined, ReloadOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { payrunService } from './payrunService.js';
import { MidYearBanner } from '../priorpayroll/MidYearBanner.jsx';
import { EMPTY, formatDate, formatMonth, humanize, statusLabel } from '@shared/ui/format.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { MoneyText } from '@shared/ui/MoneyText.jsx';
import { buildReturnUrl, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

const STATUS_OPTIONS = [
  { label: 'All Statuses', value: 'ALL' },
  { label: 'DRAFT', value: 'DRAFT' },
  { label: 'LOCKED', value: 'LOCKED' },
  { label: 'COMPUTING', value: 'COMPUTING' },
  { label: 'COMPUTED', value: 'COMPUTED' },
  { label: 'FAILED', value: 'FAILED' },
  { label: 'APPROVED', value: 'APPROVED' },
  { label: 'PAID', value: 'PAID' },
  { label: 'CANCELLED', value: 'CANCELLED' },
];

// W-90.4: a final settlement run is its own type, not an off-cycle run.
export const RUN_TYPE_TAGS = {
  REGULAR: { label: 'Regular', color: 'blue' },
  OFF_CYCLE: { label: 'Off cycle', color: 'purple' },
  FINAL_SETTLEMENT: { label: 'Final settlement', color: 'gold' },
};

export function runTypeTag(type) {
  return RUN_TYPE_TAGS[type] || { label: humanize(type), color: 'blue' };
}

const STATUS_COLOR_MAP = {
  DRAFT: 'default',
  LOCKED: 'processing',
  COMPUTING: 'cyan',
  COMPUTED: 'blue',
  FAILED: 'error',
  APPROVED: 'orange',
  PAID: 'success',
  CANCELLED: 'default',
};

const VALID_RUN_STATUSES = ['ALL', 'DRAFT', 'LOCKED', 'COMPUTING', 'COMPUTED', 'FAILED', 'APPROVED', 'PAID', 'CANCELLED'];
const VALID_RUN_TYPES = ['ALL', 'REGULAR', 'OFF_CYCLE', 'FINAL_SETTLEMENT'];
const DEFAULT_PAGE_SIZE = 20;

export function readRunListView(params) {
  const status = params.get('status');
  const type = params.get('type');
  return {
    page: parsePositiveInt(params.get('page'), 1),
    pageSize: parsePositiveInt(params.get('size'), DEFAULT_PAGE_SIZE),
    statusFilter: VALID_RUN_STATUSES.includes(status) ? status : 'ALL',
    typeFilter: VALID_RUN_TYPES.includes(type) ? type : 'ALL',
    focusId: params.get('focus') || null,
  };
}

export function writeRunListView(view) {
  const next = {};
  if (view.statusFilter && view.statusFilter !== 'ALL') next.status = view.statusFilter;
  if (view.typeFilter && view.typeFilter !== 'ALL') next.type = view.typeFilter;
  if (view.page > 1) next.page = String(view.page);
  if (view.pageSize !== DEFAULT_PAGE_SIZE) next.size = String(view.pageSize);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

export function RunList() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const canExecute = useCan('payroll.run.execute');
  const canViewAmounts = useCan('payroll.run.view_amounts');

  const view = readRunListView(searchParams);
  const { page, pageSize, statusFilter, typeFilter, focusId } = view;
  const setView = useCallback(
    (changes) => {
      const current = readRunListView(searchParams);
      setSearchParams(writeRunListView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [loading, setLoading] = useState(false);
  const [data, setData] = useState([]);
  const [total, setTotal] = useState(0);
  const [loadError, setLoadError] = useState(null);
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, data);

  // New run modal state
  const [createModalOpen, setCreateModalOpen] = useState(false);
  const [createLoading, setCreateLoading] = useState(false);
  const [createError, setCreateError] = useState(null);
  const [is409Conflict, setIs409Conflict] = useState(false);
  const [selectedPeriod, setSelectedPeriod] = useState(null);

  const fetchRuns = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const res = await payrunService.list({
        status: statusFilter !== 'ALL' ? statusFilter : undefined,
        runType: typeFilter !== 'ALL' ? typeFilter : undefined,
        page: page - 1,
        size: pageSize,
      });
      const content = res?.content || (Array.isArray(res) ? res : []);
      setData(content);
      setTotal(res?.totalElements || res?.total_elements || content.length);
    } catch (err) {
      setData([]);
      setTotal(0);
      setLoadError(err?.message || 'Failed to load pay runs');
    } finally {
      setLoading(false);
    }
  }, [statusFilter, typeFilter, page, pageSize]);

  useEffect(() => {
    fetchRuns();
  }, [fetchRuns]);

  const handleCreateRun = async () => {
    if (!selectedPeriod) return;
    const periodStr = selectedPeriod.format('YYYY-MM');
    setCreateLoading(true);
    setCreateError(null);
    setIs409Conflict(false);

    try {
      const newRun = await payrunService.create({ period: periodStr });
      setCreateModalOpen(false);
      setSelectedPeriod(null);
      if (newRun?.id) {
        navigate(`/payroll/runs/${newRun.id}`);
      } else {
        fetchRuns();
      }
    } catch (err) {
      const isConflict =
        err?.status === 409 ||
        err?.code === 'CONFLICT' ||
        (err?.message && err.message.toLowerCase().includes('already exists')) ||
        (err?.message && err.message.toLowerCase().includes('schedule'));
      setIs409Conflict(isConflict);
      setCreateError(err?.message || 'Failed to create pay run');
    } finally {
      setCreateLoading(false);
    }
  };

  const columns = [
    {
      title: 'Period',
      dataIndex: 'period',
      key: 'period',
      render: (period) => <Text strong>{formatMonth(period)}</Text>,
    },
    {
      title: 'Pay Date',
      dataIndex: 'pay_date',
      key: 'pay_date',
      render: (date, record) => <Text>{formatDate(date || record.payDate)}</Text>,
    },
    {
      title: 'Type',
      dataIndex: 'run_type',
      key: 'run_type',
      render: (type, record) => {
        const val = type || record.runType || 'REGULAR';
        const tag = runTypeTag(val);
        return <Tag color={tag.color}>{tag.label}</Tag>;
      },
    },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (status) => (
        <Tag color={STATUS_COLOR_MAP[status] || 'default'}>
          {statusLabel(status)}
        </Tag>
      ),
    },
    {
      title: 'Employees (Inc / Skip)',
      key: 'counts',
      render: (_, record) => {
        const inc = record.included_count !== undefined ? record.included_count : record.includedCount ?? EMPTY;
        const skip = record.skipped_count !== undefined ? record.skipped_count : record.skippedCount ?? EMPTY;
        return <Text>{`${inc} / ${skip}`}</Text>;
      },
    },
    ...(canViewAmounts
      ? [
          {
            title: 'Net Total',
            dataIndex: 'total_net_pay',
            key: 'total_net_pay',
            align: 'right',
            render: (net, record) => {
              const val = net !== undefined ? net : record.totalNetPay;
              const status = record.status;
              const isComputed = status === 'COMPUTED' || status === 'APPROVED' || status === 'PAID';
              if (!isComputed || val === undefined || val === null) {
                return <Text type="secondary">{EMPTY}</Text>;
              }
              return <MoneyText value={val} />;
            },
          },
        ]
      : []),
  ];

  return (
    <div className="saas-page-container" style={{ padding: '24px', maxWidth: 1200, margin: '0 auto' }}>
      <PageHeader
        title="Pay Runs"
        actions={
          <Space>
            <Button icon={<ReloadOutlined />} onClick={fetchRuns} loading={loading} className="btn-spring">
              Refresh
            </Button>
            {canExecute && (
              <>
                <Button
                  type="primary"
                  icon={<PlusOutlined />}
                  onClick={() => {
                    setCreateError(null);
                    setIs409Conflict(false);
                    setCreateModalOpen(true);
                  }}
                  className="btn-spring"
                  style={{
                    boxShadow: '0 2px 8px rgba(37, 99, 235, 0.25)',
                    fontWeight: 600,
                  }}
                >
                  New Run
                </Button>
                <Button
                  icon={<ThunderboltOutlined />}
                  onClick={() => navigate('/payroll/runs/new-off-cycle')}
                  className="btn-spring"
                >
                  New Off-Cycle Run
                </Button>
              </>
            )}
          </Space>
        }
      />

      <Card variant="borderless" style={{ marginBottom: 20 }}>
        <Row gutter={[16, 16]} align="middle">
          <Col xs={24} sm={12} md={8}>
            <Space align="center" style={{ width: '100%' }}>
              <Text type="secondary">Status:</Text>
              <Select
                options={STATUS_OPTIONS}
                value={statusFilter}
                onChange={(val) => setView({ statusFilter: val, page: 1, focusId: null })}
                style={{ width: 160 }}
              />
            </Space>
          </Col>
          <Col xs={24} sm={12} md={10}>
            <Space align="center">
              <Text type="secondary">Type:</Text>
              <Segmented
                options={[
                  { label: 'All', value: 'ALL' },
                  { label: 'Regular', value: 'REGULAR' },
                  { label: 'Off-Cycle', value: 'OFF_CYCLE' },
                  { label: 'Final settlement', value: 'FINAL_SETTLEMENT' },
                ]}
                value={typeFilter}
                onChange={(val) => setView({ typeFilter: val, page: 1, focusId: null })}
              />
            </Space>
          </Col>
        </Row>
      </Card>

      {loadError && (
        <Alert
          message="Error loading pay runs"
          description={loadError}
          type="error"
          showIcon
          style={{ marginBottom: 16 }}
        />
      )}

      <MidYearBanner />

      <Card variant="borderless">
        <Table
          dataSource={data}
          columns={columns}
          rowKey="id"
          loading={loading}
          rowClassName={(record) => rowClassName(record)}
          onRow={(record) => ({
            onClick: () => {
              const from = buildReturnUrl('/payroll/runs', writeRunListView({ ...view, focusId: record.id }));
              navigate(`/payroll/runs/${record.id}`, { state: { from } });
            },
            style: { cursor: 'pointer' },
            'data-testid': `payrun-row-${record.id}`,
            ref: rowRefFor(record.id),
          })}
          pagination={{
            current: page,
            pageSize,
            total,
            onChange: (p, ps) => setView({ page: ps === pageSize ? p : 1, pageSize: ps, focusId: null }),
            showSizeChanger: true,
          }}
        />
      </Card>

      <Modal
        title="Create Regular Pay Run"
        open={createModalOpen}
        onOk={handleCreateRun}
        onCancel={() => {
          setCreateModalOpen(false);
          setSelectedPeriod(null);
          setCreateError(null);
          setIs409Conflict(false);
        }}
        confirmLoading={createLoading}
        okButtonProps={{ disabled: !selectedPeriod }}
      >
        <div style={{ marginTop: 16, marginBottom: 16 }}>
          {createError && (
            <Alert
              message={createError}
              description={
                is409Conflict ? (
                  <div style={{ marginTop: 8 }}>
                    <Link to="/payroll/settings/pay-schedule">
                      Configure Pay Schedule Settings
                    </Link>
                  </div>
                ) : null
              }
              type="error"
              showIcon
              style={{ marginBottom: 16 }}
            />
          )}

          <Form layout="vertical">
            <Form.Item label="Select Pay Period" required>
              <DatePicker
                picker="month"
                value={selectedPeriod}
                onChange={(date) => {
                  setSelectedPeriod(date);
                  setCreateError(null);
                  setIs409Conflict(false);
                }}
                style={{ width: '100%' }}
                placeholder="Choose Year and Month"
              />
            </Form.Item>
          </Form>
        </div>
      </Modal>
    </div>
  );
}
