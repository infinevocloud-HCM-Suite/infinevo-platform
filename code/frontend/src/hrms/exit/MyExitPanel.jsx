import { useCallback, useEffect, useState } from 'react';
import dayjs from 'dayjs';
import {
  Alert,
  Button,
  Card,
  DatePicker,
  Descriptions,
  Empty,
  Form,
  Input,
  List,
  Modal,
  Skeleton,
  Space,
  Typography,
  theme,
} from 'antd';
import { useCan } from '@shell/screens';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { formatDate } from '@shared/ui/format.js';
import { errorMsg, successMsg } from '@shared/ui/msgHelper.js';
import { exitService } from './exitService.js';
import { LETTER_TITLES, letterPath, nextStepText, reasonLabel } from './exitLabels.js';
import { ExitLetterLoader } from './ExitLetter.jsx';

const { Paragraph, Text } = Typography;

/**
 * The employee's own Resignation tab on /me (W-103 §11): with no exit, the suggested last day and "Submit
 * resignation", which asks again before it sends; with one, its stage, last day and pending clearance, "Withdraw
 * resignation" while allowed, and the letters once ready.
 */
export function MyExitPanel() {
  const { token } = theme.useToken();
  const canRead = useCan('hrms.exit.read_own');
  const canSubmit = useCan('hrms.exit.submit_own');
  const [form] = Form.useForm();

  const [mine, setMine] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [letter, setLetter] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setMine(await exitService.mine());
    } catch (err) {
      setMine(null);
      setError(err || {});
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (canRead) load();
  }, [canRead, load]);

  const loadLetter = useCallback(() => exitService.ownLetter(letterPath(letter)), [letter]);

  if (!canRead) return null;
  if (loading) return <Skeleton active paragraph={{ rows: 5 }} />;
  if (error) return <LoadError title="Could not load your resignation" error={error} onRetry={load} />;

  const exit = mine?.exit;

  const resign = async () => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    Modal.confirm({
      title: 'Submit your resignation?',
      content: `Your last working day will be ${values.lastWorkingDay.format('D MMM YYYY')}. Your manager and HR are told. You can withdraw it until HR confirms it.`,
      okText: 'Yes, submit resignation',
      cancelText: 'Back',
      onOk: async () => {
        setBusy(true);
        try {
          await exitService.resign({
            lastWorkingDay: values.lastWorkingDay.format('YYYY-MM-DD'),
            note: values.note?.trim() || null,
          });
          successMsg('Resignation submitted');
          await load();
        } catch (err) {
          errorMsg(err);
        } finally {
          setBusy(false);
        }
      },
    });
  };

  const withdraw = () =>
    Modal.confirm({
      title: 'Withdraw your resignation?',
      okText: 'Yes, withdraw',
      cancelText: 'Back',
      onOk: async () => {
        setBusy(true);
        try {
          await exitService.withdraw();
          successMsg('Resignation withdrawn');
          await load();
        } catch (err) {
          errorMsg(err);
        } finally {
          setBusy(false);
        }
      },
    });

  if (letter) {
    return (
      <div data-testid="my-exit-letter">
        <Button className="no-print" onClick={() => setLetter(null)} style={{ marginBottom: token.margin }}>
          Back to my resignation
        </Button>
        <ExitLetterLoader load={loadLetter} />
      </div>
    );
  }

  if (!exit) {
    if (!mine?.canResign || !canSubmit) {
      return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="You have no resignation in progress." />;
    }
    return (
      <Card variant="borderless" title="Resign" data-testid="my-exit-resign" style={{ maxWidth: 640 }}>
        <Paragraph type="secondary">
          {mine.noticePeriodDays
            ? `Your notice period is ${mine.noticePeriodDays} days, so the suggested last working day is ${formatDate(mine.suggestedLastWorkingDay)}.`
            : 'Pick your last working day.'}{' '}
          Your reporting manager agrees the date, then HR confirms it.
        </Paragraph>
        <Form
          form={form}
          layout="vertical"
          initialValues={{
            lastWorkingDay: mine.suggestedLastWorkingDay ? dayjs(mine.suggestedLastWorkingDay) : null,
          }}
        >
          <Form.Item
            name="lastWorkingDay"
            label="Last working day"
            rules={[{ required: true, message: 'Pick your last working day' }]}
          >
            <DatePicker
              format="DD MMM YYYY"
              style={{ width: '100%' }}
              placeholder="Last working day"
              disabledDate={(d) => d && d.isBefore(dayjs().startOf('day'))}
            />
          </Form.Item>
          <Form.Item name="note" label="Note" rules={[{ max: 2000, message: 'At most 2,000 characters' }]}>
            <Input.TextArea rows={3} placeholder="Optional" />
          </Form.Item>
          <Button type="primary" danger onClick={resign} loading={busy}>
            Submit resignation
          </Button>
        </Form>
      </Card>
    );
  }

  const pending = (exit.clearance || []).filter((c) => c.status === 'PENDING');

  return (
    <Space direction="vertical" size={token.margin} style={{ width: '100%' }} data-testid="my-exit">
      <Card variant="borderless" title="My resignation">
        <Descriptions column={1} size="small">
          <Descriptions.Item label="Stage">
            <Space wrap>
              <StatusTag status={exit.status} />
              <Text type="secondary">{nextStepText(exit, true)}</Text>
            </Space>
          </Descriptions.Item>
          <Descriptions.Item label="Reason">{reasonLabel(exit.reason)}</Descriptions.Item>
          <Descriptions.Item label="Last working day">{formatDate(exit.lastWorkingDay)}</Descriptions.Item>
          {exit.managerName && <Descriptions.Item label="Reporting manager">{exit.managerName}</Descriptions.Item>}
        </Descriptions>
        {exit.canWithdraw && canSubmit && (
          <Button danger onClick={withdraw} loading={busy} style={{ marginTop: token.margin }}>
            Withdraw resignation
          </Button>
        )}
      </Card>
      {pending.length > 0 && (
        <Alert
          type="info"
          showIcon
          message={`Clearance pending: ${pending.length} ${pending.length === 1 ? 'item' : 'items'}`}
          description={pending.map((c) => c.title).join(', ')}
        />
      )}
      <Card variant="borderless" title="Letters">
        <List
          dataSource={exit.letters || []}
          renderItem={(l) => (
            <List.Item>
              {l.available ? (
                <Button type="link" onClick={() => setLetter(l.kind)}>
                  Open {LETTER_TITLES[l.kind]?.toLowerCase() || 'letter'}
                </Button>
              ) : (
                <Space direction="vertical" size={0}>
                  <Text>{LETTER_TITLES[l.kind] || l.kind}</Text>
                  <Text type="secondary">{l.notReadyReason}</Text>
                </Space>
              )}
            </List.Item>
          )}
        />
      </Card>
    </Space>
  );
}

export default MyExitPanel;
