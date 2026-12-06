import PropTypes from 'prop-types';
import { Alert, Descriptions, Space, Table, Tag, Typography } from 'antd';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';
import { positive, reasonText, shortPercent, thresholdText } from './payeeBillLabels.js';

const { Text } = Typography;

const crossed = (yes) => (yes ? 'crossed' : 'not crossed');

/** "Catch-up for the bill of 10 May 2026 (INV-7)". */
function catchUpLabel(row) {
  const date = row.taxed_bill_credit_date ?? row.deduction_date;
  const invoice = row.taxed_bill_invoice_number ?? row.invoice_number;
  return `Catch-up for the bill of ${formatDate(date)}${invoice ? ` (${invoice})` : ''}`;
}

/** One TDS piece: "₹ 15,000.00 at 10% — Company rate: ₹ 1,500.00". */
function TdsRowLine({ row, testId }) {
  return (
    <div data-testid={testId}>
      {row.catch_up && <Text strong>{catchUpLabel(row)}: </Text>}
      <Text>
        {formatMoney(row.amount)} at {shortPercent(row.rate_percent)}
      </Text>
      <Text type="secondary"> — </Text>
      <Text data-testid="tds-reason">{reasonText(row)}</Text>
      <Text>: {formatMoney(row.tds_amount)}</Text>
    </div>
  );
}

TdsRowLine.propTypes = { row: PropTypes.object.isRequired, testId: PropTypes.string };

/**
 * The live TDS of a draft (W-125.7 §5): the rate and why, the threshold position, the certificate, catch-up lines of
 * earlier bills, recovery and the net payable. `preview` is `PayeeBillPreview`.
 */
export function TdsPreview({ preview }) {
  if (!preview) return null;
  const rows = Array.isArray(preview.rows) ? preview.rows : [];
  const own = rows.filter((r) => !r.catch_up);
  const catchUp = rows.filter((r) => r.catch_up);
  const threshold = thresholdText(preview);
  const cert = preview.certificate;
  const warnings = Array.isArray(preview.warnings) ? preview.warnings : [];

  const items = [
    { key: 'base', label: 'TDS base', children: <Text data-testid="tds-base">{formatMoney(preview.base)}</Text> },
    {
      key: 'rate',
      label: 'Rate and why',
      children: (
        <Space direction="vertical" size={2}>
          {own.map((r, i) => (
            <TdsRowLine key={`own-${i}`} row={r} testId="tds-own-line" />
          ))}
        </Space>
      ),
    },
  ];
  if (threshold) {
    items.push({
      key: 'threshold',
      label: 'Threshold',
      children: (
        <Space direction="vertical" size={0}>
          <Text data-testid="threshold-position">{threshold}</Text>
          {preview.threshold_rule !== 'NONE' && !!preview.annual_threshold && (
            <Text type="secondary">
              With this bill {formatMoney(preview.year_to_date_after)}: yearly threshold {crossed(preview.annual_crossed)}
            </Text>
          )}
          {preview.threshold_rule === 'SINGLE_OR_ANNUAL' && !!preview.single_bill_threshold && (
            <Text type="secondary">
              Single-bill threshold {formatMoney(preview.single_bill_threshold)}: {crossed(preview.single_crossed)}
            </Text>
          )}
        </Space>
      ),
    });
  }
  if (cert) {
    items.push({
      key: 'certificate',
      label: 'Certificate',
      children: (
        <Space direction="vertical" size={0}>
          <Text>
            {cert.certificate_number} at {shortPercent(cert.rate_percent)}, valid to {formatDate(cert.valid_to)}
          </Text>
          <Text type="secondary">
            Limit {formatMoney(cert.amount_limit)}; used before {formatMoney(cert.used_before)}; this bill{' '}
            {formatMoney(cert.used_by_this_bill)}
          </Text>
          {!cert.applies && <Tag color="orange">Set aside: no valid PAN</Tag>}
        </Space>
      ),
    });
  }
  if (catchUp.length) {
    items.push({
      key: 'catchup',
      label: 'Catch-up of earlier bills',
      children: (
        <Space direction="vertical" size={2}>
          {catchUp.map((r, i) => (
            <TdsRowLine key={`cu-${i}`} row={r} testId="catch-up-line" />
          ))}
        </Space>
      ),
    });
  }
  items.push({ key: 'bill_tds', label: 'TDS on this bill', children: formatMoney(preview.bill_tds) });
  if (catchUp.length) items.push({ key: 'catch_up_tds', label: 'Catch-up TDS', children: formatMoney(preview.catch_up_tds) });
  items.push({ key: 'total_tds', label: 'Total TDS', children: <Text strong data-testid="total-tds">{formatMoney(preview.total_tds)}</Text> });
  if (positive(preview.recovery_in)) {
    items.push({
      key: 'recovery',
      label: 'Recovery',
      children: (
        <Text data-testid="recovery">
          {formatMoney(preview.recovery_in)} carried from the last bill; {formatMoney(preview.recovery_applied)} recovered
          here
        </Text>
      ),
    });
  }
  if (positive(preview.recovery_carried)) {
    items.push({
      key: 'carried',
      label: 'Carried to the next bill',
      children: <Text data-testid="recovery-carried">{formatMoney(preview.recovery_carried)}</Text>,
    });
  }
  items.push({
    key: 'net',
    label: 'Net payable',
    children: <Text strong data-testid="net-payable">{formatMoney(preview.net_payable)}</Text>,
  });

  return (
    <div data-testid="tds-preview">
      {warnings.length > 0 && (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 8 }}
          message={warnings.length === 1 ? warnings[0] : warnings.join(' ')}
        />
      )}
      <Descriptions size="small" column={1} bordered items={items} />
    </div>
  );
}

TdsPreview.propTypes = { preview: PropTypes.object };

/** The ledger rows an approved bill wrote (W-125.7 §2 row 6), catch-up rows included. */
export function DeductionRows({ rows }) {
  const list = Array.isArray(rows) ? rows : [];
  if (!list.length) return <Text type="secondary">{EMPTY}</Text>;
  const columns = [
    {
      title: 'Piece',
      key: 'piece',
      render: (_, r) => (r.catch_up ? <Tag color="purple">{catchUpLabel(r)}</Tag> : 'This bill'),
    },
    { title: 'Amount', dataIndex: 'amount', key: 'amount', render: (v) => formatMoney(v) },
    { title: 'Rate', dataIndex: 'rate_percent', key: 'rate', render: (v) => shortPercent(v) },
    { title: 'Why', key: 'reason', render: (_, r) => reasonText(r) },
    { title: 'TDS', dataIndex: 'tds_amount', key: 'tds', render: (v) => formatMoney(v) },
    { title: 'Deducted on', dataIndex: 'deduction_date', key: 'date', render: (v) => formatDate(v) },
  ];
  return (
    <Table
      size="small"
      dataSource={list}
      columns={columns}
      rowKey={(r) => r.id ?? `${r.taxed_bill_id}-${r.catch_up}`}
      pagination={false}
      data-testid="bill-deductions"
    />
  );
}

DeductionRows.propTypes = { rows: PropTypes.array };
