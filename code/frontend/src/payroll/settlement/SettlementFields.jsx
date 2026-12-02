import PropTypes from 'prop-types';
import { DatePicker, Form, InputNumber, Select, Switch } from 'antd';
import { EmployeeSelect } from '../claims/EmployeeSelect.jsx';
import { REASON_OPTIONS, fieldMessage } from './settlementLabels.js';

/** The request field names of `SettlementRequest`, with the words the form shows for each. */
export const DETAIL_FIELD_LABELS = {
  employeeId: 'Employee',
  lastWorkingDay: 'Last working day',
  reason: 'Reason',
  noticeGivenOn: 'Notice given on',
  requiredNoticeDays: 'Notice period',
  salaryHeld: "Hold the last month's salary",
};

/**
 * Puts the server's `400` field errors on the form's fields. Returns the messages for fields the
 * form does not have, so the caller can still show them.
 */
export function applyFieldErrors(form, fieldErrors, labels) {
  const known = [];
  const other = [];
  Object.entries(fieldErrors || {}).forEach(([name, message]) => {
    if (labels[name]) {
      known.push({ name, errors: [fieldMessage(labels[name], message)] });
    } else {
      other.push(`${name}: ${message}`);
    }
  });
  if (known.length > 0) form.setFields(known);
  return other;
}

/**
 * The fields a settlement is started with (W-90 §3): who, the last working day, why, the notice
 * given, and whether the last month's salary is held. "Edit details" shows the same fields
 * without the employee.
 */
export function SettlementFields({ withEmployee = true }) {
  return (
    <>
      {withEmployee && (
        <Form.Item
          name="employeeId"
          label="Employee"
          rules={[{ required: true, message: 'Choose the employee who is leaving' }]}
        >
          <EmployeeSelect placeholder="Search employee by name or number" ariaLabel="Employee" />
        </Form.Item>
      )}
      <Form.Item
        name="lastWorkingDay"
        label="Last working day"
        rules={[{ required: true, message: 'Enter the last working day' }]}
      >
        <DatePicker format="DD MMM YYYY" style={{ width: '100%' }} placeholder="Last working day" />
      </Form.Item>
      <Form.Item name="reason" label="Reason" rules={[{ required: true, message: 'Choose the reason for leaving' }]}>
        <Select options={REASON_OPTIONS} placeholder="Why the employee is leaving" />
      </Form.Item>
      <Form.Item
        name="noticeGivenOn"
        label="Notice given on"
        extra="The resignation date, or the day the company gave notice. Leave empty if not known: notice will not be worked out."
      >
        <DatePicker format="DD MMM YYYY" style={{ width: '100%' }} placeholder="Notice given on" />
      </Form.Item>
      <Form.Item name="requiredNoticeDays" label="Notice period in days">
        <InputNumber min={0} precision={0} style={{ width: '100%' }} placeholder="Uses the employee's notice period" />
      </Form.Item>
      <Form.Item
        name="salaryHeld"
        label="Hold the last month's salary and pay it in this settlement"
        valuePropName="checked"
        extra="If off, the normal monthly pay run pays the last month."
      >
        <Switch />
      </Form.Item>
    </>
  );
}

SettlementFields.propTypes = {
  withEmployee: PropTypes.bool,
};
