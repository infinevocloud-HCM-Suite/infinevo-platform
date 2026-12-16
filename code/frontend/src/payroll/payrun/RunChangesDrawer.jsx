import { useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Alert, Drawer, Segmented, Space, Spin, Table, Tag, Typography } from 'antd';
import { payrunService } from './payrunService.js';

const { Text } = Typography;

function formatAmount(val) {
  if (val === null || val === undefined) return '—';
  const num = Number(val);
  return Number.isFinite(num)
    ? `₹${num.toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
    : String(val);
}

/**
 * Line-by-line "What changed?" comparison drawer (W-114.36).
 */
export function RunChangesDrawer({ open, payrunId, onClose }) {
  const [compareWith, setCompareWith] = useState('PREVIOUS_COMPUTE');
  const [loading, setLoading] = useState(false);
  const [data, setData] = useState(null);
  const [emptyMessage, setEmptyMessage] = useState(null);

  useEffect(() => {
    if (!open || !payrunId) return;
    let cancelled = false;
    setLoading(true);
    setEmptyMessage(null);

    payrunService
      .comparison(payrunId, compareWith)
      .then((res) => {
        if (!cancelled) {
          setData(res);
          setEmptyMessage(null);
        }
      })
      .catch((err) => {
        if (cancelled) return;
        setData(null);
        setEmptyMessage(err?.message || 'Nothing to compare');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [open, payrunId, compareWith]);

  const columns = [
    {
      title: 'Employee',
      key: 'employee',
      render: (_, row) =>
        row.group_count > 1
          ? row.employee_name
          : [row.employee_number, row.employee_name].filter(Boolean).join(' · '),
    },
    {
      title: 'Kind',
      dataIndex: 'line_kind',
      key: 'line_kind',
      width: 110,
      render: (k) => <Tag>{k}</Tag>,
    },
    {
      title: 'Line',
      dataIndex: 'line_name',
      key: 'line_name',
    },
    {
      title: 'Before',
      dataIndex: 'before',
      key: 'before',
      align: 'right',
      render: (v) => formatAmount(v),
    },
    {
      title: 'Now',
      dataIndex: 'now',
      key: 'now',
      align: 'right',
      render: (v) => formatAmount(v),
    },
  ];

  return (
    <Drawer
      title="What changed?"
      open={open}
      onClose={onClose}
      width={720}
      data-testid="run-changes-drawer"
    >
      <Space direction="vertical" size="middle" style={{ width: '100%' }}>
        <Segmented
          value={compareWith}
          onChange={setCompareWith}
          options={[
            { label: 'Previous compute', value: 'PREVIOUS_COMPUTE' },
            { label: "Last month's paid run", value: 'LAST_PAID' },
          ]}
        />

        {loading ? (
          <div style={{ textAlign: 'center', padding: 32 }}>
            <Spin />
          </div>
        ) : emptyMessage ? (
          <Alert type="info" showIcon message={emptyMessage} data-testid="run-changes-empty" />
        ) : data ? (
          <>
            <Space wrap>
              <Text>
                Net before: <Text strong>{formatAmount(data.net_before)}</Text>
              </Text>
              <Text>→</Text>
              <Text>
                Net now: <Text strong>{formatAmount(data.net_now)}</Text>
              </Text>
              {data.baseline_period && <Tag>{`Baseline: ${data.baseline_period}`}</Tag>}
            </Space>

            {Array.isArray(data.added) && data.added.length > 0 && (
              <div>
                <Text strong>Added: </Text>
                <Text type="secondary">
                  {data.added.map((e) => [e.employee_number, e.employee_name].filter(Boolean).join(' · ')).join(', ')}
                </Text>
              </div>
            )}

            {Array.isArray(data.removed) && data.removed.length > 0 && (
              <div>
                <Text strong>Removed: </Text>
                <Text type="secondary">
                  {data.removed.map((e) => [e.employee_number, e.employee_name].filter(Boolean).join(' · ')).join(', ')}
                </Text>
              </div>
            )}

            <Table
              size="small"
              rowKey={(r, i) => `${r.employee_number}-${r.line_kind}-${r.line_name}-${i}`}
              columns={columns}
              dataSource={data.rows || []}
              pagination={false}
              locale={{ emptyText: 'No line differences found' }}
            />
          </>
        ) : null}
      </Space>
    </Drawer>
  );
}

RunChangesDrawer.propTypes = {
  open: PropTypes.bool.isRequired,
  payrunId: PropTypes.string,
  onClose: PropTypes.func.isRequired,
};
