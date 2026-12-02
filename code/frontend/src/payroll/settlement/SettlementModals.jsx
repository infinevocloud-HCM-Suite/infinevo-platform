import { useState } from 'react';
import PropTypes from 'prop-types';
import dayjs from 'dayjs';
import { Alert, Button, Form, Input, InputNumber, Modal, Select, Switch, Typography, theme } from 'antd';
import { formatMoney } from '@shared/ui/format.js';
import { RECOVERY_TYPE_OPTIONS, headerBody, sameAmount } from './settlementLabels.js';
import { DETAIL_FIELD_LABELS, SettlementFields, applyFieldErrors } from './SettlementFields.jsx';

const { Text } = Typography;

const MAX_REASON = 500;

export const SALARY_HELD_CANCEL_WARNING =
  "The last month's salary was held for this settlement. If the monthly pay run for that month has already moved on, that salary will stay unpaid until you start a new settlement or pay it off-cycle.";

const LINE_FIELD_LABELS = {
  label: 'Name',
  amount: 'Amount',
  reason: 'Reason',
  deductionType: 'Recovery type',
  included: 'Include',
  taxable: 'Taxable',
};

/** A money value as the request sends it: a string with two decimals. */
function toAmount(value) {
  if (value === null || value === undefined || value === '') return null;
  const n = Number(value);
  return Number.isFinite(n) ? n.toFixed(2) : null;
}

function clean(text) {
  const trimmed = typeof text === 'string' ? text.trim() : '';
  return trimmed === '' ? null : trimmed;
}

/**
 * Runs a modal's save. `onSubmit(body)` answers `{ ok }`, `{ conflict }` (the page reloads and
 * shows the server's message itself), `{ fieldErrors }` or `{ message }`.
 */
function useModalSave(form, labels, onSubmit, onClose) {
  const [error, setError] = useState(null);

  const save = async (toBody) => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    setError(null);
    const result = await onSubmit(toBody(values));
    if (result?.ok || result?.conflict) {
      onClose();
      return;
    }
    const other = applyFieldErrors(form, result?.fieldErrors, labels);
    const named = Object.keys(result?.fieldErrors || {}).length > 0;
    if (!named) setError(result?.message || 'The change could not be saved');
    else if (other.length > 0) setError(other.join('; '));
  };

  return { error, save };
}

function ModalError({ error }) {
  const { token } = theme.useToken();
  if (!error) return null;
  return <Alert type="error" showIcon message={error} style={{ marginBottom: token.margin }} />;
}

ModalError.propTypes = { error: PropTypes.string };

/** Include or leave out one line, or change its amount; either needs a reason (W-90 §2 decision 1). */
export function LineEditModal({ line, saving, onSubmit, onClose }) {
  const [form] = Form.useForm();
  const { error, save } = useModalSave(form, LINE_FIELD_LABELS, onSubmit, onClose);

  const needsReason = (values) => values.included === false || !sameAmount(values.amount, line.draftedAmount);

  return (
    <Modal
      open
      title={`Edit ${line.label}`}
      okText="Save"
      onOk={() =>
        save((values) => ({
          included: Boolean(values.included),
          amount: toAmount(values.amount),
          reason: clean(values.reason),
        }))
      }
      onCancel={onClose}
      confirmLoading={saving}
      cancelButtonProps={{ disabled: saving }}
      maskClosable={!saving}
    >
      <ModalError error={error} />
      <Form
        form={form}
        layout="vertical"
        initialValues={{
          included: line.included !== false,
          amount: toAmount(line.amount),
          reason: line.changeReason || '',
        }}
      >
        <Form.Item name="included" label="Include this line" valuePropName="checked">
          <Switch />
        </Form.Item>
        <Form.Item
          name="amount"
          label="Amount"
          rules={[{ required: true, message: 'Enter the amount' }]}
          extra={
            <span>
              Worked out as {formatMoney(line.draftedAmount)}.{' '}
              <Button
                type="link"
                size="small"
                style={{ padding: 0 }}
                onClick={() => {
                  form.setFieldsValue({ amount: toAmount(line.draftedAmount) });
                  form.validateFields(['reason']).catch(() => {});
                }}
              >
                Reset to worked-out amount
              </Button>
            </span>
          }
        >
          <InputNumber min={0} precision={2} stringMode style={{ width: '100%' }} prefix="₹" />
        </Form.Item>
        <Form.Item
          name="reason"
          label="Reason"
          dependencies={['included', 'amount']}
          extra="Needed when the line is switched off or its amount is changed."
          rules={[
            ({ getFieldsValue }) => ({
              validator(_, value) {
                if (needsReason(getFieldsValue()) && !clean(value)) {
                  return Promise.reject(
                    new Error('Give a reason for switching the line off or changing its amount')
                  );
                }
                return Promise.resolve();
              },
            }),
          ]}
        >
          <Input.TextArea rows={3} maxLength={MAX_REASON} />
        </Form.Item>
      </Form>
    </Modal>
  );
}

LineEditModal.propTypes = {
  line: PropTypes.object.isRequired,
  saving: PropTypes.bool,
  onSubmit: PropTypes.func.isRequired,
  onClose: PropTypes.func.isRequired,
};

/** Add an earning (bonus, incentive, other dues) or a recovery (advance, loan, asset, other). */
export function LineAddModal({ kind, saving, onSubmit, onClose }) {
  const [form] = Form.useForm();
  const { error, save } = useModalSave(form, LINE_FIELD_LABELS, onSubmit, onClose);
  const earning = kind === 'EARNING';

  return (
    <Modal
      open
      title={earning ? 'Add earning' : 'Add recovery'}
      okText="Add"
      onOk={() =>
        save((values) => ({
          code: earning ? 'OTHER_EARNING' : 'DEDUCTION_RECOVERY',
          label: clean(values.label),
          amount: toAmount(values.amount),
          taxable: earning ? Boolean(values.taxable) : null,
          deductionType: earning ? null : values.deductionType || null,
          reason: clean(values.reason),
        }))
      }
      onCancel={onClose}
      confirmLoading={saving}
      cancelButtonProps={{ disabled: saving }}
      maskClosable={!saving}
    >
      <ModalError error={error} />
      <Form form={form} layout="vertical" initialValues={{ taxable: true }}>
        <Form.Item name="label" label="Name" rules={[{ required: true, whitespace: true, message: 'Enter a name' }]}>
          <Input maxLength={100} placeholder={earning ? 'For example: Bonus' : 'For example: Laptop not returned'} />
        </Form.Item>
        {!earning && (
          <Form.Item
            name="deductionType"
            label="Recovery type"
            rules={[{ required: true, message: 'Choose the recovery type' }]}
          >
            <Select options={RECOVERY_TYPE_OPTIONS} placeholder="What is being recovered" />
          </Form.Item>
        )}
        <Form.Item name="amount" label="Amount" rules={[{ required: true, message: 'Enter the amount' }]}>
          <InputNumber min={0} precision={2} stringMode style={{ width: '100%' }} prefix="₹" />
        </Form.Item>
        {earning && (
          <Form.Item
            name="taxable"
            label="Taxable"
            valuePropName="checked"
            extra="If on, this earning is added to the income the final tax is worked out on."
          >
            <Switch />
          </Form.Item>
        )}
        <Form.Item
          name="reason"
          label="Reason"
          rules={[{ required: true, whitespace: true, message: 'Give a reason for this line' }]}
        >
          <Input.TextArea rows={3} maxLength={MAX_REASON} />
        </Form.Item>
      </Form>
    </Modal>
  );
}

LineAddModal.propTypes = {
  kind: PropTypes.oneOf(['EARNING', 'DEDUCTION']).isRequired,
  saving: PropTypes.bool,
  onSubmit: PropTypes.func.isRequired,
  onClose: PropTypes.func.isRequired,
};

/** Cancel a draft settlement, with a reason. */
export function CancelModal({ salaryHeld, saving, onSubmit, onClose }) {
  const [form] = Form.useForm();
  const { token } = theme.useToken();
  const { error, save } = useModalSave(form, { reason: 'Reason' }, onSubmit, onClose);

  return (
    <Modal
      open
      title="Cancel settlement"
      okText="Cancel settlement"
      okButtonProps={{ danger: true }}
      cancelText="Keep settlement"
      onOk={() => save((values) => clean(values.reason))}
      onCancel={onClose}
      confirmLoading={saving}
      cancelButtonProps={{ disabled: saving }}
      maskClosable={!saving}
    >
      <ModalError error={error} />
      {salaryHeld ? (
        <Alert
          type="warning"
          showIcon
          message={SALARY_HELD_CANCEL_WARNING}
          style={{ marginBottom: token.margin }}
          data-testid="cancel-salary-held-warning"
        />
      ) : (
        <Text type="secondary" style={{ display: 'block', marginBottom: token.margin }}>
          The settlement is closed and nothing is paid. You can start a new one for this employee later.
        </Text>
      )}
      <Form form={form} layout="vertical">
        <Form.Item
          name="reason"
          label="Reason"
          rules={[{ required: true, whitespace: true, message: 'Give a reason for cancelling' }]}
        >
          <Input.TextArea rows={3} maxLength={MAX_REASON} />
        </Form.Item>
      </Form>
    </Modal>
  );
}

CancelModal.propTypes = {
  salaryHeld: PropTypes.bool,
  saving: PropTypes.bool,
  onSubmit: PropTypes.func.isRequired,
  onClose: PropTypes.func.isRequired,
};

/** Change the facts a draft settlement was started with; the lines are worked out again. */
export function DetailsModal({ settlement, saving, onSubmit, onClose }) {
  const [form] = Form.useForm();
  const { error, save } = useModalSave(form, DETAIL_FIELD_LABELS, onSubmit, onClose);

  return (
    <Modal
      open
      title="Edit details"
      okText="Save"
      onOk={() => save((values) => headerBody(values, settlement.employee?.id))}
      onCancel={onClose}
      confirmLoading={saving}
      cancelButtonProps={{ disabled: saving }}
      maskClosable={!saving}
    >
      <ModalError error={error} />
      <Form
        form={form}
        layout="vertical"
        initialValues={{
          lastWorkingDay: settlement.lastWorkingDay ? dayjs(settlement.lastWorkingDay) : null,
          noticeGivenOn: settlement.noticeGivenOn ? dayjs(settlement.noticeGivenOn) : null,
          reason: settlement.reason,
          requiredNoticeDays: settlement.requiredNoticeDays ?? null,
          salaryHeld: Boolean(settlement.salaryHeld),
        }}
      >
        <SettlementFields withEmployee={false} />
      </Form>
    </Modal>
  );
}

DetailsModal.propTypes = {
  settlement: PropTypes.object.isRequired,
  saving: PropTypes.bool,
  onSubmit: PropTypes.func.isRequired,
  onClose: PropTypes.func.isRequired,
};

