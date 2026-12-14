import { useEffect, useState, useCallback, useMemo } from 'react';
import { useNavigate, Link, useSearchParams } from 'react-router-dom';
import { useDispatch } from 'react-redux';
import {
  Table,
  Button,
  Space,
  Typography,
  Card,
  Tag,
  Select,
  Input,
  theme,
} from 'antd';
import { CheckOutlined, CloseOutlined, EyeOutlined } from '@ant-design/icons';
import { useCan, useHasModule, NotEntitled } from '@shell/screens';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { approvalService } from './approvalService.js';
import { setPendingCount, decrementPendingCount } from './approvalSlice.js';
import { DecideModal } from './DecideModal.jsx';
import { BulkDecideModal } from './BulkDecideModal.jsx';
import { getItemRoute } from './itemRoutes.js';
import { flowTypesFor } from './flowTypes.js';
import { formatDate, humanize } from '@shared/ui/format.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { buildReturnUrl, parsePositiveInt, useRowFocus } from '@shared/ui/listView.js';

const { Text } = Typography;

const FLOW_TYPE_COLORS = {
  LEAVE: 'blue',
  REGULARIZATION: 'purple',
  OVERTIME: 'orange',
  REIMBURSEMENT: 'green',
  PROOF_OF_INVESTMENT: 'cyan',
  PAY_RUN: 'geekblue',
  TIMESHEET: 'magenta',
  WORK_FROM_HOME: 'cyan',
  EXIT: 'volcano',
};

/** Flow types whose name in the inbox is not the humanized key (W-103: EXIT is a resignation). */
const FLOW_TYPE_LABELS = {
  EXIT: 'Resignation',
};

const formatSummary = (str) => {
  if (!str) return str;
  return str.replace('WORK_FROM_HOME Request', 'Work From Home Request');
};

/** The server's largest page (ApprovalController caps size at 100). */
const FILTER_LOAD_SIZE = 100;

const MAX_BULK_SIZE = 50;
// EXIT (W-103) is left out on purpose: a resignation's last working day is agreed one at a time.
const BULK_FLOW_TYPES = new Set([
  'LEAVE',
  'WORK_FROM_HOME',
  'REGULARIZATION',
  'OVERTIME',
  'TIMESHEET',
]);

const DEFAULT_PAGE_SIZE = 15;

export function readInboxView(params) {
  return {
    page: parsePositiveInt(params.get('page'), 1),
    pageSize: parsePositiveInt(params.get('size'), DEFAULT_PAGE_SIZE),
    flowTypeFilter: params.get('flowType') || null,
    nameFilter: params.get('q') || '',
    focusId: params.get('focus') || null,
  };
}

export function writeInboxView(view) {
  const next = {};
  if (view.nameFilter) next.q = view.nameFilter;
  if (view.flowTypeFilter) next.flowType = view.flowTypeFilter;
  if (view.page > 1) next.page = String(view.page);
  if (view.pageSize !== DEFAULT_PAGE_SIZE) next.size = String(view.pageSize);
  if (view.focusId) next.focus = view.focusId;
  return next;
}

export function Inbox() {
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const dispatch = useDispatch();
  const canDecide = useCan('core.approval.decide');
  const hasHrms = useHasModule('HRMS');
  const hasPayroll = useHasModule('PAYROLL');

  // The modules narrow the filter's choices only. The rows are whatever the server assigned to
  // this user: a step waiting on them is never hidden on the strength of a guess about modules.
  const filterOptions = useMemo(
    () => flowTypesFor({ hasHrms, hasPayroll }).map((flow) => ({ label: flow.label, value: flow.key })),
    [hasHrms, hasPayroll],
  );

  const view = readInboxView(searchParams);
  const { page, pageSize, flowTypeFilter, nameFilter, focusId } = view;
  const setView = useCallback(
    (changes) => {
      const current = readInboxView(searchParams);
      setSearchParams(writeInboxView({ ...current, ...changes }), { replace: true });
    },
    [searchParams, setSearchParams]
  );

  const [loading, setLoading] = useState(false);
  const [data, setData] = useState([]);
  const [total, setTotal] = useState(0);
  const filtering = Boolean(flowTypeFilter) || nameFilter.trim() !== '';
  const { rowClassName, rowRefFor } = useRowFocus(focusId, loading, data);

  // Decide modal state
  const [decideModal, setDecideModal] = useState({
    open: false,
    decision: 'APPROVED',
    step: null,
  });

  // Bulk selection & modal state
  const [selectedRowKeys, setSelectedRowKeys] = useState([]);
  const [selectedSteps, setSelectedSteps] = useState([]);
  const [bulkModal, setBulkModal] = useState({
    open: false,
    decision: 'APPROVED',
  });

  const loadPending = useCallback(async () => {
    if (!canDecide) return;
    setLoading(true);
    try {
      const res = filtering
        ? await approvalService.pending(0, FILTER_LOAD_SIZE)
        : await approvalService.pending(page - 1, pageSize);
      const items = res?.content || (Array.isArray(res) ? res : []);
      const count = res?.totalElements ?? items.length;
      setData(items);
      setTotal(count);
      dispatch(setPendingCount(count));
    } catch (err) {
      await errorMsg(err);
    } finally {
      setLoading(false);
    }
  }, [canDecide, page, pageSize, dispatch, filtering]);

  useEffect(() => {
    loadPending();
  }, [loadPending]);

  const handleOpenDecide = (step, decision) => {
    setDecideModal({
      open: true,
      decision,
      step,
    });
  };

  const handleDecideSuccess = async () => {
    const decision = decideModal.decision;
    setDecideModal({ open: false, decision: 'APPROVED', step: null });
    // The decided step may also be ticked for bulk; a stale tick would fail the next bulk submit.
    clearSelection();
    dispatch(decrementPendingCount());
    await successMsg(
      'Decision Recorded',
      `Request has been ${decision.toLowerCase()} successfully.`
    );
    loadPending();
  };

  const handleDecideAlreadyDecided = () => {
    setDecideModal({ open: false, decision: 'APPROVED', step: null });
    clearSelection();
    loadPending();
  };

  const clearSelection = () => {
    setSelectedRowKeys([]);
    setSelectedSteps([]);
  };

  const handleBulkDecideSuccess = async (res) => {
    const count = res?.decidedCount ?? selectedRowKeys.length;
    setBulkModal({ open: false, decision: 'APPROVED' });
    clearSelection();
    await successMsg('Decision Recorded', `${count} approvals recorded`);
    loadPending();
  };

  // A failed bulk call usually means a ticked step was decided elsewhere; drop the stale
  // selection so the approver re-ticks from the refreshed list instead of retrying it.
  const handleBulkDecideError = () => {
    setBulkModal({ open: false, decision: 'APPROVED' });
    clearSelection();
    loadPending();
  };

  // Filter by the selected flow type and by the employee's name (or employee ID), case-insensitive
  const filteredData = useMemo(() => {
    const needle = nameFilter.trim().toLowerCase();
    return data.filter(
      (item) =>
        (!flowTypeFilter || item.flowType === flowTypeFilter) &&
        (!needle ||
          String(item.subjectEmployeeName || '').toLowerCase().includes(needle) ||
          String(item.subjectEmployeeId || '').toLowerCase().includes(needle)),
    );
  }, [data, flowTypeFilter, nameFilter]);

  const columns = [
    {
      title: 'Flow Type',
      dataIndex: 'flowType',
      key: 'flowType',
      width: 160,
      render: (flowType) => {
        const type = flowType || 'GENERAL';
        return <Tag color={FLOW_TYPE_COLORS[type] || 'default'}>{FLOW_TYPE_LABELS[type] || humanize(type)}</Tag>;
      },
    },
    {
      title: 'Subject / Ref',
      key: 'itemRef',
      render: (_, record) => {
        const from = buildReturnUrl('/approvals', writeInboxView({ ...view, focusId: record.id }));
        return (
          <Space direction="vertical" size={2}>
            <Link to={`/approvals/${record.instanceId}`} state={{ from }} id={`link-instance-${record.id}`}>
              <Text strong>{formatSummary(record.summary || record.itemRef) || `Instance #${record.instanceId?.substring(0, 8)}`}</Text>
            </Link>
            {record.assigneeRoleName && (
              <Tag color="geekblue" style={{ width: 'fit-content' }}>
                {`For role: ${record.assigneeRoleName}`}
              </Tag>
            )}
            {record.subjectEmployeeId && (
              <Text type="secondary" style={{ fontSize: 12 }}>
                {record.subjectEmployeeName
                  ? `Employee: ${record.subjectEmployeeName}`
                  : `Employee ID: ${record.subjectEmployeeId}`}
              </Text>
            )}
          </Space>
        );
      },
    },
    {
      title: 'Step',
      key: 'stepIndex',
      width: 130,
      render: (_, record) => {
        const stepNum = (record.stepIndex ?? 0) + 1;
        return record.totalSteps ? `Step ${stepNum} of ${record.totalSteps}` : `Step ${stepNum}`;
      },
    },
    {
      title: 'Waiting Since',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 160,
      render: (date) => formatDate(date),
    },
    {
      title: 'Actions',
      key: 'actions',
      width: 220,
      render: (_, record) => {
        const type = record.flowType;
        const itemRoute = record.itemId ? getItemRoute(type, record.itemId) : null;

        return (
          <Space size="small">
            {canDecide && (
              <>
                <Button
                  type="primary"
                  size="small"
                  icon={<CheckOutlined />}
                  onClick={() => handleOpenDecide(record, 'APPROVED')}
                  id={`btn-approve-${record.id}`}
                  className="btn-spring"
                  style={{
                    background: token.colorSuccess,
                    borderColor: token.colorSuccess,
                    borderRadius: 6,
                    fontWeight: 600,
                  }}
                >
                  Approve
                </Button>
                <Button
                  danger
                  size="small"
                  icon={<CloseOutlined />}
                  onClick={() => handleOpenDecide(record, 'REJECTED')}
                  id={`btn-reject-${record.id}`}
                  className="btn-spring"
                  style={{ borderRadius: 6, fontWeight: 600 }}
                >
                  Reject
                </Button>
              </>
            )}
            {itemRoute && (
              <Button
                type="link"
                size="small"
                icon={<EyeOutlined />}
                onClick={() => {
                  const from = buildReturnUrl('/approvals', writeInboxView({ ...view, focusId: record.id }));
                  navigate(itemRoute, { state: { from } });
                }}
                id={`btn-view-item-${record.id}`}
              >
                View Item
              </Button>
            )}
          </Space>
        );
      },
    },
  ];

  if (!canDecide) {
    return <NotEntitled />;
  }

  return (
    <Card variant="borderless" className="saas-card saas-page-container">
      <PageHeader
        title="Pending Approvals"
        subtitle="Review and decide requests waiting on your approval."
        count={`${total} pending`}
        actions={
          <Space wrap>
          <Input.Search
            id="input-employee-filter"
            allowClear
            placeholder="Search employee name"
            style={{ width: 220 }}
            value={nameFilter}
            onChange={(e) => {
              setView({ nameFilter: e.target.value, page: 1, focusId: null });
              clearSelection();
            }}
          />
          <Select
            id="select-flow-type-filter"
            allowClear
            placeholder="Filter by Flow Type"
            style={{ width: 220 }}
            value={flowTypeFilter}
            onChange={(val) => {
              setView({ flowTypeFilter: val ?? null, page: 1, focusId: null });
              clearSelection();
            }}
            options={filterOptions}
          />
          </Space>
        }
      />

      {canDecide && selectedRowKeys.length > 0 && (
        <div
          id="bulk-actions-toolbar"
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            flexWrap: 'wrap',
            gap: 12,
            marginBottom: 16,
            padding: '10px 14px',
            borderRadius: 8,
            border: `1px solid ${token.colorBorderSecondary}`,
            backgroundColor: token.colorFillAlter,
          }}
        >
          <Space>
            <Text strong>{selectedRowKeys.length} selected</Text>
            {selectedRowKeys.length > MAX_BULK_SIZE && (
              <Text type="danger">Select 50 or fewer</Text>
            )}
          </Space>
          <Space>
            <Button
              id="btn-bulk-approve"
              type="primary"
              size="small"
              icon={<CheckOutlined />}
              disabled={selectedRowKeys.length > MAX_BULK_SIZE}
              onClick={() => setBulkModal({ open: true, decision: 'APPROVED' })}
            >
              {`Approve Selected (${selectedRowKeys.length})`}
            </Button>
            <Button
              id="btn-bulk-reject"
              danger
              size="small"
              icon={<CloseOutlined />}
              disabled={selectedRowKeys.length > MAX_BULK_SIZE}
              onClick={() => setBulkModal({ open: true, decision: 'REJECTED' })}
            >
              {`Reject Selected (${selectedRowKeys.length})`}
            </Button>
            <Button
              id="btn-bulk-clear"
              size="small"
              onClick={clearSelection}
            >
              Clear
            </Button>
          </Space>
        </div>
      )}

      <Table
        dataSource={filteredData}
        columns={columns}
        rowKey="id"
        loading={loading}
        rowClassName={(record) => rowClassName(record)}
        onRow={(record) => ({
          'data-testid': `approval-row-${record.id}`,
          ref: rowRefFor(record.id),
        })}
        rowSelection={
          canDecide
            ? {
                selectedRowKeys,
                preserveSelectedRowKeys: false,
                onChange: (keys, rows) => {
                  setSelectedRowKeys(keys);
                  setSelectedSteps(rows);
                },
                getCheckboxProps: (record) => {
                  const allowed = BULK_FLOW_TYPES.has(record.flowType);
                  return {
                    disabled: !allowed,
                    title: allowed
                      ? undefined
                      : 'Reimbursement, proof of investment, and pay run approvals must be decided individually.',
                  };
                },
              }
            : undefined
        }
        pagination={
          filtering
            ? {
                current: page,
                pageSize,
                onChange: (p, s) => {
                  setView({ page: s === pageSize ? p : 1, pageSize: s, focusId: null });
                  clearSelection();
                },
              }
            : {
                current: page,
                pageSize,
                total,
                onChange: (p, s) => {
                  setView({ page: s === pageSize ? p : 1, pageSize: s, focusId: null });
                  clearSelection();
                },
              }
        }
      />

      {decideModal.step && (
        <DecideModal
          open={decideModal.open}
          decision={decideModal.decision}
          step={decideModal.step}
          onCancel={() => setDecideModal({ open: false, decision: 'APPROVED', step: null })}
          onSuccess={handleDecideSuccess}
          onAlreadyDecided={handleDecideAlreadyDecided}
        />
      )}

      {bulkModal.open && (
        <BulkDecideModal
          open={bulkModal.open}
          decision={bulkModal.decision}
          steps={selectedSteps}
          onCancel={() => setBulkModal({ open: false, decision: 'APPROVED' })}
          onSuccess={handleBulkDecideSuccess}
          onError={handleBulkDecideError}
        />
      )}
    </Card>
  );
}
