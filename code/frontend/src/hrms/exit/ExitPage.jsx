import { useCallback, useEffect, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import dayjs from 'dayjs';
import {
  Alert,
  Button,
  Card,
  Col,
  DatePicker,
  Descriptions,
  Form,
  Input,
  InputNumber,
  List,
  Modal,
  Row,
  Skeleton,
  Space,
  Tag,
  Timeline,
  Typography,
  theme,
} from 'antd';
import { NotFound, useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { EMPTY, formatDate, formatDateTime, orEmpty } from '@shared/ui/format.js';
import { errorMsg, successMsg } from '@shared/ui/msgHelper.js';
import { exitService } from './exitService.js';
import { LETTER_TITLES, letterPath, nextStepText, reasonLabel } from './exitLabels.js';
import { resolveBackTarget } from '@shared/ui/listView.js';

const { Text } = Typography;

const day = (value) => (value ? value.format('YYYY-MM-DD') : null);

/** The modal of each action: its title, its button and the fields it asks for. */
const ACTIONS = {
  agree: { title: 'Agree the last working day', ok: 'Agree', fields: ['lastWorkingDay', 'note'] },
  confirm: { title: 'Confirm the exit', ok: 'Confirm exit', fields: ['lastWorkingDay', 'requiredNoticeDays', 'note'] },
  change: { title: 'Change the last working day', ok: 'Save', fields: ['lastWorkingDay'] },
  cancel: { title: 'Cancel the exit', ok: 'Cancel exit', fields: ['reason'] },
  waive: { title: 'Waive this item', ok: 'Waive', fields: ['reason'] },
};

/**
 * One exit (W-103 §11): the leaver and the dates, the steps so far, what the caller may do next, the clearance, the
 * final settlement and the letters. Mounts with the exits list and the approvals inbox, which links to it.
 */
export function ExitPage() {
  const { id } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canManage = useCan('hrms.exit.manage');
  const canApprove = useCan('hrms.exit.approve');
  const canStartSettlement = useCan('payroll.settlement.manage');

  const [exit, setExit] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [action, setAction] = useState(null);
  const [form] = Form.useForm();

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setExit(await exitService.get(id));
    } catch (err) {
      setExit(null);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, [id]);

  useEffect(() => {
    load();
  }, [load]);

  const backTo = resolveBackTarget(location.state?.from, ['/approvals', '/hrms/exits'], '/hrms/exits');
  const fromApprovals = backTo.startsWith('/approvals');
  const back = () => navigate(backTo);

  if (loading) {
    return (
      <div style={{ padding: token.paddingLG }}>
        <Skeleton active paragraph={{ rows: 10 }} />
      </div>
    );
  }
  if (error?.status === 404) return <NotFound />;
  if (error) {
    return (
      <div style={{ padding: token.paddingLG }}>
        <LoadError title="Could not load the exit" error={error} onRetry={load} />
      </div>
    );
  }
  if (!exit) return <NotFound />;

  const run = async (work, done) => {
    setBusy(true);
    try {
      const updated = await work();
      if (updated && updated.id) setExit(updated);
      setAction(null);
      if (done) successMsg(done);
    } catch (err) {
      errorMsg(err || 'The change was not saved.');
    } finally {
      setBusy(false);
    }
  };

  const open = (kind, item) => {
    form.resetFields();
    if (kind === 'agree' || kind === 'confirm' || kind === 'change') {
      form.setFieldsValue({
        lastWorkingDay: exit.lastWorkingDay ? dayjs(exit.lastWorkingDay) : null,
        requiredNoticeDays: exit.requiredNoticeDays ?? null,
      });
    }
    setAction({ kind, item });
  };

  const submitAction = async () => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    const { kind, item } = action;
    if (kind === 'agree') {
      await run(() => exitService.agree(exit.id, { lastWorkingDay: day(values.lastWorkingDay), note: values.note || null }), 'Agreed');
    } else if (kind === 'confirm') {
      await run(
        () =>
          exitService.confirm(exit.id, {
            lastWorkingDay: day(values.lastWorkingDay),
            requiredNoticeDays: values.requiredNoticeDays ?? null,
            note: values.note || null,
          }),
        'Exit confirmed'
      );
    } else if (kind === 'change') {
      await run(() => exitService.update(exit.id, { lastWorkingDay: day(values.lastWorkingDay) }), 'Last working day changed');
    } else if (kind === 'cancel') {
      await run(() => exitService.cancel(exit.id, values.reason), 'Exit cancelled');
    } else if (kind === 'waive') {
      await run(() => exitService.updateClearance(exit.id, item.id, 'WAIVED', values.reason));
    }
  };

  const markLeft = () =>
    Modal.confirm({
      title: 'Mark as left?',
      content: `${exit.employeeName || 'The employee'} becomes Terminated from ${formatDate(exit.lastWorkingDay)}. This cannot be undone here.`,
      okText: 'Mark as left',
      onOk: () => run(() => exitService.markLeft(exit.id), 'Marked as left'),
    });

  // What this caller may do, as the server works it out with the rule it applies on each action: Agree only for the
  // exit's approver (the reporting manager on the day, or an escalated approver or delegate on the open step).
  const canAgree = exit.canAgree === true;
  const canConfirm = exit.canConfirm === true;
  const canChange = exit.canChange === true;
  const canCancel = exit.canCancel === true;
  const showMarkLeft = canManage && exit.status === 'CONFIRMED';
  const clearanceLive = exit.status === 'CONFIRMED' || exit.status === 'LEFT';

  const timeline = [
    { children: `Recorded ${formatDateTime(exit.createdAt)}` },
    exit.managerDecision && {
      children: `${exit.managerName || 'The manager'} ${exit.managerDecision === 'AGREED' ? 'agreed' : 'does not agree'} on ${formatDateTime(exit.managerDecidedAt)}${exit.managerNote ? `: ${exit.managerNote}` : ''}`,
    },
    exit.confirmedAt && { children: `Confirmed by ${exit.confirmedByName || 'HR'} on ${formatDateTime(exit.confirmedAt)}` },
    exit.leftAt && { children: `Marked as left by ${exit.leftByName || 'HR'} on ${formatDateTime(exit.leftAt)}` },
    exit.withdrawnAt && { children: `Withdrawn on ${formatDateTime(exit.withdrawnAt)}` },
    exit.cancelledAt && {
      children: `Cancelled by ${exit.cancelledByName || 'HR'} on ${formatDateTime(exit.cancelledAt)}: ${exit.cancelReason || ''}`,
    },
  ].filter(Boolean);

  const settlementCard = () => {
    if (!exit.payrollModule) {
      return <Text type="secondary">The company does not use Payroll here.</Text>;
    }
    if (exit.settlement) {
      return (
        <Space direction="vertical">
          <Space>
            <StatusTag status={exit.settlement.status} />
            {exit.settlement.paidOn && <Text>Paid on {formatDate(exit.settlement.paidOn)}</Text>}
          </Space>
          <Text type="secondary">Last working day used: {formatDate(exit.settlement.lastWorkingDay)}</Text>
        </Space>
      );
    }
    if (canStartSettlement && clearanceLive) {
      return (
        <Link to={`/payroll/settlements/new?employeeId=${encodeURIComponent(exit.employeeId)}`}>Start final settlement</Link>
      );
    }
    return <Text type="secondary">Payroll starts the final settlement.</Text>;
  };

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG }}>
      <PageHeader
        title={exit.employeeName || 'Exit'}
        subtitle={[exit.employeeNumber && `Employee No. ${exit.employeeNumber}`, exit.dateOfJoining && `Joined ${formatDate(exit.dateOfJoining)}`]
          .filter(Boolean)
          .join(' · ')}
        onBack={back}
        backLabel={fromApprovals ? 'Approvals' : 'Exits'}
        actions={
          <Space wrap>
            {canAgree && (
              <Button type="primary" onClick={() => open('agree')}>
                Agree
              </Button>
            )}
            {canConfirm && (
              <Button type="primary" onClick={() => open('confirm')}>
                Confirm exit
              </Button>
            )}
            {canChange && <Button onClick={() => open('change')}>Change last day</Button>}
            {showMarkLeft && (
              <Button type="primary" disabled={!exit.canMarkAsLeft} onClick={markLeft}>
                Mark as left
              </Button>
            )}
            {canCancel && (
              <Button danger onClick={() => open('cancel')}>
                Cancel exit
              </Button>
            )}
          </Space>
        }
      />

      {exit.settlementWarning && (
        <Alert type="warning" showIcon message={exit.settlementWarning} style={{ marginBottom: token.margin }} />
      )}
      {showMarkLeft && exit.canMarkAsLeft && (
        <Alert
          type="info"
          showIcon
          message={`Last working day was ${formatDate(exit.lastWorkingDay)}. Mark as left.`}
          style={{ marginBottom: token.margin }}
          data-testid="mark-left-due"
        />
      )}
      {showMarkLeft && !exit.canMarkAsLeft && exit.markAsLeftFrom && (
        <Alert
          type="info"
          showIcon
          message={`Mark as left from ${formatDate(exit.markAsLeftFrom)}.`}
          style={{ marginBottom: token.margin }}
        />
      )}

      <Row gutter={[token.margin, token.margin]}>
        <Col xs={24} lg={14}>
          <Card variant="borderless" title="Exit">
            <Descriptions column={1} size="small">
              <Descriptions.Item label="Stage">
                <Space wrap>
                  <StatusTag status={exit.status} />
                  <Text type="secondary">{nextStepText(exit)}</Text>
                </Space>
              </Descriptions.Item>
              <Descriptions.Item label="Reason">{reasonLabel(exit.reason)}</Descriptions.Item>
              <Descriptions.Item label="Notice date">{formatDate(exit.noticeDate)}</Descriptions.Item>
              <Descriptions.Item label="Last working day asked for">
                {formatDate(exit.requestedLastWorkingDay)}
              </Descriptions.Item>
              <Descriptions.Item label="Last working day">{formatDate(exit.lastWorkingDay)}</Descriptions.Item>
              <Descriptions.Item label="Notice period in days">{orEmpty(exit.requiredNoticeDays)}</Descriptions.Item>
              <Descriptions.Item label="Notice shortfall in days">
                {exit.noticeShortfallDays ? exit.noticeShortfallDays : EMPTY}
              </Descriptions.Item>
              <Descriptions.Item label="Reporting manager">{orEmpty(exit.managerName)}</Descriptions.Item>
              <Descriptions.Item label="Employee note">{orEmpty(exit.employeeNote)}</Descriptions.Item>
              <Descriptions.Item label="HR note">{orEmpty(exit.hrNote)}</Descriptions.Item>
            </Descriptions>
          </Card>
        </Col>
        <Col xs={24} lg={10}>
          <Card variant="borderless" title="Steps">
            <Timeline items={timeline} />
          </Card>
        </Col>

        <Col xs={24} lg={14}>
          <Card
            variant="borderless"
            title={`Clearance${exit.clearanceTotal ? `: ${exit.clearanceTotal - exit.clearancePending} of ${exit.clearanceTotal} done` : ''}`}
            data-testid="exit-clearance"
          >
            {!clearanceLive && (exit.clearance || []).length === 0 ? (
              <Text type="secondary">The clearance list starts when HR confirms the exit.</Text>
            ) : (
              <List
                dataSource={exit.clearance || []}
                locale={{ emptyText: 'Nothing to clear.' }}
                renderItem={(item) => {
                  const mayTick = clearanceLive && (canManage || (canApprove && item.managerMayTick));
                  return (
                    <List.Item
                      actions={
                        mayTick
                          ? item.status === 'PENDING'
                            ? [
                                <Button
                                  key="done"
                                  size="small"
                                  onClick={() => run(() => exitService.updateClearance(exit.id, item.id, 'DONE'))}
                                  disabled={busy}
                                >
                                  Done
                                </Button>,
                                canManage && (
                                  <Button key="waive" size="small" onClick={() => open('waive', item)} disabled={busy}>
                                    Waive
                                  </Button>
                                ),
                              ].filter(Boolean)
                            : canManage
                              ? [
                                  <Button
                                    key="reopen"
                                    size="small"
                                    onClick={() => run(() => exitService.updateClearance(exit.id, item.id, 'PENDING'))}
                                    disabled={busy}
                                  >
                                    Reopen
                                  </Button>,
                                ]
                              : []
                          : []
                      }
                    >
                      <List.Item.Meta
                        title={
                          <Space wrap>
                            <span>{item.title}</span>
                            <StatusTag status={item.status} />
                            {item.managerMayTick && <Tag>Manager may tick</Tag>}
                          </Space>
                        }
                        description={[item.note, item.doneByName && `${item.doneByName}, ${formatDateTime(item.doneAt)}`]
                          .filter(Boolean)
                          .join(' · ')}
                      />
                    </List.Item>
                  );
                }}
              />
            )}
          </Card>
        </Col>
        <Col xs={24} lg={10}>
          <Space direction="vertical" style={{ width: '100%' }} size={token.margin}>
            <Card variant="borderless" title="Final settlement" data-testid="exit-settlement">
              {settlementCard()}
            </Card>
            {canManage && (
              <Card variant="borderless" title="Letters" data-testid="exit-letters">
                <List
                  dataSource={exit.letters || []}
                  renderItem={(letter) => (
                    <List.Item>
                      {letter.available ? (
                        <Link to={`/hrms/exits/${encodeURIComponent(exit.id)}/letters/${letterPath(letter.kind)}`}>
                          Open {LETTER_TITLES[letter.kind]?.toLowerCase() || 'letter'}
                        </Link>
                      ) : (
                        <Space direction="vertical" size={0}>
                          <Text>{LETTER_TITLES[letter.kind] || letter.kind}</Text>
                          <Text type="secondary">{letter.notReadyReason}</Text>
                        </Space>
                      )}
                    </List.Item>
                  )}
                />
              </Card>
            )}
          </Space>
        </Col>
      </Row>

      <Modal
        open={Boolean(action)}
        title={action ? ACTIONS[action.kind].title : ''}
        okText={action ? ACTIONS[action.kind].ok : 'OK'}
        cancelText="Back"
        onOk={submitAction}
        onCancel={() => setAction(null)}
        confirmLoading={busy}
        forceRender
      >
        <Form form={form} layout="vertical">
          {action && ACTIONS[action.kind].fields.includes('lastWorkingDay') && (
            <Form.Item
              name="lastWorkingDay"
              label="Last working day"
              rules={action.kind === 'agree' ? [] : [{ required: true, message: 'Enter the last working day' }]}
            >
              <DatePicker format="DD MMM YYYY" style={{ width: '100%' }} placeholder="Last working day" />
            </Form.Item>
          )}
          {action && ACTIONS[action.kind].fields.includes('requiredNoticeDays') && (
            <Form.Item name="requiredNoticeDays" label="Notice period in days for this exit">
              <InputNumber min={0} max={365} precision={0} style={{ width: '100%' }} />
            </Form.Item>
          )}
          {action && ACTIONS[action.kind].fields.includes('note') && (
            <Form.Item name="note" label="Note" rules={[{ max: 2000, message: 'At most 2,000 characters' }]}>
              <Input.TextArea rows={3} placeholder="Optional" />
            </Form.Item>
          )}
          {action && ACTIONS[action.kind].fields.includes('reason') && (
            <Form.Item
              name="reason"
              label="Reason"
              rules={[
                { required: true, whitespace: true, message: 'Give the reason' },
                { max: 500, message: 'At most 500 characters' },
              ]}
            >
              <Input.TextArea rows={3} />
            </Form.Item>
          )}
        </Form>
      </Modal>
    </div>
  );
}

export default ExitPage;
