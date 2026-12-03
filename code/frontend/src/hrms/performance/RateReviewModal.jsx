import { useEffect, useState } from 'react';
import PropTypes from 'prop-types';
import { Alert, Descriptions, Form, Input, Modal, Select, Typography } from 'antd';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { successMsg } from '@shared/ui/msgHelper.js';
import { performanceService } from './performanceService.js';
import { RATING_OPTIONS, applyFieldErrors, ratingText } from './performanceLabels.js';

const { Paragraph } = Typography;

/**
 * One review, read-only, with the rating form when the caller may rate it now (W-106.1 section 5). The server says so
 * in `canRate`; a completed review shows its rating and nothing to change. A rating is final, so the form says so.
 */
export function RateReviewModal({ review, open, onClose, onRated }) {
  const [form] = Form.useForm();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  useEffect(() => {
    if (open) {
      form.resetFields();
      setError(null);
    }
  }, [open, form]);

  if (!review) return null;
  const canRate = Boolean(review.canRate);

  const submit = async () => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await performanceService.submitManagerReview(review.id, {
        managerRating: values.managerRating,
        comments: values.comments || null,
      });
      successMsg('Rating saved', `${review.employeeName || 'The review'} is rated.`);
      onRated?.();
      onClose();
    } catch (err) {
      if (!applyFieldErrors(form, err, ['managerRating', 'comments'])) {
        setError(err?.message || 'The rating was not saved.');
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={canRate ? 'Rate this review' : 'Review'}
      open={open}
      onCancel={onClose}
      onOk={canRate ? submit : onClose}
      okText={canRate ? 'Submit rating' : 'Close'}
      cancelButtonProps={canRate ? undefined : { style: { display: 'none' } }}
      confirmLoading={busy}
      destroyOnClose
    >
      <Descriptions column={1} size="small" bordered style={{ marginBottom: 16 }}>
        <Descriptions.Item label="Employee">
          {review.employeeName || EMPTY}
          {review.employeeNumber ? ` (${review.employeeNumber})` : ''}
        </Descriptions.Item>
        <Descriptions.Item label="Cycle">{review.cycleName || EMPTY}</Descriptions.Item>
        <Descriptions.Item label="Stage">
          <StatusTag status={review.status} />
        </Descriptions.Item>
        <Descriptions.Item label="Self-rating">{ratingText(review.selfRating)}</Descriptions.Item>
        <Descriptions.Item label="Self-review">{review.selfComments || EMPTY}</Descriptions.Item>
        {review.status === 'COMPLETED' && (
          <>
            <Descriptions.Item label="Rating">{ratingText(review.managerRating)}</Descriptions.Item>
            <Descriptions.Item label="Rater's comments">{review.managerComments || EMPTY}</Descriptions.Item>
          </>
        )}
        <Descriptions.Item label="Rating due by">{formatDate(review.managerReviewDeadline)}</Descriptions.Item>
      </Descriptions>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
      {canRate && (
        <Form form={form} layout="vertical">
          <Form.Item
            name="managerRating"
            label="Rating"
            rules={[{ required: true, message: 'Choose a rating from 1 to 5' }]}
          >
            <Select options={RATING_OPTIONS} placeholder="Choose a rating" aria-label="Rating" />
          </Form.Item>
          <Form.Item name="comments" label="Comments" rules={[{ max: 4000, message: 'At most 4000 characters' }]}>
            <Input.TextArea rows={4} maxLength={4000} aria-label="Comments" />
          </Form.Item>
          <Paragraph type="secondary" style={{ marginBottom: 0 }}>
            A rating cannot be changed once it is submitted. The employee sees it with your comments.
          </Paragraph>
        </Form>
      )}
    </Modal>
  );
}

RateReviewModal.propTypes = {
  review: PropTypes.object,
  open: PropTypes.bool,
  onClose: PropTypes.func.isRequired,
  onRated: PropTypes.func,
};
