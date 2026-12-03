import { useCallback, useEffect, useState } from 'react';
import dayjs from 'dayjs';
import PropTypes from 'prop-types';
import {
  Alert,
  Button,
  Card,
  Col,
  DatePicker,
  Drawer,
  Form,
  Input,
  Modal,
  Popconfirm,
  Progress,
  Row,
  Space,
  Statistic,
  Table,
  Tag,
  Typography,
  theme,
} from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate } from '@shared/ui/format.js';
import { errorMsg, successMsg } from '@shared/ui/msgHelper.js';
import { EmployeePicker } from '../../core/leave/EmployeePicker.jsx';
import { performanceService } from './performanceService.js';
import { applyFieldErrors, day, ratingText } from './performanceLabels.js';
import { RateReviewModal } from './RateReviewModal.jsx';

const { Text } = Typography;

const CYCLE_FIELDS = ['name', 'periodStart', 'periodEnd', 'selfReviewDeadline', 'managerReviewDeadline'];

/** A deadline field may not be after the other one, as the server checks. */
const deadlineOrder = ({ getFieldValue }) => ({
  validator(_, value) {
    const manager = getFieldValue('managerReviewDeadline');
    if (!value || !manager || !value.isAfter(manager, 'day')) return Promise.resolve();
    return Promise.reject(new Error('Must not be after the manager review deadline'));
  },
});

/**
 * Performance cycles (W-106.1 section 5), for HR: the cycle list, "New cycle", "Edit deadlines", "Activate" (every
 * active employee gets a review) and "Close cycle". "Progress" opens the cycle's summary and its reviews, flags those
 * with no manager, and offers "Assign manager" and "Rate". The rating scale is fixed at 1-5: there is no scale field.
 */
export function PerformanceCyclesScreen() {
  const { token } = theme.useToken();
  const canManage = useCan('hrms.performance.manage');

  const [cycles, setCycles] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState(null);
  const [progress, setProgress] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setCycles(await performanceService.listCycles());
    } catch (err) {
      setCycles([]);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  const act = async (work, done) => {
    try {
      await work();
      successMsg(done);
      load();
    } catch (err) {
      errorMsg(err || 'The change was not saved.');
    }
  };

  const columns = [
    { title: 'Cycle', dataIndex: 'name', key: 'name', render: (v) => <Text strong>{v}</Text> },
    {
      title: 'Period',
      key: 'period',
      render: (_, row) => `${formatDate(row.periodStart)} to ${formatDate(row.periodEnd)}`,
    },
    {
      title: 'Self-review due',
      dataIndex: 'selfReviewDeadline',
      key: 'selfReviewDeadline',
      render: (d) => formatDate(d),
    },
    {
      title: 'Rating due',
      dataIndex: 'managerReviewDeadline',
      key: 'managerReviewDeadline',
      render: (d) => formatDate(d),
    },
    { title: 'Status', dataIndex: 'status', key: 'status', render: (s) => <StatusTag status={s} /> },
    {
      title: 'Actions',
      key: 'actions',
      render: (_, row) => (
        <Space wrap size="small">
          {row.status !== 'DRAFT' && (
            <Button size="small" onClick={() => setProgress(row)}>
              Progress
            </Button>
          )}
          {canManage && row.status !== 'CLOSED' && (
            <Button size="small" onClick={() => setEditing(row)}>
              Edit deadlines
            </Button>
          )}
          {canManage && row.status === 'DRAFT' && (
            <Popconfirm
              title="Activate this cycle?"
              description="Every active employee gets a review, with their reporting manager as the rater."
              okText="Activate"
              cancelText="Cancel"
              onConfirm={() =>
                act(() => performanceService.activateCycle(row.id), 'The cycle is active. Every active employee has a review.')
              }
            >
              <Button type="primary" size="small">
                Activate
              </Button>
            </Popconfirm>
          )}
          {canManage && row.status === 'ACTIVE' && (
            <Popconfirm
              title="Close this cycle?"
              description="Reviews not yet rated stay as they are. Nothing in a closed cycle can change."
              okText="Close cycle"
              cancelText="Cancel"
              onConfirm={() => act(() => performanceService.closeCycle(row.id), 'The cycle is closed.')}
            >
              <Button danger size="small">
                Close cycle
              </Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ];

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG }} data-testid="performance-cycles-screen">
      <PageHeader
        title="Performance cycles"
        subtitle="Create a review cycle, activate it, follow its progress and close it. Ratings run from 1 to 5."
        count={loading || error ? undefined : String(cycles.length)}
        actions={
          canManage ? (
            <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreating(true)}>
              New cycle
            </Button>
          ) : null
        }
      />
      <Card variant="borderless">
        {error ? (
          <LoadError title="Could not load the review cycles" error={error} onRetry={load} />
        ) : (
          <Table
            rowKey="id"
            loading={loading}
            columns={columns}
            dataSource={cycles}
            pagination={{ pageSize: 20, hideOnSinglePage: true }}
            locale={{ emptyText: 'No review cycle yet. Press New cycle to start one.' }}
            scroll={{ x: 'max-content' }}
          />
        )}
      </Card>
      <CycleFormModal open={creating} onClose={() => setCreating(false)} onSaved={load} />
      <DeadlinesModal cycle={editing} onClose={() => setEditing(null)} onSaved={load} />
      <ProgressDrawer cycle={progress} onClose={() => setProgress(null)} canManage={canManage} />
    </div>
  );
}

/** New cycle: name, period and the two deadlines. */
function CycleFormModal({ open, onClose, onSaved }) {
  const [form] = Form.useForm();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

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
      await performanceService.createCycle({
        name: values.name,
        periodStart: day(values.period?.[0]),
        periodEnd: day(values.period?.[1]),
        selfReviewDeadline: day(values.selfReviewDeadline),
        managerReviewDeadline: day(values.managerReviewDeadline),
      });
      successMsg('Cycle created', 'Activate it when the reviews should start.');
      form.resetFields();
      onClose();
      onSaved();
    } catch (err) {
      if (!applyFieldErrors(form, err, CYCLE_FIELDS)) setError(err?.message || 'The cycle was not created.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title="New review cycle"
      open={open}
      onCancel={onClose}
      onOk={submit}
      okText="Save cycle"
      confirmLoading={busy}
      destroyOnClose
    >
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
      <Form form={form} layout="vertical" preserve={false}>
        <Form.Item name="name" label="Name" rules={[{ required: true, whitespace: true, message: 'Name the cycle' }]}>
          <Input maxLength={150} placeholder="FY 2026 annual review" aria-label="Name" />
        </Form.Item>
        <Form.Item name="period" label="Period reviewed" rules={[{ required: true, message: 'Choose the period' }]}>
          <DatePicker.RangePicker style={{ width: '100%' }} format="DD MMM YYYY" />
        </Form.Item>
        <DeadlineFields />
      </Form>
    </Modal>
  );
}

function DeadlineFields() {
  return (
    <Row gutter={16}>
      <Col xs={24} sm={12}>
        <Form.Item
          name="selfReviewDeadline"
          label="Self-review deadline"
          dependencies={['managerReviewDeadline']}
          rules={[{ required: true, message: 'Choose the day' }, deadlineOrder]}
        >
          <DatePicker style={{ width: '100%' }} format="DD MMM YYYY" />
        </Form.Item>
      </Col>
      <Col xs={24} sm={12}>
        <Form.Item
          name="managerReviewDeadline"
          label="Manager review deadline"
          rules={[{ required: true, message: 'Choose the day' }]}
        >
          <DatePicker style={{ width: '100%' }} format="DD MMM YYYY" />
        </Form.Item>
      </Col>
    </Row>
  );
}

/** Edit deadlines of a cycle that is not closed. The deadline day itself is still allowed. */
function DeadlinesModal({ cycle, onClose, onSaved }) {
  const [form] = Form.useForm();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  useEffect(() => {
    if (cycle) {
      setError(null);
      form.setFieldsValue({
        selfReviewDeadline: cycle.selfReviewDeadline ? dayjs(cycle.selfReviewDeadline) : null,
        managerReviewDeadline: cycle.managerReviewDeadline ? dayjs(cycle.managerReviewDeadline) : null,
      });
    }
  }, [cycle, form]);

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
      await performanceService.updateDeadlines(cycle.id, {
        selfReviewDeadline: day(values.selfReviewDeadline),
        managerReviewDeadline: day(values.managerReviewDeadline),
      });
      successMsg('Deadlines saved');
      onClose();
      onSaved();
    } catch (err) {
      if (!applyFieldErrors(form, err, CYCLE_FIELDS)) setError(err?.message || 'The deadlines were not saved.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={cycle ? `Deadlines of ${cycle.name}` : 'Deadlines'}
      open={Boolean(cycle)}
      onCancel={onClose}
      onOk={submit}
      okText="Save deadlines"
      confirmLoading={busy}
      forceRender
    >
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
      <Form form={form} layout="vertical">
        <DeadlineFields />
      </Form>
    </Modal>
  );
}

/** A cycle's progress and its reviews, with "Assign manager" and "Rate". */
function ProgressDrawer({ cycle, onClose, canManage }) {
  const { token } = theme.useToken();
  const [summary, setSummary] = useState(null);
  const [reviews, setReviews] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [assigning, setAssigning] = useState(null);
  const [rating, setRating] = useState(null);

  const load = useCallback(async () => {
    if (!cycle) return;
    setLoading(true);
    setError(null);
    try {
      const [s, r] = await Promise.all([
        performanceService.getCycleSummary(cycle.id),
        performanceService.getCycleReviews(cycle.id),
      ]);
      setSummary(s);
      setReviews(r);
    } catch (err) {
      setSummary(null);
      setReviews([]);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, [cycle]);

  useEffect(() => {
    load();
  }, [load]);

  const open = cycle?.status !== 'CLOSED';
  const columns = [
    {
      title: 'Employee',
      key: 'employee',
      render: (_, row) => (
        <span>
          <Text strong>{row.employeeName || EMPTY}</Text>
          {row.employeeNumber && <Text type="secondary"> ({row.employeeNumber})</Text>}
        </span>
      ),
    },
    {
      title: 'Manager',
      key: 'manager',
      render: (_, row) => (row.managerId ? row.managerName || EMPTY : <Tag color="warning">No manager</Tag>),
    },
    { title: 'Stage', dataIndex: 'status', key: 'status', render: (s) => <StatusTag status={s} /> },
    { title: 'Self-rating', dataIndex: 'selfRating', key: 'selfRating', render: (v) => ratingText(v) },
    { title: 'Rating', dataIndex: 'managerRating', key: 'managerRating', render: (v) => ratingText(v) },
    {
      title: 'Actions',
      key: 'actions',
      render: (_, row) => (
        <Space wrap size="small">
          {canManage && open && row.status !== 'COMPLETED' && (
            <Button size="small" onClick={() => setAssigning(row)}>
              {row.managerId ? 'Change manager' : 'Assign manager'}
            </Button>
          )}
          {row.canRate && (
            <Button type="primary" size="small" onClick={() => setRating(row)}>
              Rate
            </Button>
          )}
          {!row.canRate && row.status === 'COMPLETED' && (
            <Button size="small" onClick={() => setRating(row)}>
              View
            </Button>
          )}
        </Space>
      ),
    },
  ];

  return (
    <Drawer
      title={cycle ? `Progress of ${cycle.name}` : 'Progress'}
      width={Math.min(960, typeof window !== 'undefined' ? window.innerWidth : 960)}
      open={Boolean(cycle)}
      onClose={onClose}
      destroyOnClose
    >
      {error ? (
        <LoadError title="Could not load the cycle's progress" error={error} onRetry={load} />
      ) : (
        <Space orientation="vertical" size="middle" style={{ width: '100%' }}>
          {summary && (
            <>
              <Progress percent={summary.completionPercent} aria-label="Reviews rated" />
              <Row gutter={[token.margin, token.margin]}>
                <Col xs={12} md={6}>
                  <Statistic title="Reviews" value={summary.totalReviews} />
                </Col>
                <Col xs={12} md={6}>
                  <Statistic title="Rated" value={summary.completedReviews} />
                </Col>
                <Col xs={12} md={6}>
                  <Statistic title="Waiting for self-review" value={summary.pendingSelfReviews} />
                </Col>
                <Col xs={12} md={6}>
                  <Statistic title="Waiting for rating" value={summary.pendingManagerReviews} />
                </Col>
                <Col xs={12} md={6}>
                  <Statistic title="No manager" value={summary.unassignedReviews} />
                </Col>
                <Col xs={12} md={6}>
                  <Statistic
                    title="Average rating"
                    value={summary.averageRating == null ? EMPTY : Number(summary.averageRating).toFixed(2)}
                  />
                </Col>
              </Row>
              {summary.unassignedReviews > 0 && open && (
                <Alert
                  type="warning"
                  showIcon
                  message={`${summary.unassignedReviews} review(s) have no manager. Assign one, or rate them yourself.`}
                />
              )}
            </>
          )}
          <Table
            rowKey="id"
            size="small"
            loading={loading}
            columns={columns}
            dataSource={reviews}
            pagination={{ pageSize: 20, hideOnSinglePage: true }}
            locale={{ emptyText: 'No reviews in this cycle.' }}
            scroll={{ x: 'max-content' }}
          />
        </Space>
      )}
      <AssignManagerModal review={assigning} onClose={() => setAssigning(null)} onSaved={load} />
      <RateReviewModal review={rating} open={Boolean(rating)} onClose={() => setRating(null)} onRated={load} />
    </Drawer>
  );
}

/** Sets or changes the rater of a review: an active employee, never the review's own. */
function AssignManagerModal({ review, onClose, onSaved }) {
  const [form] = Form.useForm();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  useEffect(() => {
    if (review) {
      form.resetFields();
      setError(null);
    }
  }, [review, form]);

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
      await performanceService.assignManager(review.id, values.managerId);
      successMsg('Manager assigned', 'The review now shows in that manager’s Team reviews.');
      onClose();
      onSaved();
    } catch (err) {
      if (!applyFieldErrors(form, err, ['managerId'])) setError(err?.message || 'The manager was not assigned.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={review ? `Manager for ${review.employeeName || 'this review'}` : 'Assign manager'}
      open={Boolean(review)}
      onCancel={onClose}
      onOk={submit}
      okText="Save manager"
      confirmLoading={busy}
      forceRender
    >
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
      <Form form={form} layout="vertical">
        <Form.Item name="managerId" label="Manager" rules={[{ required: true, message: 'Choose the manager' }]}>
          <EmployeePicker ariaLabel="Manager" />
        </Form.Item>
      </Form>
    </Modal>
  );
}

CycleFormModal.propTypes = {
  open: PropTypes.bool,
  onClose: PropTypes.func.isRequired,
  onSaved: PropTypes.func.isRequired,
};

DeadlinesModal.propTypes = {
  cycle: PropTypes.object,
  onClose: PropTypes.func.isRequired,
  onSaved: PropTypes.func.isRequired,
};

ProgressDrawer.propTypes = {
  cycle: PropTypes.object,
  onClose: PropTypes.func.isRequired,
  canManage: PropTypes.bool,
};

AssignManagerModal.propTypes = {
  review: PropTypes.object,
  onClose: PropTypes.func.isRequired,
  onSaved: PropTypes.func.isRequired,
};

export default PerformanceCyclesScreen;
