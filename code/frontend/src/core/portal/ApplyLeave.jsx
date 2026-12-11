import { useState, useEffect, useMemo } from 'react';
import PropTypes from 'prop-types';
import { useNavigate } from 'react-router-dom';
import { Card, Form, Button, Space, Alert, Spin, Select, DatePicker, Switch, Input, Row, Col, Typography, theme } from 'antd';
import { SaveOutlined, SendOutlined, PlusOutlined, DeleteOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { useCan, NotEntitled } from '@shell/screens';
import { portalService } from '@shell/portal/portalService.js';
import { leaveTypeService } from '../leave/leaveTypeService.js';
import { leaveRequestService } from '../leave/leaveRequestService.js';
import { LeaveAttachmentUpload, normalizeDocumentIds } from '../leave/LeaveRequestFields.jsx';
import { getSickLeaveDocumentRule } from '../leave/leavePolicyUtils.js';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';

const { TextArea } = Input;
const { Text } = Typography;

export const MAX_BATCH_ROWS = 20;

function buildInitialRows(initialValues) {
  if (Array.isArray(initialValues?.rows) && initialValues.rows.length > 0) {
    return initialValues.rows.map((r) => ({ isHalfDay: false, ...r }));
  }
  if (initialValues && typeof initialValues === 'object' && Object.keys(initialValues).length > 0) {
    return [{ isHalfDay: false, ...initialValues }];
  }
  return [{ isHalfDay: false }];
}

function extractRowErrors(err) {
  const fieldErrors = err?.fieldErrors || err?.response?.data?.fieldErrors || {};
  const mapped = {};
  for (const [key, msg] of Object.entries(fieldErrors)) {
    const match = /^rows\[(\d+)\]$/.exec(key);
    if (match) {
      mapped[Number(match[1])] = msg;
    }
  }
  return mapped;
}

function LeaveRowCard({
  form,
  field,
  index,
  canRemove,
  onRemove,
  leaveTypes,
  errorText,
  token,
}) {
  const leaveTypeId = Form.useWatch(['rows', field.name, 'leaveTypeId'], form);
  const fromDate = Form.useWatch(['rows', field.name, 'fromDate'], form);
  const toDate = Form.useWatch(['rows', field.name, 'toDate'], form);
  const isHalfDay = Boolean(Form.useWatch(['rows', field.name, 'isHalfDay'], form));

  const selectedLeaveType = leaveTypes.find((t) => t.id === leaveTypeId);
  const docRule = getSickLeaveDocumentRule(selectedLeaveType, { fromDate, toDate, isHalfDay });

  return (
    <Card
      size="small"
      data-testid={`leave-row-${index}`}
      style={{
        marginBottom: token.marginMD,
        borderColor: errorText ? token.colorErrorBorder : token.colorBorderSecondary,
        background: errorText ? token.colorErrorBg : token.colorBgContainer,
        borderRadius: token.borderRadiusLG,
      }}
      title={<Text strong>{`Row ${index + 1}`}</Text>}
      extra={
        <Button
          type="text"
          danger
          size="small"
          icon={<DeleteOutlined />}
          disabled={!canRemove}
          onClick={() => onRemove(field.name, index)}
          data-testid={`btn-remove-row-${index}`}
        >
          Remove
        </Button>
      }
    >
      {errorText && (
        <Alert
          type="error"
          showIcon
          message={errorText}
          data-testid={`leave-row-error-${index}`}
          style={{ marginBottom: token.marginSM }}
        />
      )}

      <Form.Item
        name={[field.name, 'leaveTypeId']}
        label="Leave Type"
        rules={[{ required: true, message: 'Please select a leave type' }]}
      >
        <Select
          placeholder="Select leave type"
          showSearch
          optionFilterProp="label"
          options={leaveTypes.map((t) => ({
            value: t.id,
            label: `${t.name} (${t.code})`,
          }))}
        />
      </Form.Item>

      <Row gutter={16}>
        <Col xs={24} sm={12}>
          <Form.Item
            name={[field.name, 'fromDate']}
            label="From Date"
            rules={[{ required: true, message: 'Please select start date' }]}
          >
            <DatePicker style={{ width: '100%' }} format="YYYY-MM-DD" />
          </Form.Item>
        </Col>
        <Col xs={24} sm={12}>
          <Form.Item
            name={[field.name, 'toDate']}
            label="To Date"
            rules={[{ required: true, message: 'Please select end date' }]}
          >
            <DatePicker style={{ width: '100%' }} format="YYYY-MM-DD" />
          </Form.Item>
        </Col>
      </Row>

      <Row gutter={16} align="middle">
        <Col span={8}>
          <Form.Item name={[field.name, 'isHalfDay']} label="Half Day" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Col>
        {isHalfDay && (
          <Col span={16}>
            <Form.Item
              name={[field.name, 'halfDayPeriod']}
              label="Period"
              rules={[{ required: true, message: 'Select half day period' }]}
            >
              <Select
                placeholder="Select period"
                options={[
                  { value: 'FIRST', label: 'First Half' },
                  { value: 'SECOND', label: 'Second Half' },
                ]}
              />
            </Form.Item>
          </Col>
        )}
      </Row>

      <Form.Item
        name={[field.name, 'reason']}
        label="Reason"
        rules={[{ required: true, message: 'Please enter a reason' }]}
      >
        <TextArea rows={2} placeholder="Enter reason for leave" />
      </Form.Item>

      <Form.Item
        name={[field.name, 'documentIds']}
        label="Supporting Documents / Attachments"
        required={docRule.requiredNow}
        extra={docRule.hint || 'Upload supporting documents (PDF, JPG, PNG) if required by the leave policy.'}
        getValueFromEvent={normalizeDocumentIds}
        rules={[
          {
            validator: (_, value) => {
              if (docRule.requiredNow && normalizeDocumentIds(value).length === 0) {
                return Promise.reject(new Error(docRule.hint || 'Supporting document is required'));
              }
              return Promise.resolve();
            },
          },
        ]}
        style={{ marginBottom: 0 }}
      >
        <LeaveAttachmentUpload buttonId={index === 0 ? 'btn-leave-attach-document' : `btn-leave-attach-document-${index}`} />
      </Form.Item>
    </Card>
  );
}

LeaveRowCard.propTypes = {
  form: PropTypes.object.isRequired,
  field: PropTypes.object.isRequired,
  index: PropTypes.number.isRequired,
  canRemove: PropTypes.bool.isRequired,
  onRemove: PropTypes.func.isRequired,
  leaveTypes: PropTypes.array.isRequired,
  errorText: PropTypes.string,
  token: PropTypes.object.isRequired,
};

export function ApplyLeave({ employeeId: propEmployeeId, initialValues, onSuccess }) {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canApply = useCan('core.leave.apply');

  const [form] = Form.useForm();
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [panels, setPanels] = useState(null);
  const [eligibleTypes, setEligibleTypes] = useState([]);
  const [errorMessage, setErrorMessage] = useState(null);
  const [rowErrors, setRowErrors] = useState({});

  const initialRows = useMemo(() => buildInitialRows(initialValues), [initialValues]);

  useEffect(() => {
    let active = true;

    async function init() {
      setLoading(true);
      setErrorMessage(null);
      try {
        const [panelsData, profileData] = await Promise.all([
          portalService.getPanels().catch(() => []),
          propEmployeeId ? Promise.resolve({ id: propEmployeeId }) : portalService.getProfile().catch(() => null),
        ]);

        if (!active) return;

        const resolvedPanels = Array.isArray(panelsData) ? panelsData : [];
        setPanels(resolvedPanels);

        const meId = profileData?.id || propEmployeeId;

        if (meId) {
          const types = await leaveTypeService.eligible(meId);
          if (active) {
            setEligibleTypes(Array.isArray(types) ? types : []);
          }
        }
      } catch (err) {
        if (active) {
          setErrorMessage(err?.message || err?.response?.data?.message || 'Failed to initialize leave application');
        }
      } finally {
        if (active) setLoading(false);
      }
    }

    init();

    return () => {
      active = false;
    };
  }, [propEmployeeId]);

  if (!canApply) {
    return <NotEntitled action="core.leave.apply" />;
  }

  if (!loading && panels && !panels.some((p) => p.code === 'leave' || p.key === 'leave')) {
    return <NotEntitled action="leave module / panel" />;
  }

  const handleFinish = async (values, submitNow) => {
    setSubmitting(true);
    setErrorMessage(null);
    setRowErrors({});
    try {
      const normalizedRows = (values.rows || []).map((row) => ({
        leaveTypeId: row.leaveTypeId,
        fromDate: row.fromDate ? dayjs(row.fromDate).format('YYYY-MM-DD') : null,
        toDate: row.toDate ? dayjs(row.toDate).format('YYYY-MM-DD') : null,
        isHalfDay: !!row.isHalfDay,
        halfDayPeriod: row.isHalfDay ? row.halfDayPeriod : null,
        reason: row.reason,
        documentIds: normalizeDocumentIds(row.documentIds),
      }));

      if (normalizedRows.length === 1) {
        await leaveRequestService.create({ ...normalizedRows[0], submit: submitNow });
      } else {
        await leaveRequestService.createBatch({ rows: normalizedRows, submit: submitNow });
      }

      const count = normalizedRows.length;
      await successMsg(
        submitNow ? 'Leave Request Submitted' : 'Draft Saved',
        count === 1
          ? (submitNow ? 'Your leave request has been submitted for approval.' : 'Your leave request draft has been saved.')
          : (submitNow ? `${count} leave requests have been submitted for approval.` : `${count} leave request drafts have been saved.`),
      );

      if (onSuccess) {
        onSuccess();
      } else {
        navigate('/me/leave');
      }
    } catch (err) {
      const mappedRowErrors = extractRowErrors(err);
      if (Object.keys(mappedRowErrors).length > 0) {
        setRowErrors(mappedRowErrors);
      }
      const msg = err?.message || err?.response?.data?.message || 'Failed to save leave request';
      setErrorMessage(msg);
      await errorMsg(err);
    } finally {
      setSubmitting(false);
    }
  };

  const handleValuesChange = (changedValues) => {
    if (!changedValues?.rows || Object.keys(rowErrors).length === 0) return;
    setRowErrors((prev) => {
      const next = { ...prev };
      Object.keys(changedValues.rows).forEach((idx) => {
        delete next[Number(idx)];
      });
      return next;
    });
  };

  return (
    <div className="saas-page-container fadeSlideUp" style={{ maxWidth: 860, margin: '0 auto', padding: token.paddingLG }} data-testid="apply-leave-page">
      <Space direction="vertical" size="large" style={{ width: '100%' }}>
        <PageHeader
          title="Apply for Leave"
          onBack={() => navigate('/me/leave')}
          backLabel="Back to Leave"
        />

        {loading ? (
          <Card variant="borderless" className="saas-card" style={{ textAlign: 'center', padding: token.paddingXL }}>
            <Spin size="large" tip="Loading eligible leave types..." />
          </Card>
        ) : (
          <Card variant="borderless" className="saas-card">
            {errorMessage && (
              <Alert
                type="error"
                showIcon
                message="Leave Application Error"
                description={errorMessage}
                style={{ marginBottom: token.marginLG }}
                closable
                onClose={() => setErrorMessage(null)}
              />
            )}

            <Form
              form={form}
              layout="vertical"
              initialValues={{ rows: initialRows }}
              onValuesChange={handleValuesChange}
              onFinish={(vals) => handleFinish(vals, true)}
            >
              <Form.List name="rows">
                {(fields, { add, remove }) => (
                  <>
                    {fields.map((field, index) => (
                      <LeaveRowCard
                        key={field.key}
                        form={form}
                        field={field}
                        index={index}
                        canRemove={fields.length > 1}
                        onRemove={(name, idx) => {
                          remove(name);
                          setRowErrors((prev) => {
                            const next = {};
                            for (const [k, v] of Object.entries(prev)) {
                              const num = Number(k);
                              if (num < idx) next[num] = v;
                              else if (num > idx) next[num - 1] = v;
                            }
                            return next;
                          });
                        }}
                        leaveTypes={eligibleTypes}
                        errorText={rowErrors[index]}
                        token={token}
                      />
                    ))}

                    <Button
                      type="dashed"
                      block
                      icon={<PlusOutlined />}
                      disabled={fields.length >= MAX_BATCH_ROWS}
                      onClick={() => add({ isHalfDay: false })}
                      id="btn-add-leave-row"
                      style={{ marginBottom: token.marginMD }}
                    >
                      Add Another Leave Row
                    </Button>
                  </>
                )}
              </Form.List>

              <div style={{ display: 'flex', justifyContent: 'flex-end', gap: token.marginSM, marginTop: token.marginLG }}>
                <Button
                  icon={<SaveOutlined />}
                  className="btn-spring"
                  loading={submitting}
                  onClick={() => {
                    form.validateFields()
                      .then((vals) => handleFinish(vals, false))
                      .catch(() => {});
                  }}
                  id="btn-save-draft"
                >
                  Save Draft
                </Button>
                <Button
                  type="primary"
                  className="btn-spring"
                  icon={<SendOutlined />}
                  loading={submitting}
                  htmlType="submit"
                  id="btn-submit-leave"
                >
                  Submit
                </Button>
              </div>
            </Form>
          </Card>
        )}
      </Space>
    </div>
  );
}

ApplyLeave.propTypes = {
  employeeId: PropTypes.oneOfType([PropTypes.string, PropTypes.number]),
  initialValues: PropTypes.object,
  onSuccess: PropTypes.func,
};

export default ApplyLeave;
