import PropTypes from 'prop-types';
import { Link } from 'react-router-dom';
import { Alert, Card, Col, Collapse, Descriptions, Row, Space, Tag, Typography, theme } from 'antd';
import { EMPTY, formatDate, formatMonth, statusLabel } from '@shared/ui/format.js';
import { MoneyText } from '@shared/ui/MoneyText.jsx';
import { isPositive, reasonLabel, recoveryTypeLabel, serviceLength, workingRows } from './settlementLabels.js';

const { Text, Title } = Typography;

const UUID_LIKE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const TAX_FREE_CODES = new Set(['LEAVE_ENCASHMENT', 'GRATUITY']);
const NOTICE_CODES = new Set(['NOTICE_PAY', 'NOTICE_RECOVERY']);

/**
 * A person's name: the display name the server resolved beside the stored account id (`*ByName`),
 * else the stored value when it is itself a name. An account id is never shown in its place.
 */
function personName(value, resolvedName) {
  if (resolvedName && String(resolvedName).trim()) return resolvedName;
  if (!value || UUID_LIKE.test(String(value).trim())) return null;
  return value;
}

/** The notice period the settlement was worked out with, in days. */
function noticePeriodText(settlement) {
  const noticeLine = (settlement.lines || []).find((line) => NOTICE_CODES.has(line.code));
  const days = settlement.requiredNoticeDays ?? noticeLine?.workings?.requiredDays;
  if (days === null || days === undefined) return "The employee's own notice period";
  const text = `${days} ${Number(days) === 1 ? 'day' : 'days'}`;
  return settlement.requiredNoticeDays !== null && settlement.requiredNoticeDays !== undefined
    ? `${text} (set for this settlement)`
    : text;
}

function LastSalary({ settlement, internal }) {
  const ref = settlement.exitMonthSalary;
  const text = settlement.salaryHeld ? 'Held and paid in this settlement' : 'Paid by the monthly pay run';
  if (!ref) return text;
  const month = formatMonth(ref.period);
  return (
    <Space direction="vertical" size={0}>
      <span>{text}</span>
      <Text type="secondary" data-testid="exit-month-salary">
        {month} pay run: {statusLabel(ref.status)}, net pay <MoneyText value={ref.netPay} />
        {internal && ref.payRunId ? (
          <>
            {' '}
            <Link to={`/payroll/runs/${encodeURIComponent(ref.payRunId)}`}>Open pay run</Link>
          </>
        ) : null}
      </Text>
    </Space>
  );
}

LastSalary.propTypes = {
  settlement: PropTypes.object.isRequired,
  internal: PropTypes.bool,
};

/** The facts the settlement was worked out from. */
export function SettlementSummary({ settlement, internal = true }) {
  const employee = settlement.employee || {};
  const items = [
    { key: 'joined', label: 'Joined on', children: formatDate(employee.dateOfJoining) },
    { key: 'last', label: 'Last working day', children: formatDate(settlement.lastWorkingDay) },
    {
      key: 'service',
      label: 'Length of service',
      children: serviceLength(employee.dateOfJoining, settlement.lastWorkingDay),
    },
    { key: 'reason', label: 'Reason', children: reasonLabel(settlement.reason) },
    {
      key: 'notice-given',
      label: 'Notice given on',
      children: settlement.noticeGivenOn ? formatDate(settlement.noticeGivenOn) : 'Not known',
    },
    { key: 'notice-period', label: 'Notice period used', children: noticePeriodText(settlement) },
    {
      key: 'salary',
      label: "Last month's salary",
      children: <LastSalary settlement={settlement} internal={internal} />,
    },
  ];
  // Who did what is the company's own business: never on the leaver's statement.
  if (internal) {
    const startedBy = personName(settlement.createdBy, settlement.createdByName);
    const approvedBy = settlement.approvedAt ? personName(settlement.approvedBy, settlement.approvedByName) : null;
    const cancelledBy = settlement.cancelledAt ? personName(settlement.cancelledBy, settlement.cancelledByName) : null;
    if (startedBy) items.push({ key: 'started-by', label: 'Started by', children: startedBy });
    if (approvedBy) items.push({ key: 'approved-by', label: 'Approved by', children: approvedBy });
    if (cancelledBy) items.push({ key: 'cancelled-by', label: 'Cancelled by', children: cancelledBy });
  }
  return (
    <Card variant="borderless" size="small" data-testid="settlement-summary">
      <Descriptions size="small" column={{ xs: 1, sm: 2, md: 3 }} items={items} />
    </Card>
  );
}

SettlementSummary.propTypes = {
  settlement: PropTypes.object.isRequired,
  internal: PropTypes.bool,
};

function Workings({ workings }) {
  const { token } = theme.useToken();
  const rows = workingRows(workings);
  if (rows.length === 0) return null;
  return (
    <Collapse
      ghost
      size="small"
      className="no-print"
      items={[
        {
          key: 'workings',
          label: <Text type="secondary">How this was worked out</Text>,
          children: (
            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'minmax(140px, 1fr) minmax(140px, 2fr)',
                columnGap: token.marginSM,
                rowGap: token.marginXXS,
                fontSize: token.fontSizeSM,
              }}
            >
              {rows.map((row) => [
                <Text type="secondary" key={`${row.key}-label`}>
                  {row.label}
                </Text>,
                <span key={`${row.key}-value`}>{row.value}</span>,
              ])}
            </div>
          ),
        },
      ]}
    />
  );
}

Workings.propTypes = {
  workings: PropTypes.oneOfType([PropTypes.object, PropTypes.array]),
};

function SettlementLine({ line, internal, actions }) {
  const { token } = theme.useToken();
  const off = line.included === false;
  const changedBy = internal ? personName(line.changedBy, line.changedByName) : null;
  const muted = off ? { color: token.colorTextDisabled } : null;

  return (
    <div
      data-testid={line.id ? `settlement-line-${line.id}` : undefined}
      style={{ padding: `${token.paddingXS}px 0`, borderBottom: `1px solid ${token.colorBorderSecondary}` }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', gap: token.marginSM, flexWrap: 'wrap' }}>
        <div style={{ minWidth: 0, flex: '1 1 220px' }}>
          <Space size={token.marginXXS} wrap>
            <Text strong style={muted || undefined}>
              {line.label || EMPTY}
            </Text>
            {line.origin === 'MANUAL' && <Tag>Added by HR</Tag>}
            {line.deductionType && <Tag>{recoveryTypeLabel(line.deductionType)}</Tag>}
            {off && <Tag color="default">Not included</Tag>}
          </Space>
          {TAX_FREE_CODES.has(line.code) && isPositive(line.taxExemptAmount) && !off && (
            <div>
              <Text type="secondary" style={{ fontSize: token.fontSizeSM }}>
                <MoneyText value={line.taxExemptAmount} /> tax-free
              </Text>
            </div>
          )}
          {line.amountChanged && !off && (
            <div style={{ fontSize: token.fontSizeSM }}>
              <Text type="secondary">
                Worked out as{' '}
                <span style={{ textDecoration: 'line-through' }}>
                  <MoneyText value={line.draftedAmount} />
                </span>
                {line.changeReason ? `. Changed: ${line.changeReason}` : '. Changed'}
                {changedBy ? ` (by ${changedBy})` : ''}
              </Text>
            </div>
          )}
          {off && (
            <div style={{ fontSize: token.fontSizeSM }}>
              <Text type="secondary">
                {line.changeReason ? `Reason: ${line.changeReason}` : 'No reason given'}
                {changedBy ? ` (by ${changedBy})` : ''}
              </Text>
            </div>
          )}
          {!off && !line.amountChanged && line.origin === 'MANUAL' && line.changeReason && (
            <div style={{ fontSize: token.fontSizeSM }}>
              <Text type="secondary">Reason: {line.changeReason}</Text>
            </div>
          )}
        </div>
        <Space size={token.marginSM} align="start">
          <MoneyText
            value={line.amount}
            style={{
              fontWeight: 600,
              ...(off ? { color: token.colorTextDisabled, textDecoration: 'line-through' } : {}),
            }}
          />
          {actions ? <span className="no-print">{actions}</span> : null}
        </Space>
      </div>
      <Workings workings={line.workings} />
    </div>
  );
}

SettlementLine.propTypes = {
  line: PropTypes.object.isRequired,
  internal: PropTypes.bool,
  actions: PropTypes.node,
};

function LineCard({ title, emptyText, lines, internal, lineActions, extra }) {
  return (
    <Card variant="borderless" size="small" title={title} extra={extra ? <span className="no-print">{extra}</span> : null}>
      {lines.length === 0 ? (
        <Text type="secondary">{emptyText}</Text>
      ) : (
        lines.map((line, index) => (
          <SettlementLine
            key={line.id || `${line.code}-${index}`}
            line={line}
            internal={internal}
            actions={lineActions ? lineActions(line) : null}
          />
        ))
      )}
    </Card>
  );
}

LineCard.propTypes = {
  title: PropTypes.string.isRequired,
  emptyText: PropTypes.string.isRequired,
  lines: PropTypes.array.isRequired,
  internal: PropTypes.bool,
  lineActions: PropTypes.func,
  extra: PropTypes.node,
};

/** Total earnings, total deductions, and what is paid - or what the employee still owes. */
export function SettlementTotals({ totals }) {
  const { token } = theme.useToken();
  const t = totals || {};
  const toRecover = isPositive(t.recoverableFromEmployee);
  const row = { display: 'flex', justifyContent: 'space-between', gap: token.marginSM, padding: `${token.paddingXXS}px 0` };

  return (
    <Card variant="borderless" size="small" data-testid="settlement-totals">
      <div style={row}>
        <Text>Total earnings</Text>
        <MoneyText value={t.totalEarnings} />
      </div>
      <div style={row}>
        <Text>Total deductions</Text>
        <MoneyText value={t.totalDeductions} />
      </div>
      {toRecover ? (
        <>
          <div style={row}>
            <Text>Net payable</Text>
            <MoneyText value={0} />
          </div>
          <div
            style={{ ...row, borderTop: `1px solid ${token.colorBorderSecondary}`, color: token.colorWarning }}
            data-testid="amount-to-recover"
          >
            <Text strong style={{ color: token.colorWarning }}>
              Amount to recover from employee
            </Text>
            <MoneyText value={t.recoverableFromEmployee} style={{ fontWeight: 700, color: token.colorWarning }} />
          </div>
        </>
      ) : (
        <div style={{ ...row, borderTop: `1px solid ${token.colorBorderSecondary}` }} data-testid="net-payable">
          <Text strong>Net payable</Text>
          <MoneyText value={t.netPayable} style={{ fontWeight: 700 }} />
        </div>
      )}
    </Card>
  );
}

SettlementTotals.propTypes = {
  totals: PropTypes.object,
};

/**
 * The settlement statement (W-90 §10): the company's name (on screen and in print), the facts, the server's notes, earnings and deductions line
 * by line with their workings, and the totals. The one layout for the officer's screen, the preview,
 * the leaver's own page and the printed statement.
 *
 * `internal` shows what only the company sees (who changed a line, the link to the monthly pay run).
 * `lineActions(line)` and `earningsExtra` / `deductionsExtra` let the officer's screen add its edit
 * buttons; none of them prints.
 */
export function SettlementStatement({
  settlement,
  internal = true,
  showHeader = false,
  lineActions,
  earningsExtra,
  deductionsExtra,
}) {
  const { token } = theme.useToken();
  if (!settlement) return null;
  const lines = Array.isArray(settlement.lines) ? settlement.lines : [];
  const earnings = lines.filter((line) => line.kind === 'EARNING');
  const deductions = lines.filter((line) => line.kind === 'DEDUCTION');
  const notes = (Array.isArray(settlement.notes) ? settlement.notes : []).filter(Boolean);
  const employee = settlement.employee || {};
  const companyName = settlement.company?.name ? String(settlement.company.name).trim() : '';

  return (
    <div className="settlement-statement" data-testid="settlement-statement">
      {companyName && (
        <Title level={5} style={{ margin: 0, marginBottom: token.marginXXS }} data-testid="statement-company">
          {companyName}
        </Title>
      )}
      <div className={showHeader ? undefined : 'print-only'} style={{ marginBottom: token.marginSM }}>
        <Title level={4} style={{ margin: 0 }}>
          Final settlement statement
        </Title>
        <Text type="secondary">{[employee.name, employee.number].filter(Boolean).join(' · ') || EMPTY}</Text>
      </div>

      <Space direction="vertical" size={token.marginSM} style={{ width: '100%' }}>
        <SettlementSummary settlement={settlement} internal={internal} />

        {notes.map((note, index) => (
          <Alert key={`note-${index}`} type="info" showIcon message={note} />
        ))}
        {settlement.taxNote && <Alert type="info" showIcon message={settlement.taxNote} data-testid="tax-note" />}

        <Row gutter={[token.marginSM, token.marginSM]}>
          <Col xs={24} lg={12}>
            <LineCard
              title="Earnings"
              emptyText="No earnings in this settlement."
              lines={earnings}
              internal={internal}
              lineActions={lineActions}
              extra={earningsExtra}
            />
          </Col>
          <Col xs={24} lg={12}>
            <LineCard
              title="Deductions"
              emptyText="No deductions in this settlement."
              lines={deductions}
              internal={internal}
              lineActions={lineActions}
              extra={deductionsExtra}
            />
          </Col>
        </Row>

        <SettlementTotals totals={settlement.totals} />
      </Space>
    </div>
  );
}

SettlementStatement.propTypes = {
  settlement: PropTypes.object,
  internal: PropTypes.bool,
  showHeader: PropTypes.bool,
  lineActions: PropTypes.func,
  earningsExtra: PropTypes.node,
  deductionsExtra: PropTypes.node,
};

/** Print rules for a page that shows a statement: only the statement prints, with its own heading. */
export const STATEMENT_PRINT_CSS = `
  .print-only { display: none; }
  @media print {
    .no-print { display: none !important; }
    .print-only { display: block !important; }
    .settlement-statement .ant-card { box-shadow: none !important; }
  }
`;
