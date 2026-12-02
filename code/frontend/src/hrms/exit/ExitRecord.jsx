import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Alert, Button, Card, DatePicker, Form, Input, InputNumber, Select, Space, theme } from 'antd';
import { NotEntitled, useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { successMsg } from '@shared/ui/msgHelper.js';
import { EmployeePicker } from '../../core/leave/EmployeePicker.jsx';
import { exitService } from './exitService.js';
import { REASON_OPTIONS, noticeDateApplies, noticeDateRequired } from './exitLabels.js';

const FIELD_LABELS = {
  employeeId: 'Employee',
  reason: 'Reason',
  noticeDate: 'Notice date',
  lastWorkingDay: 'Last working day',
  requiredNoticeDays: 'Notice period in days',
  note: 'Note',
};

const day = (value) => (value ? value.format('YYYY-MM-DD') : null);

/**
 * HR records an exit (W-103 §11): a resignation received on paper, termination, retirement, death or disablement.
 * It is saved confirmed at once (P4), and the exit page opens.
 */
export function ExitRecord() {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canManage = useCan('hrms.exit.manage');
  const [form] = Form.useForm();
  const reason = Form.useWatch('reason', form);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  if (!canManage) return <NotEntitled />;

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
      const created = await exitService.record({
        employeeId: values.employeeId,
        reason: values.reason,
        noticeDate: noticeDateApplies(values.reason) ? day(values.noticeDate) : null,
        lastWorkingDay: day(values.lastWorkingDay),
        requiredNoticeDays: values.requiredNoticeDays ?? null,
        note: values.note || null,
      });
      successMsg('Exit recorded', 'The exit is confirmed and its clearance list has started.');
      navigate(`/hrms/exits/${encodeURIComponent(created.id)}`, { state: { from: '/hrms/exits' } });
    } catch (err) {
      const fieldErrors = err?.fieldErrors || {};
      const known = Object.entries(fieldErrors).filter(([name]) => FIELD_LABELS[name]);
      if (known.length > 0) {
        form.setFields(known.map(([name, message]) => ({ name, errors: [String(message)] })));
      }
      if (known.length === 0 || known.length < Object.keys(fieldErrors).length) {
        setError(err?.message || 'The exit could not be recorded.');
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG, maxWidth: 900, margin: '0 auto' }}>
      <PageHeader
        title="Record an exit"
        subtitle="For a resignation on paper, a termination, a retirement, a death or a disablement. It is confirmed at once."
        onBack={() => navigate('/hrms/exits')}
        backLabel="Exits"
      />
      <Card variant="borderless" style={{ maxWidth: 640 }}>
        {error && (
          <Alert type="error" showIcon message={error} style={{ marginBottom: token.margin }} data-testid="exit-record-error" />
        )}
        <Form form={form} layout="vertical">
          <Form.Item
            name="employeeId"
            label={FIELD_LABELS.employeeId}
            rules={[{ required: true, message: 'Choose the employee who is leaving' }]}
          >
            <EmployeePicker ariaLabel="Employee" />
          </Form.Item>
          <Form.Item name="reason" label={FIELD_LABELS.reason} rules={[{ required: true, message: 'Choose the reason' }]}>
            <Select options={REASON_OPTIONS} placeholder="Why the employee is leaving" aria-label="Reason" />
          </Form.Item>
          {noticeDateApplies(reason) && (
            <Form.Item
              name="noticeDate"
              label={FIELD_LABELS.noticeDate}
              extra="The resignation date, or the day the company gave notice."
              rules={noticeDateRequired(reason) ? [{ required: true, message: 'Enter the notice date' }] : []}
            >
              <DatePicker format="DD MMM YYYY" style={{ width: '100%' }} placeholder="Notice date" />
            </Form.Item>
          )}
          <Form.Item
            name="lastWorkingDay"
            label={FIELD_LABELS.lastWorkingDay}
            rules={[{ required: true, message: 'Enter the last working day' }]}
          >
            <DatePicker format="DD MMM YYYY" style={{ width: '100%' }} placeholder="Last working day" />
          </Form.Item>
          <Form.Item name="requiredNoticeDays" label={FIELD_LABELS.requiredNoticeDays}>
            <InputNumber min={0} max={365} precision={0} style={{ width: '100%' }} placeholder="The employee's notice period" />
          </Form.Item>
          <Form.Item name="note" label={FIELD_LABELS.note} rules={[{ max: 2000, message: 'At most 2,000 characters' }]}>
            <Input.TextArea rows={3} placeholder="Optional" />
          </Form.Item>
          <Space wrap>
            <Button type="primary" onClick={submit} loading={busy}>
              Record exit
            </Button>
            <Button onClick={() => navigate('/hrms/exits')} disabled={busy}>
              Back
            </Button>
          </Space>
        </Form>
      </Card>
    </div>
  );
}

export default ExitRecord;
