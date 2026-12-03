import { useCallback, useEffect, useState } from 'react';
import { Button, Card, Table, Typography, theme } from 'antd';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { performanceService } from './performanceService.js';
import { ratingText } from './performanceLabels.js';
import { RateReviewModal } from './RateReviewModal.jsx';

const { Text } = Typography;

/** What the action column offers for a review the caller cannot rate now. */
function waitingText(review) {
  if (review.cycleStatus === 'CLOSED' && review.status !== 'COMPLETED') return 'Cycle closed';
  if (review.status === 'PENDING_SELF_REVIEW') return 'Waiting for self-review';
  if (review.status === 'PENDING_MANAGER_REVIEW') return 'Rating deadline passed';
  return null;
}

/**
 * Team reviews (W-106.1 section 5): the reviews the signed-in manager is to rate. "Evaluate" shows only on a review
 * whose self-review is in, in an active cycle, before the deadline - the server's `canRate`. A review waiting for the
 * self-review says so; a completed one opens read-only.
 */
export function TeamReviewsScreen() {
  const { token } = theme.useToken();
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [open, setOpen] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setRows(await performanceService.teamReviews());
    } catch (err) {
      setRows([]);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const columns = [
    {
      title: 'Employee',
      key: 'employee',
      render: (_, row) => (
        <span>
          <Text strong>{row.employeeName || EMPTY}</Text>
          {row.employeeNumber && <Text type="secondary"> ({row.employeeNumber})</Text>}
        </span>
      ),
    },
    { title: 'Cycle', dataIndex: 'cycleName', key: 'cycleName', render: (v) => v || EMPTY },
    { title: 'Stage', dataIndex: 'status', key: 'status', render: (s) => <StatusTag status={s} /> },
    { title: 'Self-rating', dataIndex: 'selfRating', key: 'selfRating', render: (v) => ratingText(v) },
    { title: 'Rating', dataIndex: 'managerRating', key: 'managerRating', render: (v) => ratingText(v) },
    {
      title: 'Rating due by',
      dataIndex: 'managerReviewDeadline',
      key: 'managerReviewDeadline',
      render: (d) => formatDate(d),
    },
    {
      title: 'Action',
      key: 'action',
      render: (_, row) => {
        if (row.canRate) {
          return (
            <Button type="primary" size="small" onClick={() => setOpen(row)}>
              Evaluate
            </Button>
          );
        }
        if (row.status === 'COMPLETED') {
          return (
            <Button size="small" onClick={() => setOpen(row)}>
              View
            </Button>
          );
        }
        return <Text type="secondary">{waitingText(row) || EMPTY}</Text>;
      },
    },
  ];

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG }}>
      <PageHeader
        title="Team reviews"
        subtitle="Rate your direct reports once their self-review is in. A rating cannot be changed."
        count={loading || error ? undefined : String(rows.length)}
      />
      <Card variant="borderless">
        {error ? (
          <LoadError title="Could not load your team's reviews" error={error} onRetry={load} />
        ) : (
          <Table
            rowKey="id"
            loading={loading}
            columns={columns}
            dataSource={rows}
            pagination={{ pageSize: 20, hideOnSinglePage: true }}
            locale={{ emptyText: 'No review is assigned to you to rate.' }}
            scroll={{ x: 'max-content' }}
          />
        )}
      </Card>
      <RateReviewModal review={open} open={Boolean(open)} onClose={() => setOpen(null)} onRated={load} />
    </div>
  );
}

export default TeamReviewsScreen;
