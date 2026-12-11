import { useCallback, useEffect, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { Alert, Button, Card, Popconfirm, Skeleton, Space, Tooltip, Typography, message, theme } from 'antd';
import {
  CalculatorOutlined,
  CheckOutlined,
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  PrinterOutlined,
  StopOutlined,
} from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { StatusTag } from '@shared/ui/StatusTag.jsx';
import { LoadError } from '@shared/ui/LoadError.jsx';
import { formatDate } from '@shared/ui/format.js';
import { readError } from '../tax/apiError.js';
import { settlementService } from './settlementService.js';
import { employeeTitle, unpaidSalaryWarning } from './settlementLabels.js';
import { STATEMENT_PRINT_CSS, SettlementStatement } from './SettlementStatement.jsx';
import { CancelModal, DetailsModal, LineAddModal, LineEditModal } from './SettlementModals.jsx';
import { resolveBackTarget } from '@shared/ui/listView.js';

const { Text } = Typography;

const RECALCULATE_HELP = 'Works the lines out again from current leave, salary and tax. Your changes are kept.';
const PAY_RUN_NEXT_STEP =
  'Lock, compute, approve and pay this run like any other pay run. To take the settlement back, cancel that pay run.';

/**
 * One settlement (W-90 §10): the statement, and in DRAFT the officer's choices on every line.
 * Every change answers the whole settlement again, and the screen shows that answer; a `409`
 * shows the server's message and reads the settlement again.
 */
export function SettlementPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const location = useLocation();
  const backTo = resolveBackTarget(location.state?.from, ['/payroll/settlements'], '/payroll/settlements');
  const { token } = theme.useToken();
  const canManage = useCan('payroll.settlement.manage');
  const canApprove = useCan('payroll.settlement.approve');

  const [settlement, setSettlement] = useState(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [saving, setSaving] = useState(false);
  const [conflict, setConflict] = useState(null);
  const [editLine, setEditLine] = useState(null);
  const [addKind, setAddKind] = useState(null);
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [cancelOpen, setCancelOpen] = useState(false);

  const load = useCallback(
    async (quiet = false) => {
      if (!quiet) {
        setLoading(true);
        setLoadError(null);
      }
      try {
        setSettlement(await settlementService.get(id));
      } catch (err) {
        if (!quiet) {
          setSettlement(null);
          setLoadError(readError(err, 'Could not load the settlement'));
        }
      } finally {
        if (!quiet) setLoading(false);
      }
    },
    [id]
  );

  useEffect(() => {
    load();
  }, [load]);

  /** Runs one change. Answers `{ ok }`, `{ conflict }`, `{ fieldErrors, message }` or `{ message }`. */
  const mutate = async (call, done) => {
    setSaving(true);
    setConflict(null);
    try {
      const next = await call();
      if (next && next.id) setSettlement(next);
      message.success(done);
      return { ok: true };
    } catch (err) {
      const failure = readError(err, 'The change could not be saved');
      if (failure.status === 409) {
        setConflict(failure.message);
        await load(true);
        return { conflict: true };
      }
      if (Object.keys(failure.fieldErrors || {}).length > 0) {
        return { fieldErrors: failure.fieldErrors, message: failure.message };
      }
      return { message: failure.message };
    } finally {
      setSaving(false);
    }
  };

  /** A change made straight from a button: a failure has no form to land on, so it is a message. */
  const act = async (call, done) => {
    const result = await mutate(call, done);
    if (!result.ok && !result.conflict) {
      message.error(result.message || 'The change could not be saved');
    }
    return result;
  };

  const back = () => navigate(backTo);

  if (loading) {
    return (
      <div style={{ padding: token.paddingLG }} data-testid="settlement-loading">
        <Skeleton active paragraph={{ rows: 8 }} />
      </div>
    );
  }

  if (loadError || !settlement) {
    return (
      <div className="saas-page-container" style={{ padding: token.paddingLG, maxWidth: 1200, margin: '0 auto' }}>
        <PageHeader title="Final settlement" onBack={back} backLabel="Final settlements" />
        <LoadError title="Could not load the settlement" error={loadError} onRetry={() => load()} />
      </div>
    );
  }

  const status = settlement.status;
  const isDraft = status === 'DRAFT';
  const editable = isDraft && canManage;
  const hasPayRun = (status === 'APPROVED' || status === 'PAID') && settlement.payRunId;

  const lineActions = editable
    ? (line) => (
        <Space size={0}>
          <Button
            type="link"
            size="small"
            icon={<EditOutlined />}
            disabled={saving}
            aria-label={`Edit ${line.label}`}
            onClick={() => setEditLine(line)}
          >
            Edit
          </Button>
          {line.origin === 'MANUAL' && (
            <Popconfirm
              title="Delete this line?"
              description="The line is removed from the settlement."
              okText="Delete"
              cancelText="Keep"
              okButtonProps={{ danger: true }}
              disabled={saving}
              onConfirm={() => act(() => settlementService.deleteLine(id, line.id), 'Line deleted')}
            >
              <Button
                type="link"
                size="small"
                danger
                icon={<DeleteOutlined />}
                disabled={saving}
                aria-label={`Delete ${line.label}`}
              >
                Delete
              </Button>
            </Popconfirm>
          )}
        </Space>
      )
    : undefined;

  const addButton = (kind, text) =>
    editable ? (
      <Button size="small" icon={<PlusOutlined />} disabled={saving} onClick={() => setAddKind(kind)}>
        {text}
      </Button>
    ) : null;

  return (
    <div
      className="saas-page-container"
      style={{ padding: token.paddingLG, maxWidth: 1200, margin: '0 auto' }}
      data-testid="settlement-page"
    >
      <style>{STATEMENT_PRINT_CSS}</style>

      <div className="no-print">
        <PageHeader
          title={settlement.employee?.name || 'Final settlement'}
          subtitle={
            <Space size={token.marginXS} wrap>
              <Text type="secondary">{employeeTitle(settlement.employee)}</Text>
              <StatusTag status={status} />
            </Space>
          }
          onBack={back}
          backLabel="Final settlements"
          actions={
            <Space wrap>
              <Button icon={<PrinterOutlined />} onClick={() => window.print()} data-testid="print-statement-btn">
                Print statement
              </Button>
              {editable && (
                <>
                  <Button icon={<EditOutlined />} disabled={saving} onClick={() => setDetailsOpen(true)}>
                    Edit details
                  </Button>
                  <Tooltip title={RECALCULATE_HELP}>
                    <Button
                      icon={<CalculatorOutlined />}
                      disabled={saving}
                      onClick={() => act(() => settlementService.recalculate(id), 'Settlement worked out again')}
                    >
                      Recalculate
                    </Button>
                  </Tooltip>
                  <Button danger icon={<StopOutlined />} disabled={saving} onClick={() => setCancelOpen(true)}>
                    Cancel settlement
                  </Button>
                </>
              )}
              {isDraft && canApprove && (
                <Popconfirm
                  title="Approve this settlement?"
                  description="A pay run will be created for this settlement. The lines can no longer be changed here."
                  okText="Approve"
                  cancelText="Not now"
                  disabled={saving}
                  onConfirm={() => act(() => settlementService.approve(id), 'Settlement approved')}
                >
                  <Button type="primary" icon={<CheckOutlined />} disabled={saving} loading={saving}>
                    Approve
                  </Button>
                </Popconfirm>
              )}
            </Space>
          }
        />

        {conflict && (
          <Alert
            type="warning"
            showIcon
            closable
            onClose={() => setConflict(null)}
            message={conflict}
            description="The settlement below is the latest from the server."
            style={{ marginBottom: token.margin }}
            data-testid="settlement-conflict"
          />
        )}

        {hasPayRun && (
          <Card variant="borderless" size="small" title="Pay run" style={{ marginBottom: token.margin }} data-testid="pay-run-panel">
            <Space direction="vertical" size={token.marginXXS}>
              <Link to={`/payroll/runs/${encodeURIComponent(settlement.payRunId)}`}>Open pay run</Link>
              {status === 'PAID' ? (
                <Text>Paid on {formatDate(settlement.paidAt)}.</Text>
              ) : (
                <Text type="secondary">{PAY_RUN_NEXT_STEP}</Text>
              )}
            </Space>
          </Card>
        )}

        {status === 'CANCELLED' && (
          <Alert
            type="info"
            showIcon
            message={`Cancelled on ${formatDate(settlement.cancelledAt)}`}
            description={settlement.cancelReason ? `Reason: ${settlement.cancelReason}` : null}
            style={{ marginBottom: token.margin }}
          />
        )}

        {settlement.unpaidSalaryMonth && (
          <Alert
            type="warning"
            showIcon
            message={unpaidSalaryWarning(settlement.unpaidSalaryMonth)}
            style={{ marginBottom: token.margin }}
            data-testid="unpaid-salary-warning"
          />
        )}
      </div>

      <SettlementStatement
        settlement={settlement}
        lineActions={lineActions}
        earningsExtra={addButton('EARNING', 'Add earning')}
        deductionsExtra={addButton('DEDUCTION', 'Add recovery')}
      />

      {editLine && (
        <LineEditModal
          line={editLine}
          saving={saving}
          onSubmit={(body) => mutate(() => settlementService.updateLine(id, editLine.id, body), 'Line saved')}
          onClose={() => setEditLine(null)}
        />
      )}
      {addKind && (
        <LineAddModal
          kind={addKind}
          saving={saving}
          onSubmit={(body) => mutate(() => settlementService.addLine(id, body), 'Line added')}
          onClose={() => setAddKind(null)}
        />
      )}
      {detailsOpen && (
        <DetailsModal
          settlement={settlement}
          saving={saving}
          onSubmit={(body) => mutate(() => settlementService.updateHeader(id, body), 'Details saved')}
          onClose={() => setDetailsOpen(false)}
        />
      )}
      {cancelOpen && (
        <CancelModal
          salaryHeld={Boolean(settlement.salaryHeld)}
          saving={saving}
          onSubmit={(reason) => mutate(() => settlementService.cancel(id, reason), 'Settlement cancelled')}
          onClose={() => setCancelOpen(false)}
        />
      )}
    </div>
  );
}

export default SettlementPage;
