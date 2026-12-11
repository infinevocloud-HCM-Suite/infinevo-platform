import { useEffect, useState } from 'react';
import { Alert, Button, Card, Descriptions, Input, Result, Space, Spin, Tag, Typography, theme } from 'antd';
import { CheckCircleOutlined, CloseCircleOutlined } from '@ant-design/icons';
import { emailActionService } from './emailActionService.js';

const { Title, Text, Paragraph } = Typography;
const { TextArea } = Input;

const MAX_COMMENT_LENGTH = 1000;

export function EmailActionPage() {
  const { token: themeToken } = theme.useToken();
  const [token] = useState(() => {
    if (typeof window === 'undefined') return '';
    try {
      const params = new URLSearchParams(window.location.search);
      return params.get('token') || '';
    } catch {
      return '';
    }
  });

  // Strip the single-use token from the browser address bar immediately on mount.
  useEffect(() => {
    if (typeof window !== 'undefined' && window.location.search) {
      window.history.replaceState({}, document.title, window.location.pathname);
    }
  }, []);

  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [preview, setPreview] = useState(null);
  const [previewError, setPreviewError] = useState(null);
  const [comment, setComment] = useState('');
  const [commentError, setCommentError] = useState(null);
  const [submitError, setSubmitError] = useState(null);
  const [completed, setCompleted] = useState(null);

  useEffect(() => {
    let active = true;
    if (!token) {
      setPreviewError('This approval link is missing or invalid.');
      setLoading(false);
      return () => {
        active = false;
      };
    }

    emailActionService
      .preview(token)
      .then((data) => {
        if (!active) return;
        setPreview(data);
      })
      .catch((err) => {
        if (!active) return;
        setPreviewError(err?.message || 'This approval link is invalid or has expired.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [token]);

  const isReject = preview?.action === 'REJECT';

  const handleConfirm = async () => {
    setSubmitError(null);
    const trimmed = comment.trim();
    if (isReject && !trimmed) {
      setCommentError('Please enter a reason when rejecting this request.');
      return;
    }
    if (trimmed.length > MAX_COMMENT_LENGTH) {
      setCommentError(`Comment must not exceed ${MAX_COMMENT_LENGTH} characters.`);
      return;
    }
    setCommentError(null);
    setSubmitting(true);
    try {
      const res = await emailActionService.confirm(token, trimmed);
      setCompleted(res);
    } catch (err) {
      setSubmitError(err?.message || 'Unable to complete this action. The request may have changed.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      style={{
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: themeToken.colorBgLayout,
        padding: 24,
      }}
    >
      <Card
        style={{ width: '100%', maxWidth: 560, borderRadius: 12, boxShadow: themeToken.boxShadowSecondary }}
        variant="borderless"
      >
        {loading && (
          <div style={{ textAlign: 'center', padding: '40px 0' }}>
            <Spin size="large" />
            <Paragraph type="secondary" style={{ marginTop: 16 }}>
              Verifying approval link...
            </Paragraph>
          </div>
        )}

        {!loading && previewError && (
          <Result
            status="error"
            title="Approval link unavailable"
            subTitle={previewError}
            extra={
              <Button type="primary" href="/approvals">
                Open Approval Inbox
              </Button>
            }
          />
        )}

        {!loading && !previewError && completed && (
          <Result
            status="success"
            title={completed.decision === 'APPROVED' ? 'Leave Approved' : 'Leave Rejected'}
            subTitle={completed.message}
            extra={
              <Button type="primary" href="/approvals">
                Go to Approval Inbox
              </Button>
            }
          />
        )}

        {!loading && !previewError && !completed && preview && (
          <Space direction="vertical" size="middle" style={{ width: '100%' }}>
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12 }}>
              <Title level={4} style={{ margin: 0 }}>
                {isReject ? 'Confirm Leave Rejection' : 'Confirm Leave Approval'}
              </Title>
              <Tag color={isReject ? 'error' : 'success'}>
                {isReject ? 'Reject' : 'Approve'}
              </Tag>
            </div>

            <Descriptions bordered size="small" column={1}>
              <Descriptions.Item label="Employee">
                <Text strong>{preview.requesterName}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="Leave Type">{preview.subjectTypeLabel}</Descriptions.Item>
              <Descriptions.Item label="Dates">
                {preview.fromDate} to {preview.toDate} ({preview.daysCount})
              </Descriptions.Item>
              <Descriptions.Item label="Reason">{preview.reason}</Descriptions.Item>
            </Descriptions>

            {preview.status !== 'READY' ? (
              <>
                <Alert
                  type={preview.status === 'ESCALATED' ? 'warning' : 'info'}
                  showIcon
                  message="Action no longer available"
                  description={preview.message}
                />
                <Button type="primary" href="/approvals" block>
                  Open Approval Inbox
                </Button>
              </>
            ) : (
              <>
                <Alert
                  type={isReject ? 'warning' : 'info'}
                  showIcon
                  message={preview.message}
                />

                {submitError && <Alert type="error" showIcon message={submitError} />}

                <div>
                  <Text strong>
                    {isReject ? 'Rejection reason (required)' : 'Comment (optional)'}
                  </Text>
                  <TextArea
                    id="input-email-action-comment"
                    rows={3}
                    maxLength={MAX_COMMENT_LENGTH}
                    value={comment}
                    placeholder={
                      isReject ? 'Enter reason for rejecting this leave request' : 'Optional note for the employee or HR'
                    }
                    onChange={(e) => {
                      setComment(e.target.value);
                      if (commentError) setCommentError(null);
                    }}
                    style={{ marginTop: 6 }}
                  />
                  {commentError && (
                    <Text type="danger" style={{ display: 'block', marginTop: 4 }}>
                      {commentError}
                    </Text>
                  )}
                </div>

                <Space style={{ width: '100%', justifyContent: 'flex-end' }}>
                  <Button href="/approvals" disabled={submitting}>
                    Open Portal Instead
                  </Button>
                  <Button
                    id="btn-confirm-email-action"
                    type="primary"
                    danger={isReject}
                    icon={isReject ? <CloseCircleOutlined /> : <CheckCircleOutlined />}
                    loading={submitting}
                    onClick={handleConfirm}
                  >
                    {isReject ? 'Confirm Reject' : 'Confirm Approve'}
                  </Button>
                </Space>
              </>
            )}
          </Space>
        )}
      </Card>
    </div>
  );
}
