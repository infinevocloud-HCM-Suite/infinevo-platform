import { useState, useEffect } from 'react';
import PropTypes from 'prop-types';
import { Modal, Form, Input, InputNumber, Typography } from 'antd';
import { apiClient } from '@shared/api/client.js';
import { monthName } from '@shared/payInputs/postingPeriod.js';
import { errorMsg } from '@shared/ui/msgHelper.js';
import { approvalService } from './approvalService.js';

const { Text } = Typography;
const { TextArea } = Input;

export function DecideModal({ open, decision, step, onCancel, onSuccess, onAlreadyDecided }) {
  const [form] = Form.useForm();
  const [submitting, setSubmitting] = useState(false);
  const [claimPosting, setClaimPosting] = useState(null);

  const flowType = step?.flowType || '';
  const isMoneyFlow = flowType === 'REIMBURSEMENT' || flowType === 'PROOF_OF_INVESTMENT';

  useEffect(() => {
    if (open) {
      form.resetFields();
    }
  }, [open, form]);

  useEffect(() => {
    if (!open || decision === 'REJECTED' || flowType !== 'REIMBURSEMENT' || !step?.itemId) {
      setClaimPosting(null);
      return;
    }
    let cancelled = false;
    apiClient
      .get(`/v1/payroll/reimbursement-claims/${step.itemId}/posting`)
      .then((res) => {
        if (cancelled) return;
        const data = res?.data?.data ?? res?.data;
        if (data?.will_post_to) {
          setClaimPosting({ period: data.will_post_to, state: data.will_post_state });
        } else {
          setClaimPosting(null);
        }
      })
      .catch(() => {
        if (!cancelled) setClaimPosting(null);
      });
    return () => {
      cancelled = true;
    };
  }, [open, decision, flowType, step?.itemId]);

  const handleOk = async () => {
    try {
      const values = await form.validateFields();
      setSubmitting(true);

      const payload = {
        decision,
        comment: values.comment || '',
      };

      if (isMoneyFlow && values.approvedAmount !== undefined && values.approvedAmount !== null && String(values.approvedAmount).trim() !== '') {
        const raw = String(values.approvedAmount).trim();
        const parts = raw.split('.');
        const intPart = parts[0] || '0';
        const fracPart = (parts[1] || '').padEnd(2, '0').slice(0, 2);
        payload.approvedAmount = `${intPart}.${fracPart}`;
      }

      await approvalService.decide(step.id, payload);
      onSuccess();
    } catch (err) {
      if (err?.errorFields) return; // Form validation error
      const isAlreadyDecided =
        err?.status === 409 ||
        err?.response?.status === 409 ||
        err?.code === 'ALREADY_DECIDED' ||
        err?.response?.data?.code === 'ALREADY_DECIDED';
      if (isAlreadyDecided) {
        await errorMsg('Already Decided', 'Already decided by a colleague');
        onAlreadyDecided?.();
        return;
      }
      await errorMsg(err);
    } finally {
      setSubmitting(false);
    }
  };

  const isReject = decision === 'REJECTED';
  const title = isReject ? 'Reject Approval Request' : 'Approve Request';
  const okText = isReject ? 'Reject' : 'Approve';
  const okButtonProps = isReject
    ? { danger: true, id: 'btn-confirm-decide' }
    : { type: 'primary', id: 'btn-confirm-decide' };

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
      <div style={{ marginBottom: 16, marginTop: 8 }}>
        <Text type="secondary">
          {step ? `Step ${step.stepIndex + 1} • ${step.summary || step.itemRef || flowType}` : ''}
        </Text>
        {!isReject && flowType === 'REIMBURSEMENT' && claimPosting?.period && (
          <Text
            type={claimPosting.state === 'LOCKED' ? 'warning' : 'secondary'}
            data-testid="claim-posting-note"
            style={{ display: 'block', marginTop: 4 }}
          >
            {`This claim will be paid in the ${monthName(claimPosting.period)} pay run.`}
            {claimPosting.state === 'LOCKED' ? ' Recompute the run to include it.' : ''}
          </Text>
        )}
      </div>

      <Form form={form} layout="vertical" preserve={false}>
        {isMoneyFlow && (
          <Form.Item
            name="approvedAmount"
            label="Approved Amount (INR)"
            rules={[
              {
                required: !isReject,
                message: 'Please enter the approved amount.',
              },
            ]}
          >
            <InputNumber
              id="input-approved-amount"
              style={{ width: '100%' }}
              precision={2}
              min={0}
              placeholder="0.00"
              stringMode
            />
          </Form.Item>
        )}

        <Form.Item
          name="comment"
          label="Comment"
          rules={[
            {
              required: isReject,
              message: 'Comment is required when rejecting a request.',
            },
            {
              max: 1000,
              message: 'Comment cannot exceed 1000 characters.',
            },
          ]}
        >
          <TextArea
            id="input-decide-comment"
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

DecideModal.propTypes = {
  open: PropTypes.bool.isRequired,
  decision: PropTypes.oneOf(['APPROVED', 'REJECTED']).isRequired,
  step: PropTypes.shape({
    id: PropTypes.string,
    instanceId: PropTypes.string,
    stepIndex: PropTypes.number,
    itemId: PropTypes.string,
    itemRef: PropTypes.string,
    summary: PropTypes.string,
    flowType: PropTypes.string,
    assigneeEmployeeId: PropTypes.string,
  }),
  onCancel: PropTypes.func.isRequired,
  onSuccess: PropTypes.func.isRequired,
  onAlreadyDecided: PropTypes.func,
};
