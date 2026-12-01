import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Button, Drawer, Popconfirm, Result, Skeleton, Space, Table, Tabs, Tag, Typography, message } from 'antd';
import { DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons';
import { claimService } from './claimService.js';
import { deductionService } from './deductionService.js';
import { ClaimForm } from './ClaimForm.jsx';
import { ClaimDescriptions } from './ClaimDetail.jsx';
import { claimStatus, deductionStatus, deductionTypeLabel } from './claimLabels.js';
import { readError } from '../tax/apiError.js';
import { EMPTY, formatDate, formatMonth } from '@shared/ui/format.js';
import { MoneyText } from '@shared/ui/MoneyText.jsx';

const { Text } = Typography;

/** Loads a list once and on demand; on failure the rows are cleared, never filled in (DEBT-031). */
function useList(fetch, fallback) {
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await fetch();
      setRows(Array.isArray(data) ? data : []);
    } catch (err) {
      setRows([]);
      setError(readError(err, fallback).message);
    } finally {
      setLoading(false);
    }
  }, [fetch, fallback]);

  useEffect(() => {
    load();
  }, [load]);

  return { rows, loading, error, load };
}

function LoadError({ title, error, onRetry }) {
  return (
    <Result
      status="error"
      title={title}
      subTitle={error}
      extra={
        <Button type="primary" onClick={onRetry}>
          Retry
        </Button>
      }
    />
  );
}

LoadError.propTypes = {
  title: PropTypes.string.isRequired,
  error: PropTypes.string,
  onRetry: PropTypes.func.isRequired,
};

const fetchClaims = () => claimService.listOwn();
const fetchDeductions = () => deductionService.listOwn();

/**
 * The `/me` panel "Claims and deductions" (W-47.4 §5, § 13 decision 4): the employee's claims,
 * with detail and "New claim", and their deductions, read only.
 */
export function MyClaimsPanel() {
  const claims = useList(fetchClaims, 'Could not load your claims');
  const deductions = useList(fetchDeductions, 'Could not load your deductions');
  const [formOpen, setFormOpen] = useState(false);
  const [editingClaim, setEditingClaim] = useState(null);
  const [detail, setDetail] = useState(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState(null);
  const [detailId, setDetailId] = useState(null);

  const openDetail = useCallback(async (id) => {
    setDetailId(id);
    setDetail(null);
    setDetailError(null);
    setDetailLoading(true);
    try {
      setDetail(await claimService.getOwn(id));
    } catch (err) {
      setDetailError(readError(err, 'Could not load the claim').message);
    } finally {
      setDetailLoading(false);
    }
  }, []);

  const closeDetail = () => {
    setDetailId(null);
    setDetail(null);
    setDetailError(null);
  };

  const handleDelete = async (id) => {
    try {
      await claimService.deleteOwn(id);
      message.success('Claim deleted successfully');
      claims.load();
    } catch (err) {
      message.error(readError(err, 'Could not delete the claim').message);
    }
  };

  const claimColumns = [
    { title: 'Bill date', dataIndex: 'bill_date', key: 'bill_date', render: (v) => formatDate(v) },
    { title: 'Component', dataIndex: 'component_name', key: 'component_name', render: (v) => <Text strong>{v || EMPTY}</Text> },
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
    { title: 'Remarks', dataIndex: 'remarks', key: 'remarks', render: (v) => v || EMPTY },
    {
      title: 'Action',
      key: 'action',
      width: 140,
      render: (_, record) => {
        if (record.status === 'SUBMITTED') {
          return (
            <Space size="small" onClick={(e) => e.stopPropagation()}>
              <Button
                size="small"
                type="link"
                icon={<EditOutlined />}
                onClick={(e) => {
                  e.stopPropagation();
                  setEditingClaim(record);
                  setFormOpen(true);
                }}
              >
                Edit
              </Button>
              <Popconfirm
                title="Delete Claim"
                description="Are you sure you want to delete this submitted claim?"
                okText="Yes, Delete"
                cancelText="No"
                okButtonProps={{ danger: true }}
                onConfirm={(e) => {
                  e?.stopPropagation();
                  handleDelete(record.id);
                }}
              >
                <Button
                  size="small"
                  type="link"
                  danger
                  icon={<DeleteOutlined />}
                  onClick={(e) => e.stopPropagation()}
                >
                  Delete
                </Button>
              </Popconfirm>
            </Space>
          );
        }
        return <Text type="secondary">—</Text>;
      },
    },
  ];

  // A reversed deduction is struck through and carries its reversal date.
  const struck = (row, content) =>
    row.status === 'REVERSED' ? <Text delete>{content}</Text> : content;

  const deductionColumns = [
    { title: 'Period', dataIndex: 'period', key: 'period', render: (v, row) => struck(row, formatMonth(v)) },
    {
      title: 'Type',
      dataIndex: 'deduction_type',
      key: 'deduction_type',
      render: (v, row) => struck(row, deductionTypeLabel(v)),
    },
    {
      title: 'Amount',
      dataIndex: 'amount',
      key: 'amount',
      align: 'right',
      render: (v, row) => struck(row, <MoneyText value={v} />),
    },
    { title: 'Reason', dataIndex: 'reason', key: 'reason', render: (v, row) => struck(row, v || EMPTY) },
    {
      title: 'Status',
      dataIndex: 'status',
      key: 'status',
      render: (s, row) => {
        const tag = deductionStatus(s);
        return (
          <Space size={4}>
            <Tag color={tag.color}>{tag.label}</Tag>
            {s === 'REVERSED' && (
              <Text type="secondary" data-testid="reversed-on">
                on {formatDate(row.reversed_at)}
              </Text>
            )}
          </Space>
        );
      },
    },
  ];

  const items = [
    {
      key: 'claims',
      label: 'Claims',
      children: claims.error ? (
        <LoadError title="Could not load your claims" error={claims.error} onRetry={claims.load} />
      ) : (
        <>
          <Space style={{ marginBottom: 16 }}>
            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={() => {
                setEditingClaim(null);
                setFormOpen(true);
              }}
            >
              New claim
            </Button>
          </Space>
          <Table
            rowKey="id"
            size="middle"
            dataSource={claims.rows}
            columns={claimColumns}
            loading={claims.loading}
            onRow={(record) => ({ onClick: () => openDetail(record.id), style: { cursor: 'pointer' } })}
            pagination={{ pageSize: 10, hideOnSinglePage: true }}
          />
        </>
      ),
    },
    {
      key: 'deductions',
      label: 'Deductions',
      children: deductions.error ? (
        <LoadError title="Could not load your deductions" error={deductions.error} onRetry={deductions.load} />
      ) : (
        <Table
          rowKey="id"
          size="middle"
          dataSource={deductions.rows}
          columns={deductionColumns}
          loading={deductions.loading}
          pagination={{ pageSize: 10, hideOnSinglePage: true }}
        />
      ),
    },
  ];

  return (
    <div>
      <Tabs items={items} />
      <ClaimForm
        open={formOpen}
        claim={editingClaim}
        onClose={() => {
          setFormOpen(false);
          setEditingClaim(null);
        }}
        onSubmitted={() => claims.load()}
      />
      <Drawer title="Claim" open={Boolean(detailId)} onClose={closeDetail} width={560}>
        {detailLoading && <Skeleton active paragraph={{ rows: 6 }} />}
        {detailError && (
          <LoadError title="Could not load the claim" error={detailError} onRetry={() => openDetail(detailId)} />
        )}
        {detail && <ClaimDescriptions claim={detail} showEmployee={false} />}
      </Drawer>
    </div>
  );
}
