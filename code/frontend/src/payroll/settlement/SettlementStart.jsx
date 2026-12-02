import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import dayjs from 'dayjs';
import { Alert, Button, Card, Form, Space, Typography, message, theme } from 'antd';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { readError } from '../tax/apiError.js';
import { settlementService } from './settlementService.js';
import { headerBody } from './settlementLabels.js';
import { DETAIL_FIELD_LABELS, SettlementFields, applyFieldErrors } from './SettlementFields.jsx';
import { SettlementStatement } from './SettlementStatement.jsx';

const { Title, Text } = Typography;

/** The start form's fields the confirmed exit can fill, with how each is read from the exit (W-103.4). */
const EXIT_FIELDS = [
  ['lastWorkingDay', (exit) => (exit.lastWorkingDay ? dayjs(exit.lastWorkingDay) : null)],
  ['noticeGivenOn', (exit) => (exit.noticeDate ? dayjs(exit.noticeDate) : null)],
  ['reason', (exit) => exit.reason || null],
  ['requiredNoticeDays', (exit) => (exit.requiredNoticeDays ?? null)],
];

const isEmpty = (value) => value === undefined || value === null || value === '';

/** Whether a field still holds the value the exit put there (dates compared by day). */
const sameValue = (a, b) => (dayjs.isDayjs(a) && dayjs.isDayjs(b) ? a.isSame(b, 'day') : a === b);

/**
 * Start a settlement (W-90 §3). "Preview" shows what the server would draft without saving
 * anything; "Start settlement" saves the draft and opens it. W-103.4: when the employee is picked,
 * or arrives with `?employeeId=`, the empty fields are filled from the exit HR confirmed; choosing
 * another employee clears what the first exit filled and fills from the new one.
 */
export function SettlementStart() {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canManage = useCan('payroll.settlement.manage');
  const [form] = Form.useForm();

  const [busy, setBusy] = useState(null);
  const [error, setError] = useState(null);
  const [preview, setPreview] = useState(null);
  const [exitNote, setExitNote] = useState(null);
  const [searchParams] = useSearchParams();
  const initialEmployee = searchParams.get('employeeId') || undefined;
  const asked = useRef(null);
  // The fields the last exit filled, with the value it put in each. A field the user changed since
  // no longer matches and is left alone.
  const fromExit = useRef({});

  const fillFromExit = useCallback(
    async (employeeId) => {
      asked.current = employeeId;
      setExitNote(null);
      // A different employee: take back what the previous employee's exit filled, never what the
      // user typed, so the new employee's exit (or the user) fills those fields afresh.
      const cleared = {};
      Object.entries(fromExit.current).forEach(([name, value]) => {
        if (sameValue(form.getFieldValue(name), value)) cleared[name] = undefined;
      });
      fromExit.current = {};
      if (Object.keys(cleared).length > 0) form.setFieldsValue(cleared);
      if (!employeeId) return;
      let exit = null;
      try {
        exit = await settlementService.exitFacts(employeeId);
      } catch {
        // No exit facts is not an error: the form is filled by hand as before.
        return;
      }
      if (!exit || asked.current !== employeeId) return;
      const filled = {};
      EXIT_FIELDS.forEach(([name, read]) => {
        const value = read(exit);
        if (!isEmpty(value) && isEmpty(form.getFieldValue(name))) filled[name] = value;
      });
      if (Object.keys(filled).length > 0) form.setFieldsValue(filled);
      fromExit.current = filled;
      setExitNote({ filled: Object.keys(filled).length > 0, clearancePending: exit.clearancePending || 0 });
    },
    [form]
  );

  useEffect(() => {
    if (canManage && initialEmployee) fillFromExit(initialEmployee);
  }, [canManage, initialEmployee, fillFromExit]);

  if (!canManage) {
    return (
      <div style={{ padding: token.paddingLG }}>
        <Alert type="warning" showIcon message="You do not have permission to start a settlement." />
      </div>
    );
  }

  const submit = async (kind) => {
    let values;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    setBusy(kind);
    setError(null);
    try {
      const body = headerBody(values);
      if (kind === 'preview') {
        setPreview(await settlementService.preview(body));
      } else {
        const created = await settlementService.start(body);
        message.success('Settlement started');
        navigate(`/payroll/settlements/${encodeURIComponent(created.id)}`);
      }
    } catch (err) {
      const failure = readError(err, 'The settlement could not be worked out');
      const other = applyFieldErrors(form, failure.fieldErrors, DETAIL_FIELD_LABELS);
      const named = Object.keys(failure.fieldErrors || {}).length > 0;
      if (!named) {
        setError(failure.message);
      } else if (other.length > 0) {
        setError(other.join('; '));
      }
      if (kind === 'preview') setPreview(null);
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG, maxWidth: 1200, margin: '0 auto' }}>
      <PageHeader
        title="Start settlement"
        subtitle="Work out a leaving employee's final pay. Nothing is paid until the settlement is approved."
        onBack={() => navigate('/payroll/settlements')}
        backLabel="Final settlements"
      />

      <Card variant="borderless" style={{ maxWidth: 640, marginBottom: token.margin }}>
        {error && (
          <Alert
            type="error"
            showIcon
            message={error}
            style={{ marginBottom: token.margin }}
            data-testid="settlement-start-error"
          />
        )}
        <Form
          form={form}
          layout="vertical"
          initialValues={{ salaryHeld: false, employeeId: initialEmployee }}
          onValuesChange={(changed) => {
            setPreview(null);
            if ('employeeId' in changed) fillFromExit(changed.employeeId);
          }}
        >
          {exitNote?.filled && (
            <Alert
              type="info"
              showIcon
              message="Filled from the exit"
              description="The empty fields were filled from the exit HR confirmed. Change any of them if needed."
              style={{ marginBottom: token.margin }}
              data-testid="settlement-exit-filled"
            />
          )}
          {exitNote?.clearancePending > 0 && (
            <Alert
              type="warning"
              showIcon
              message={`Clearance pending: ${exitNote.clearancePending} ${exitNote.clearancePending === 1 ? 'item' : 'items'}`}
              style={{ marginBottom: token.margin }}
              data-testid="settlement-clearance-pending"
            />
          )}
          <SettlementFields />
          <Space wrap>
            <Button onClick={() => submit('preview')} loading={busy === 'preview'} disabled={busy !== null}>
              Preview
            </Button>
            <Button
              type="primary"
              onClick={() => submit('start')}
              loading={busy === 'start'}
              disabled={busy !== null}
            >
              Start settlement
            </Button>
            <Button onClick={() => navigate('/payroll/settlements')} disabled={busy !== null}>
              Cancel
            </Button>
          </Space>
        </Form>
      </Card>

      {preview && (
        <div data-testid="settlement-preview">
          <Title level={5} style={{ marginBottom: token.marginXXS }}>
            Preview
          </Title>
          <Text type="secondary" style={{ display: 'block', marginBottom: token.marginSM }}>
            Nothing is saved yet. You can change any line after you start the settlement.
          </Text>
          <SettlementStatement settlement={preview} />
        </div>
      )}
    </div>
  );
}

export default SettlementStart;
