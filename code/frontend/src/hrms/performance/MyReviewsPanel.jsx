import { useCallback, useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Alert, Button, Card, Descriptions, Empty, Form, Input, Modal, Select, Skeleton, Space, Typography } from 'antd';
import { useCan } from '@shell/screens';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { successMsg } from '@shared/ui/msgHelper.js';
import { performanceService } from './performanceService.js';
import { RATING_OPTIONS, applyFieldErrors, ratingText } from './performanceLabels.js';

const { Paragraph, Text } = Typography;

/** What happens next on the employee's own review, in words. */
function nextText(review) {
  if (review.cycleStatus === 'CLOSED' && review.status !== 'COMPLETED') {
    return 'The cycle is closed. Nothing more can be added.';
  }
  if (review.status === 'PENDING_SELF_REVIEW') {
    return review.canSelfReview
      ? `Write your self-review by ${formatDate(review.selfReviewDeadline)}.`
      : 'The self-review deadline has passed. Ask HR to move it.';
  }
  if (review.status === 'PENDING_MANAGER_REVIEW') {
    return review.managerName ? `${review.managerName} rates it next.` : 'HR rates it next.';
  }
  return null;
}

/**
 * The employee's Reviews tab on /me (W-106.1 section 5): each review with its stage and deadlines, the self-review
 * form while it is open, and the manager's rating and comments only once the review is completed (the server sends
 * them only then).
 */
export function MyReviewsPanel() {
  const canSubmit = useCan('hrms.performance.update_own');
  const [reviews, setReviews] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setReviews(await performanceService.myReviews());
    } catch (err) {
      setReviews([]);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  if (loading) return <Skeleton active />;
  if (error) return <LoadError title="Could not load your reviews" error={error} onRetry={load} />;
  if (reviews.length === 0) return <Empty description="You have no performance review yet." />;

  return (
    <Space orientation="vertical" size="middle" style={{ width: '100%' }}>
      {reviews.map((review) => (
        <ReviewCard key={review.id} review={review} canSubmit={canSubmit} onSaved={load} />
      ))}
    </Space>
  );
}

function ReviewCard({ review, canSubmit, onSaved }) {
  const [form] = Form.useForm();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const next = nextText(review);

  const submit = async () => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    Modal.confirm({
      title: 'Submit your self-review?',
      content: `Your rating: ${ratingText(values.selfRating)}. It goes to your manager and cannot be changed.`,
      okText: 'Submit',
      cancelText: 'Cancel',
      onOk: async () => {
        setBusy(true);
        setError(null);
        try {
          await performanceService.submitSelfReview(review.id, {
            selfRating: values.selfRating,
            comments: values.comments || null,
          });
          successMsg('Self-review submitted', 'Your manager rates the review next.');
          onSaved();
        } catch (err) {
          if (!applyFieldErrors(form, err, ['selfRating', 'comments'])) {
            setError(err?.message || 'Your self-review was not submitted.');
          }
        } finally {
          setBusy(false);
        }
      },
    });
  };

  return (
    <Card
      size="small"
      title={review.cycleName || 'Review'}
      extra={<StatusTag status={review.status} />}
      data-testid={`my-review-${review.id}`}
    >
      <Descriptions column={{ xs: 1, sm: 2 }} size="small">
        <Descriptions.Item label="Self-review due">{formatDate(review.selfReviewDeadline)}</Descriptions.Item>
        <Descriptions.Item label="Rating due">{formatDate(review.managerReviewDeadline)}</Descriptions.Item>
        <Descriptions.Item label="Rated by">{review.managerName || 'HR'}</Descriptions.Item>
        <Descriptions.Item label="Your rating">{ratingText(review.selfRating)}</Descriptions.Item>
        {review.selfComments && (
          <Descriptions.Item label="Your self-review" span={2}>
            {review.selfComments}
          </Descriptions.Item>
        )}
        {review.status === 'COMPLETED' && (
          <>
            <Descriptions.Item label="Manager's rating">{ratingText(review.managerRating)}</Descriptions.Item>
            <Descriptions.Item label="Manager's comments" span={2}>
              {review.managerComments || EMPTY}
            </Descriptions.Item>
          </>
        )}
      </Descriptions>
      {next && (
        <Paragraph type="secondary" style={{ marginTop: 8, marginBottom: 0 }}>
          {next}
        </Paragraph>
      )}
      {review.canSelfReview && canSubmit && (
        <Form form={form} layout="vertical" style={{ marginTop: 12 }}>
          {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
          <Form.Item
            name="selfRating"
            label="Your rating"
            rules={[{ required: true, message: 'Choose a rating from 1 to 5' }]}
          >
            <Select options={RATING_OPTIONS} placeholder="Choose a rating" aria-label="Your rating" />
          </Form.Item>
          <Form.Item
            name="comments"
            label="Your self-review"
            rules={[{ max: 4000, message: 'At most 4000 characters' }]}
          >
            <Input.TextArea rows={4} maxLength={4000} aria-label="Your self-review" />
          </Form.Item>
          <Button type="primary" loading={busy} onClick={submit}>
            Submit self-review
          </Button>
          <Text type="secondary" style={{ marginLeft: 12 }}>
            It cannot be changed once submitted.
          </Text>
        </Form>
      )}
    </Card>
  );
}

ReviewCard.propTypes = {
  review: PropTypes.object.isRequired,
  canSubmit: PropTypes.bool,
  onSaved: PropTypes.func.isRequired,
};

export default MyReviewsPanel;
