import PropTypes from 'prop-types';
import { useEffect, useState, useCallback } from 'react';
import { useParams, useNavigate, useLocation } from 'react-router-dom';
import {
  Card,
  Descriptions,
  Table,
  Timeline,
  Tag,
  Button,
  Typography,
  Modal,
  Form,
  Select,
  Input,
  theme,
} from 'antd';
import { SwapOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { successMsg, errorMsg } from '@shared/ui/msgHelper.js';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';
import { approvalService } from './approvalService.js';
import { useEmployeeSearch } from './useEmployeeSearch.js';
import { getItemRoute } from './itemRoutes.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { resolveBackTarget } from '@shared/ui/listView.js';

const { Text } = Typography;

/** A person as the reply names them (D-79); the id alone is never shown. */
function personName(name) {
  return name || EMPTY;
}

const STATUS_TAGS = {
  PENDING: 'gold',
  APPROVED: 'green',
  REJECTED: 'red',
  CANCELLED: 'default',
};

export function InstanceDetail({ instanceId: propInstanceId } = {}) {
  const params = useParams();
  const instanceId = propInstanceId || params?.instanceId;
  const { token } = theme.useToken();
  const navigate = useNavigate();
  const location = useLocation();
  const backTo = resolveBackTarget(location.state?.from, ['/approvals'], '/approvals');
  const canManage = useCan('core.approval.manage');

  const [loading, setLoading] = useState(false);
  const [instance, setInstance] = useState(null);
  const [historyEvents, setHistoryEvents] = useState([]);

  // Reassign modal state
  const [reassignOpen, setReassignOpen] = useState(false);
  const [reassignForm] = Form.useForm();
  const [reassigning, setReassigning] = useState(false);

  // Employee picker for reassign
  const {
    options: employeeOptions,
    loading: searchLoading,
    error: searchError,
    search: searchEmployees,
  } = useEmployeeSearch();

  const loadData = useCallback(async () => {
    if (!instanceId) return;
    setLoading(true);

    try {
      const inst = await approvalService.get(instanceId);
      setInstance(inst);
    } catch (err) {
      await errorMsg(err);
    }

    try {
      const hist = await approvalService.history(instanceId);
      setHistoryEvents(hist?.steps || hist?.events || (Array.isArray(hist) ? hist : []));
    } catch {
      setHistoryEvents([]);
    } finally {
      setLoading(false);
    }
  }, [instanceId]);

  useEffect(() => {
    loadData();
  }, [loadData]);

  const handleReassign = async () => {
    try {
      const values = await reassignForm.validateFields();
      setReassigning(true);
      await approvalService.reassign(instanceId, values);
      setReassignOpen(false);
      reassignForm.resetFields();
      await successMsg('Step Reassigned', 'Approval step has been reassigned.');
      loadData();
    } catch (err) {
      if (err?.errorFields) return;
      await errorMsg(err);
    } finally {
      setReassigning(false);
    }
  };

  const stepsColumns = [
    {
      title: 'Step',
      dataIndex: 'stepIndex',
      key: 'stepIndex',
      width: 80,
      render: (index) => `Step ${index + 1}`,
    },
    {
      title: 'Approver Kind',
      dataIndex: 'approverKind',
      key: 'approverKind',
      width: 180,
    },
    {
      title: 'Assignee',
      key: 'assignee',
      render: (_, step) => {
        if (step.assigneeEmployeeName && step.assigneeRoleName) {
          return `${step.assigneeEmployeeName} (on behalf of role ${step.assigneeRoleName})`;
        }
        if (step.assigneeEmployeeName) {
          return step.assigneeEmployeeName;
        }
        if (step.assigneeRoleName) {
          return <Tag color="geekblue">{`For role: ${step.assigneeRoleName}`}</Tag>;
        }
        return EMPTY;
      },
    },
    {
      title: 'Decision',
      dataIndex: 'decision',
      key: 'decision',
      width: 120,
      render: (decision) =>
        decision ? (
          <Tag color={STATUS_TAGS[decision] || 'default'}>{decision}</Tag>
        ) : (
          <Tag color="gold">PENDING</Tag>
        ),
    },
    {
      title: 'Comment',
      dataIndex: 'comment',
      key: 'comment',
      render: (comment) => comment || EMPTY,
    },
    {
      title: 'Approved Amount',
      dataIndex: 'approvedAmount',
      key: 'approvedAmount',
      width: 150,
      render: (amt) => formatMoney(amt),
    },
    {
      title: 'Decided At',
      dataIndex: 'decidedAt',
      key: 'decidedAt',
      width: 180,
      render: (date) => formatDate(date),
    },
  ];

  return (
    <div className="saas-page-container fadeSlideUp">
      <Card className="saas-card" variant="borderless" loading={loading}>
        <PageHeader
          title="Approval Instance Details"
          onBack={() => navigate(backTo)}
          backLabel="Inbox"
          backProps={{ id: 'btn-back-to-inbox' }}
          actions={
            canManage && instance?.status === 'PENDING' && (
              <Button
                className="btn-spring"
                icon={<SwapOutlined />}
                onClick={() => setReassignOpen(true)}
                id="btn-open-reassign"
              >
                Reassign Step
              </Button>
            )
          }
        />

        {instance && (
          <>
            <Descriptions
              bordered
              size="small"
              column={{ xs: 1, sm: 2, md: 3 }}
              style={{ marginBottom: token.marginLG }}
            >
              <Descriptions.Item label="Instance ID">{instance.id}</Descriptions.Item>
              <Descriptions.Item label="Flow Type">
                <Tag color="blue">{instance.flowType}</Tag>
              </Descriptions.Item>
              <Descriptions.Item label="Status">
                <Tag color={STATUS_TAGS[instance.status] || 'default'}>
                  {instance.status}
                </Tag>
              </Descriptions.Item>
              <Descriptions.Item label="Employee">
                {personName(instance.subjectEmployeeName)}
              </Descriptions.Item>
              <Descriptions.Item label="Subject Reference">
                {instance.subjectTable ? (
                  getItemRoute(instance.flowType, instance.subjectId) ? (
                    <Button
                      type="link"
                      className="btn-spring"
                      id="btn-view-subject-item"
                      style={{ padding: 0, height: 'auto' }}
                      onClick={() => navigate(getItemRoute(instance.flowType, instance.subjectId), { state: { from: backTo } })}
                    >
                      {instance.summary || `${instance.subjectTable} #${instance.subjectId}`}
                    </Button>
                  ) : (
                    instance.summary || `${instance.subjectTable} #${instance.subjectId}`
                  )
                ) : (
                  '—'
                )}
              </Descriptions.Item>
              <Descriptions.Item label="Started At">
                {formatDate(instance.startedAt)}
              </Descriptions.Item>
              <Descriptions.Item label="Completed At">
                {formatDate(instance.completedAt)}
              </Descriptions.Item>
            </Descriptions>

            <Text strong style={{ display: 'block', marginTop: token.marginLG, marginBottom: 12, fontSize: token.fontSizeLG }}>
              Approval Steps
            </Text>
            <Table
              className="saas-table"
              dataSource={instance.steps || []}
              columns={stepsColumns}
              rowKey="id"
              pagination={false}
              style={{ marginBottom: token.marginLG }}
            />

            <Text strong style={{ display: 'block', marginTop: token.marginLG, marginBottom: 16, fontSize: token.fontSizeLG }}>
              History Trail
            </Text>
            {historyEvents.length > 0 ? (
              <Timeline
                items={historyEvents.map((event, idx) => {
                  const label =
                    event.decision ||
                    (event.reassignedFromEmployeeId
                      ? 'REASSIGNED'
                      : event.eventType ||
                        `Step ${event.stepIndex !== undefined ? event.stepIndex + 1 : idx + 1}`);
                  const reason = event.comment || event.reassignReason || event.reason || '';
                  const time = event.decidedAt || event.createdAt || event.occurredAt;
                  const color =
                    label === 'APPROVED'
                      ? 'green'
                      : label === 'REJECTED'
                      ? 'red'
                      : label === 'REASSIGNED'
                      ? 'orange'
                      : 'blue';
                  return {
                    color,
                    children: (
                      <div>
                        <strong>{label}</strong>
                        {reason ? ` — ${reason}` : ''}
                        <div style={{ color: token.colorTextSecondary, fontSize: 12 }}>
                          {time ? formatDate(time) : ''}
                          {event.reassignedFromEmployeeId
                            ? ` • From: ${personName(event.reassignedFromEmployeeName)}`
                            : ''}
                          {event.assigneeEmployeeId
                            ? ` • Assignee: ${personName(event.assigneeName || event.assigneeEmployeeName)}`
                            : ''}
                          {event.assigneeRoleName && (event.decidedOnBehalfOfRole || event.assigneeEmployeeId)
                            ? ` • on behalf of role ${event.assigneeRoleName}`
                            : event.assigneeRoleName
                            ? ` • For role: ${event.assigneeRoleName}`
                            : ''}
                          {event.delegatedFromEmployeeId
                            ? ` • Delegated from: ${personName(event.delegatedFromEmployeeName)}`
                            : ''}
                          {event.escalatedFromEmployeeId
                            ? ` • Escalated from: ${personName(event.escalatedFromEmployeeName)}`
                            : ''}
                        </div>
                      </div>
                    ),
                  };
                })}
              />
            ) : (
              <Typography.Text type="secondary">No history events recorded.</Typography.Text>
            )}
          </>
        )}

        <Modal
          title="Reassign Step"
          open={reassignOpen}
          onOk={handleReassign}
          onCancel={() => setReassignOpen(false)}
          confirmLoading={reassigning}
          okText="Reassign"
        >
          <Form form={reassignForm} layout="vertical">
            <Form.Item
              name="employeeId"
              label="New Assignee Employee"
              rules={[{ required: true, message: 'Please select an employee.' }]}
            >
              <Select
                id="input-reassign-employee"
                showSearch
                placeholder="Search employee by name or ID"
                filterOption={false}
                loading={searchLoading}
                onSearch={searchEmployees}
                onFocus={() => {
                  if (employeeOptions.length === 0) searchEmployees('');
                }}
                options={employeeOptions}
                notFoundContent={searchError || undefined}
              />
            </Form.Item>
            <Form.Item
              name="reason"
              label="Reason"
              rules={[{ required: true, message: 'Please state the reason for reassignment.' }]}
            >
              <Input.TextArea id="input-reassign-reason" rows={3} placeholder="Reason for reassignment..." />
            </Form.Item>
          </Form>
        </Modal>
      </Card>
    </div>
  );
}

InstanceDetail.propTypes = {
  instanceId: PropTypes.string,
};
