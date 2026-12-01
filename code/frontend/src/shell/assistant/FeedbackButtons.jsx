import { useEffect, useRef, useState } from 'react';
import PropTypes from 'prop-types';
import { Button, Typography } from 'antd';
import { DislikeFilled, DislikeOutlined, LikeFilled, LikeOutlined } from '@ant-design/icons';
import { assistantService } from './assistantService.js';

/** Every word the rating row shows (W-114.25, States). */
export const FEEDBACK_TEXT = {
  up: 'Good answer',
  down: 'Bad answer',
  reasonsLabel: 'Why was it a bad answer?',
  notSaved: 'Could not save your rating.',
};

/** The reason codes the server accepts with a thumbs down, in the order shown. */
export const FEEDBACK_REASONS = [
  { code: 'WRONG_FIGURE', label: 'Wrong figure' },
  { code: 'DID_NOT_ANSWER', label: 'Did not answer' },
  { code: 'OTHER', label: 'Other' },
];

const REASON_CODES = new Set(FEEDBACK_REASONS.map((r) => r.code));

/** The saved rating as `{ rating, reasonCode }`, or null for none or anything malformed. */
function clean(feedback) {
  if (feedback?.rating === 'UP') return { rating: 'UP', reasonCode: null };
  if (feedback?.rating === 'DOWN') {
    return { rating: 'DOWN', reasonCode: REASON_CODES.has(feedback.reasonCode) ? feedback.reasonCode : null };
  }
  return null;
}

/**
 * Thumbs up and thumbs down under one helper answer (W-114.25). One rating per answer: clicking the
 * chosen thumb again takes it back. After thumbs down three reasons appear and can be skipped. There
 * is no text box, by rule: a typed comment would be one more place for personal data.
 *
 * The click shows at once and is put back if the save fails.
 */
export function FeedbackButtons({ messageId, initial = null }) {
  const [feedback, setFeedback] = useState(() => clean(initial));
  const [saving, setSaving] = useState(false);
  const [failed, setFailed] = useState(false);
  const alive = useRef(true);

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const save = async (next) => {
    const before = feedback;
    setFeedback(next);
    setFailed(false);
    setSaving(true);
    try {
      if (!next) await assistantService.removeFeedback(messageId);
      else if (next.reasonCode) await assistantService.setFeedback(messageId, next.rating, next.reasonCode);
      else await assistantService.setFeedback(messageId, next.rating);
    } catch {
      if (alive.current) {
        setFeedback(before);
        setFailed(true);
      }
    } finally {
      if (alive.current) setSaving(false);
    }
  };

  const rating = feedback?.rating ?? null;
  const onThumb = (value) => save(rating === value ? null : { rating: value, reasonCode: null });
  const onReason = (code) =>
    save({ rating: 'DOWN', reasonCode: feedback?.reasonCode === code ? null : code });

  return (
    <div className="assistant-feedback" data-testid="assistant-feedback">
      <div className="assistant-feedback-thumbs">
        <Button
          type="text"
          size="small"
          aria-label={FEEDBACK_TEXT.up}
          aria-pressed={rating === 'UP'}
          disabled={saving}
          icon={rating === 'UP' ? <LikeFilled /> : <LikeOutlined />}
          onClick={() => onThumb('UP')}
        />
        <Button
          type="text"
          size="small"
          aria-label={FEEDBACK_TEXT.down}
          aria-pressed={rating === 'DOWN'}
          disabled={saving}
          icon={rating === 'DOWN' ? <DislikeFilled /> : <DislikeOutlined />}
          onClick={() => onThumb('DOWN')}
        />
      </div>
      {rating === 'DOWN' && (
        <div className="assistant-feedback-reasons" role="group" aria-label={FEEDBACK_TEXT.reasonsLabel}>
          {FEEDBACK_REASONS.map((reason) => (
            <Button
              key={reason.code}
              size="small"
              type={feedback.reasonCode === reason.code ? 'primary' : 'default'}
              aria-pressed={feedback.reasonCode === reason.code}
              disabled={saving}
              onClick={() => onReason(reason.code)}
            >
              {reason.label}
            </Button>
          ))}
        </div>
      )}
      {failed && (
        <Typography.Text type="danger" className="assistant-feedback-error" role="alert">
          {FEEDBACK_TEXT.notSaved}
        </Typography.Text>
      )}
    </div>
  );
}

FeedbackButtons.propTypes = {
  /** The id of the helper answer being rated. */
  messageId: PropTypes.string.isRequired,
  /** The saved rating from the message list: `{ rating, reasonCode }` or null. */
  initial: PropTypes.shape({ rating: PropTypes.string, reasonCode: PropTypes.string }),
};
