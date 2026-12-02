import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Alert, Button, Card, Form, Space, Typography, message, theme } from 'antd';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { readError } from '../tax/apiError.js';
import { settlementService } from './settlementService.js';
import { headerBody } from './settlementLabels.js';
import { DETAIL_FIELD_LABELS, SettlementFields, applyFieldErrors } from './SettlementFields.jsx';
import { SettlementStatement } from './SettlementStatement.jsx';

const { Title, Text } = Typography;

/**
 * Start a settlement (W-90 §3). "Preview" shows what the server would draft without saving
 * anything; "Start settlement" saves the draft and opens it.
 */
export function SettlementStart() {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canManage = useCan('payroll.settlement.manage');
  const [form] = Form.useForm();

  const [busy, setBusy] = useState(null);
  const [error, setError] = useState(null);
  const [preview, setPreview] = useState(null);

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
          initialValues={{ salaryHeld: false }}
          onValuesChange={() => setPreview(null)}
        >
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
