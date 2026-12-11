import { useState, useEffect, useCallback } from 'react';
import PropTypes from 'prop-types';
import {
  Form,
  InputNumber,
  Select,
  Switch,
  DatePicker,
  Button,
  Space,
  Row,
  Col,
  Divider,
  Typography,
  Radio,
} from 'antd';
import { leaveTypeService } from './leaveTypeService.js';
import { departmentService } from '../org/departmentService.js';
import { designationService } from '../org/designationService.js';
import { workLocationService } from '../org/workLocationService.js';
import { EmployeePicker } from './EmployeePicker.jsx';
import { isSickLeaveType, parseDocumentPolicyFields } from './leavePolicyUtils.js';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { formatDate } from '@shared/ui/format.js';

const { Text } = Typography;

/*
 * D-70: the policy enums travel as their @JsonValue - AccrualFrequency ('monthly', 'yearly'),
 * ResetFrequency ('yearly', 'monthly', 'quarterly', 'halfYearly') and ExceedBalanceMode
 * ('noLimit', 'yearEndLimit', 'markAsLOP'). LeavePolicyResponse sends these, so every select,
 * default and comparison here uses them too.
 */

export function PolicyForm({ leaveType, onSuccess, onCancel }) {
  const isSickLeave = isSickLeaveType(leaveType);
  const initialDocState = parseDocumentPolicyFields(leaveType?.policy);

  const [form] = Form.useForm();
  const [saving, setSaving] = useState(false);
  const [exceedMode, setExceedMode] = useState(leaveType?.policy?.exceedBalanceMode || 'noLimit');
  const [accrualOn, setAccrualOn] = useState(Boolean(leaveType?.policy?.accrualEnabled));
  const [carryForwardOn, setCarryForwardOn] = useState(Boolean(leaveType?.policy?.carryForwardEnabled));
  const [requiresDocOn, setRequiresDocOn] = useState(initialDocState.requiresDocument);
  const [docThresholdMode, setDocThresholdMode] = useState(initialDocState.docThresholdMode);

  const [departments, setDepartments] = useState([]);
  const [designations, setDesignations] = useState([]);
  const [locations, setLocations] = useState([]);

  useEffect(() => {
    departmentService.list(false).then((data) => setDepartments(Array.isArray(data) ? data : [])).catch(() => {});
    designationService.list(false).then((data) => setDesignations(Array.isArray(data) ? data : [])).catch(() => {});
    workLocationService.list(false).then((data) => setLocations(Array.isArray(data) ? data : [])).catch(() => {});
  }, []);

  useEffect(() => {
    if (leaveType?.policy) {
      const p = leaveType.policy;
      const deptIds = (p.eligibility || [])
        .filter((e) => (e.dimension || '').toLowerCase() === 'department')
        .map((e) => e.valueId);
      const desigIds = (p.eligibility || [])
        .filter((e) => (e.dimension || '').toLowerCase() === 'designation')
        .map((e) => e.valueId);
      const locIds = (p.eligibility || [])
        .filter((e) => ['location', 'work_location'].includes((e.dimension || '').toLowerCase()))
        .map((e) => e.valueId);
      const empIds = (p.eligibility || [])
        .filter((e) => (e.dimension || '').toLowerCase() === 'employee')
        .map((e) => e.valueId);

      setExceedMode(p.exceedBalanceMode || 'noLimit');
      setAccrualOn(Boolean(p.accrualEnabled));
      setCarryForwardOn(Boolean(p.carryForwardEnabled));
      const docFields = parseDocumentPolicyFields(p);
      setRequiresDocOn(docFields.requiresDocument);
      setDocThresholdMode(docFields.docThresholdMode);

      form.setFieldsValue({
        annualDays: p.annualDays,
        // Not prefilled on edit: the server dates the new version itself (today's leave year, never
        // behind the version in force). Sending the stored date back would be refused once a new
        // leave year starts. The stored date is shown beside the field instead.
        effectiveFrom: undefined,
        accrualEnabled: p.accrualEnabled,
        accrualFrequency: p.accrualFrequency || 'monthly',
        accrualUnits: p.accrualUnits,
        resetEnabled: p.resetEnabled,
        resetFrequency: p.resetFrequency || 'yearly',
        carryForwardEnabled: p.carryForwardEnabled,
        carryForwardCap: p.carryForwardCap,
        carryForwardExpiresAfterMonths: p.carryForwardExpiresAfterMonths,
        requiresDocument: docFields.requiresDocument,
        docThresholdMode: docFields.docThresholdMode,
        customDocumentDays: docFields.customDocumentDays,
        exceedBalanceMode: p.exceedBalanceMode || 'noLimit',
        exceedBalanceLimitDays: p.exceedBalanceLimitDays,
        pastBookingLimitDays: p.pastBookingLimitDays ?? undefined,
        gender: p.gender || 'ALL',
        departmentIds: deptIds,
        designationIds: desigIds,
        locationIds: locIds,
        employeeIds: empIds,
      });
    } else {
      setExceedMode('noLimit');
      setAccrualOn(false);
      setCarryForwardOn(false);
      setRequiresDocOn(false);
      setDocThresholdMode('always');
      form.setFieldsValue({
        annualDays: 12,
        effectiveFrom: undefined,
        accrualEnabled: false,
        accrualFrequency: 'monthly',
        resetEnabled: true,
        resetFrequency: 'yearly',
        carryForwardEnabled: false,
        requiresDocument: false,
        docThresholdMode: 'always',
        customDocumentDays: undefined,
        exceedBalanceMode: 'noLimit',
        pastBookingLimitDays: undefined,
        gender: 'ALL',
        departmentIds: [],
        designationIds: [],
        locationIds: [],
        employeeIds: [],
      });
    }
  }, [leaveType, form]);

  const handleSubmit = useCallback(
    async (values) => {
      setSaving(true);
      try {
        const eligibility = [
          ...(values.departmentIds || []).map((id) => ({ dimension: 'department', valueId: id })),
          ...(values.designationIds || []).map((id) => ({ dimension: 'designation', valueId: id })),
          ...(values.locationIds || []).map((id) => ({ dimension: 'work_location', valueId: id })),
          ...(values.employeeIds || []).map((id) => ({ dimension: 'employee', valueId: id })),
        ];

        let documentRequiredAfterDays = null;
        if (isSickLeave && values.requiresDocument) {
          if (values.docThresholdMode === 'custom') {
            documentRequiredAfterDays = values.customDocumentDays ?? null;
          } else if (values.docThresholdMode && values.docThresholdMode !== 'always') {
            documentRequiredAfterDays = Number(values.docThresholdMode);
          }
        }

        const payload = {
          annualDays: values.annualDays,
          effectiveFrom: values.effectiveFrom ? values.effectiveFrom.format('YYYY-MM-DD') : null,
          accrualEnabled: Boolean(values.accrualEnabled),
          accrualFrequency: values.accrualEnabled ? values.accrualFrequency : null,
          accrualUnits: values.accrualUnits || null,
          resetEnabled: Boolean(values.resetEnabled),
          resetFrequency: values.resetEnabled ? values.resetFrequency : null,
          carryForwardEnabled: Boolean(values.carryForwardEnabled),
          carryForwardCap: values.carryForwardEnabled ? values.carryForwardCap : null,
          carryForwardExpiresAfterMonths: values.carryForwardEnabled
            ? values.carryForwardExpiresAfterMonths
            : null,
          requiresDocument: isSickLeave
            ? Boolean(values.requiresDocument)
            : Boolean(leaveType?.policy?.requiresDocument),
          documentRequiredAfterDays,
          exceedBalanceMode: values.exceedBalanceMode,
          exceedBalanceLimitDays:
            values.exceedBalanceMode === 'yearEndLimit' ? values.exceedBalanceLimitDays : null,
          pastBookingLimitDays:
            values.pastBookingLimitDays != null ? values.pastBookingLimitDays : null,
          gender: values.gender && values.gender !== 'ALL' ? values.gender : null,
          eligibility,
        };

        await leaveTypeService.savePolicy(leaveType.id, payload);
        await successMsg('Policy saved successfully');
        if (onSuccess) onSuccess();
      } catch (err) {
        await errorMsg(err);
      } finally {
        setSaving(false);
      }
    },
    [leaveType, isSickLeave, onSuccess]
  );

  return (
    <Form
      form={form}
      layout="vertical"
      onFinish={handleSubmit}
      data-testid="policy-form"
    >
      <Text strong>Entitlement & Accrual</Text>
      <Row gutter={16} style={{ marginTop: 8 }}>
        <Col span={8}>
          <Form.Item
            name="annualDays"
            label="Annual Days"
            rules={[{ required: true, message: 'Please enter annual entitlement' }]}
          >
            <InputNumber min={0} max={365} step={0.5} style={{ width: '100%' }} />
          </Form.Item>
        </Col>
        <Col span={8}>
          <Form.Item
            name="effectiveFrom"
            label="Effective From"
            extra={
              leaveType?.policy?.effectiveFrom
                ? `Current policy effective from ${formatDate(leaveType.policy.effectiveFrom)}. Leave empty to apply the change from the current leave year.`
                : 'Leave empty to start from the first day of the current leave year.'
            }
          >
            <DatePicker style={{ width: '100%' }} format="YYYY-MM-DD" placeholder="Current leave year" />
          </Form.Item>
        </Col>
        <Col span={8}>
          <Form.Item name="accrualEnabled" label="Accrual Enabled" valuePropName="checked">
            <Switch onChange={setAccrualOn} />
          </Form.Item>
        </Col>
      </Row>

      {accrualOn && (
        <Row gutter={16}>
          <Col span={12}>
            <Form.Item name="accrualFrequency" label="Accrual Frequency">
              <Select
                options={[
                  { value: 'monthly', label: 'Monthly' },
                  { value: 'yearly', label: 'Yearly' },
                ]}
              />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item name="accrualUnits" label="Accrual Units per Period">
              <InputNumber min={0} max={30} step={0.25} style={{ width: '100%' }} />
            </Form.Item>
          </Col>
        </Row>
      )}

      <Divider />

      <Text strong>Reset & Carry Forward</Text>
      <Row gutter={16} style={{ marginTop: 8 }}>
        <Col span={8}>
          <Form.Item name="resetEnabled" label="Reset Enabled" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Col>
        <Col span={16}>
          <Form.Item name="resetFrequency" label="Reset Frequency">
            <Select
              options={[
                { value: 'yearly', label: 'Yearly' },
                { value: 'halfYearly', label: 'Half-Yearly' },
                { value: 'quarterly', label: 'Quarterly' },
                { value: 'monthly', label: 'Monthly' },
              ]}
            />
          </Form.Item>
        </Col>
      </Row>

      <Row gutter={16}>
        <Col span={8}>
          <Form.Item name="carryForwardEnabled" label="Carry Forward" valuePropName="checked">
            <Switch onChange={setCarryForwardOn} />
          </Form.Item>
        </Col>
        {carryForwardOn && (
          <>
            <Col span={8}>
              <Form.Item name="carryForwardCap" label="Max Carry Forward (Days)">
                <InputNumber min={0} style={{ width: '100%' }} />
              </Form.Item>
            </Col>
            <Col span={8}>
              <Form.Item name="carryForwardExpiresAfterMonths" label="Expiry (Months)">
                <InputNumber min={1} max={12} style={{ width: '100%' }} />
              </Form.Item>
            </Col>
          </>
        )}
      </Row>

      <Divider />

      <Text strong>Balance & Overdraw Rules</Text>
      <Row gutter={16} style={{ marginTop: 8 }}>
        <Col span={12}>
          <Form.Item
            name="exceedBalanceMode"
            label="Exceed Balance Mode"
            rules={[{ required: true }]}
          >
            <Select
              data-testid="exceed-balance-select"
              onChange={(val) => setExceedMode(val)}
              options={[
                { value: 'noLimit', label: 'No Limit (Unlimited Negative)' },
                { value: 'yearEndLimit', label: 'Year End Limit (Capped Negative)' },
                { value: 'markAsLOP', label: 'Mark as LOP (Loss of Pay)' },
              ]}
            />
          </Form.Item>
        </Col>
        {exceedMode === 'yearEndLimit' && (
          <Col span={12}>
            <Form.Item
              name="exceedBalanceLimitDays"
              label="Negative Balance Limit (Days)"
              rules={[{ required: true, message: 'Please enter negative balance limit' }]}
            >
              <InputNumber
                data-testid="negative-balance-limit"
                min={0}
                style={{ width: '100%' }}
              />
            </Form.Item>
          </Col>
        )}
      </Row>

      <Row gutter={16}>
        <Col span={12}>
          <Form.Item
            name="pastBookingLimitDays"
            label="Past-Booking Limit (Days)"
            extra="Maximum days in the past leave can be booked (leave empty for no limit)"
          >
            <InputNumber
              data-testid="past-booking-limit"
              min={0}
              max={365}
              precision={0}
              style={{ width: '100%' }}
              placeholder="e.g. 15"
            />
          </Form.Item>
        </Col>
      </Row>

      {isSickLeave && (
        <>
          <Divider />
          <Text strong>Sick Leave Document Rules</Text>
          <Row gutter={16} style={{ marginTop: 8 }}>
            <Col span={8}>
              <Form.Item
                name="requiresDocument"
                label="Document Required"
                valuePropName="checked"
              >
                <Switch
                  data-testid="requires-document-switch"
                  onChange={(checked) => setRequiresDocOn(checked)}
                />
              </Form.Item>
            </Col>
          </Row>
          {requiresDocOn && (
            <Row gutter={16}>
              <Col span={24}>
                <Form.Item
                  name="docThresholdMode"
                  label="Require Supporting Document When Sick Leave Exceeds"
                  rules={[{ required: true, message: 'Please select document threshold' }]}
                >
                  <Radio.Group
                    optionType="button"
                    buttonStyle="solid"
                    onChange={(e) => setDocThresholdMode(e.target.value)}
                    data-testid="doc-threshold-options"
                    style={{ display: 'flex', flexWrap: 'wrap', gap: 4 }}
                  >
                    <Radio.Button value="always">Always</Radio.Button>
                    <Radio.Button value="1">More than 1d</Radio.Button>
                    <Radio.Button value="2">More than 2d</Radio.Button>
                    <Radio.Button value="3">More than 3d</Radio.Button>
                    <Radio.Button value="4">More than 4d</Radio.Button>
                    <Radio.Button value="custom">Custom</Radio.Button>
                  </Radio.Group>
                </Form.Item>
              </Col>
              {docThresholdMode === 'custom' && (
                <Col span={12}>
                  <Form.Item
                    name="customDocumentDays"
                    label="Custom Days Threshold (More Than)"
                    rules={[
                      { required: true, message: 'Please enter number of days' },
                      { type: 'number', min: 0.5, message: 'Threshold must be greater than 0 days' },
                    ]}
                    extra="Document will be required when applied working days exceed this number"
                  >
                    <InputNumber
                      data-testid="custom-document-days"
                      min={0.5}
                      max={365}
                      style={{ width: '100%' }}
                      placeholder="e.g. 5"
                    />
                  </Form.Item>
                </Col>
              )}
            </Row>
          )}
        </>
      )}

      <Divider />

      <Text strong>Eligibility Matrix</Text>
      <Row gutter={16} style={{ marginTop: 8 }}>
        <Col span={12}>
          <Form.Item name="departmentIds" label="Departments (Empty for All)">
            <Select
              mode="multiple"
              allowClear
              placeholder="All departments"
              options={departments.map((d) => ({ value: d.id, label: d.name }))}
            />
          </Form.Item>
        </Col>
        <Col span={12}>
          <Form.Item name="designationIds" label="Designations (Empty for All)">
            <Select
              mode="multiple"
              allowClear
              placeholder="All designations"
              options={designations.map((d) => ({ value: d.id, label: d.name }))}
            />
          </Form.Item>
        </Col>
      </Row>
      <Row gutter={16}>
        <Col span={12}>
          <Form.Item name="locationIds" label="Work Locations (Empty for All)">
            <Select
              mode="multiple"
              allowClear
              placeholder="All locations"
              options={locations.map((l) => ({ value: l.id, label: l.name }))}
            />
          </Form.Item>
        </Col>
        <Col span={12}>
          <Form.Item name="gender" label="Gender Eligibility">
            <Select
              options={[
                { value: 'ALL', label: 'All Genders' },
                { value: 'MALE', label: 'Male' },
                { value: 'FEMALE', label: 'Female' },
                { value: 'OTHER', label: 'Other' },
              ]}
            />
          </Form.Item>
        </Col>
      </Row>
      <Row gutter={16}>
        <Col span={24}>
          <Form.Item
            name="employeeIds"
            label="Employees (Empty for All)"
            extra="Only these employees can use this leave type."
          >
            <EmployeePicker multiple ariaLabel="Employees" placeholder="All employees" />
          </Form.Item>
        </Col>
      </Row>

      <Form.Item style={{ marginTop: 16 }}>
        <Space>
          <Button type="primary" htmlType="submit" loading={saving}>
            Save Policy
          </Button>
          {onCancel && (
            <Button onClick={onCancel} disabled={saving}>
              Cancel
            </Button>
          )}
        </Space>
      </Form.Item>
    </Form>
  );
}

PolicyForm.propTypes = {
  leaveType: PropTypes.shape({
    id: PropTypes.string.isRequired,
    name: PropTypes.string,
    code: PropTypes.string,
    policy: PropTypes.object,
  }).isRequired,
  onSuccess: PropTypes.func,
  onCancel: PropTypes.func,
};
