import { useState, useEffect } from 'react';
import PropTypes from 'prop-types';
import { Modal, Form, Input, Typography, theme } from 'antd';
import { errorMsg } from '@shared/ui/msgHelper.js';
import { approvalService } from './approvalService.js';

const { Text } = Typography;
const { TextArea } = Input;

export function BulkDecideModal({ open, decision, steps, onCancel, onSuccess, onError }) {
  const { token } = theme.useToken();
  const [form] = Form.useForm();
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    if (open) {
      form.resetFields();
    }
  }, [open, form]);

  const isReject = decision === 'REJECTED';
  const count = steps?.length || 0;
  const title = isReject ? `Reject ${count} Requests` : `Approve ${count} Requests`;
  const okText = isReject ? `Reject Selected (${count})` : `Approve Selected (${count})`;
  const okButtonProps = isReject
    ? { danger: true, id: 'btn-confirm-bulk-decide' }
    : { type: 'primary', id: 'btn-confirm-bulk-decide' };

  const handleOk = async () => {
    try {
      const values = await form.validateFields();
      setSubmitting(true);
      const res = await approvalService.bulkDecide({
        stepIds: (steps || []).map((s) => s.id),
        decision,
        comment: values.comment || '',
      });
      onSuccess(res);
    } catch (err) {
      if (err?.errorFields) return;
      await errorMsg(err);
      onError?.();
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title={title}
      open={open}
      onOk={handleOk}
      onCancel={onCancel}
      confirmLoading={submitting}
      okText={okText}
      okButtonProps={okButtonProps}
    >
      <div style={{ marginBottom: 12, marginTop: 8 }}>
        <Text strong>{count} selected</Text>
      </div>

      <div
        style={{
          maxHeight: 160,
          overflowY: 'auto',
          marginBottom: 16,
          padding: '8px 12px',
          border: `1px solid ${token.colorBorderSecondary}`,
          borderRadius: 6,
          backgroundColor: token.colorFillAlter,
        }}
      >
        {(steps || []).map((step) => (
          <div key={step.id} style={{ padding: '2px 0' }}>
            <Text type="secondary">
              {step.summary || step.itemRef || step.flowType} — {step.subjectEmployeeName || step.subjectEmployeeId}
            </Text>
          </div>
        ))}
      </div>

      <Form form={form} layout="vertical" preserve={false}>
        <Form.Item
          name="comment"
          label="Comment"
          rules={[
            {
              required: isReject,
              whitespace: isReject,
              message: 'Comment is required when rejecting.',
            },
            {
              max: 1000,
              message: 'Comment cannot exceed 1000 characters.',
            },
          ]}
        >
          <TextArea
            id="input-bulk-decide-comment"
            rows={4}
            maxLength={1000}
            showCount
            placeholder={isReject ? 'Please state the reason for rejection...' : 'Optional comment...'}
          />
        </Form.Item>
      </Form>
    </Modal>
  );
}

BulkDecideModal.propTypes = {
  open: PropTypes.bool.isRequired,
  decision: PropTypes.oneOf(['APPROVED', 'REJECTED']).isRequired,
  steps: PropTypes.arrayOf(
    PropTypes.shape({
      id: PropTypes.string.isRequired,
      summary: PropTypes.string,
      itemRef: PropTypes.string,
      flowType: PropTypes.string,
      subjectEmployeeName: PropTypes.string,
      subjectEmployeeId: PropTypes.string,
    }),
  ).isRequired,
  onCancel: PropTypes.func.isRequired,
  onSuccess: PropTypes.func.isRequired,
  onError: PropTypes.func,
};
