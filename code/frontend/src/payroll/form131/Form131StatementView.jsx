import PropTypes from 'prop-types';
import { Alert, Button, Card, Col, Descriptions, Row, Space, Table, Tag, Typography } from 'antd';
import { CheckCircleOutlined, ClockCircleOutlined, PrinterOutlined } from '@ant-design/icons';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';

const { Title, Text } = Typography;

const orDash = (v) => (v === null || v === undefined || v === '' ? EMPTY : v);

/** The payee's PAN, or the words when there is none (W-125.11 §2 row 3). */
function panText(deductee) {
  if (deductee?.pan) {
    return deductee.panStatus === 'INOPERATIVE' ? `${deductee.pan} (inoperative)` : deductee.pan;
  }
  return 'PAN not available';
}

/**
 * One payee's Form 131 statement for a quarter (W-125.11 §2): deductor, deductee, summary, one row per deduction
 * with the challans that cover it, and a "Draft — not final" banner naming what is missing. Print is the browser's,
 * as Form 16's (`Form16StatementView.jsx`).
 */
export function Form131StatementView({ statement }) {
  if (!statement) return null;

  const {
    title,
    titleNote,
    financialYear,
    quarter,
    periodFrom,
    periodTo,
    dueDate,
    final: isFinal,
    draftReasons = [],
    deductor = {},
    deductee = {},
    summary = {},
    rows = [],
    generatedAt,
  } = statement;

  const columns = [
    { title: 'Date paid or credited', dataIndex: 'deductionDate', key: 'date', render: formatDate },
    { title: 'Invoice', dataIndex: 'invoiceNumber', key: 'invoice', render: orDash },
    { title: 'Payment kind', dataIndex: 'kindName', key: 'kind', render: orDash },
    { title: 'Amount', dataIndex: 'amount', key: 'amount', align: 'right', render: (v) => formatMoney(v) },
    {
      title: 'Rate',
      dataIndex: 'ratePercent',
      key: 'rate',
      align: 'right',
      render: (v) => (v === null || v === undefined ? EMPTY : `${v}%`),
    },
    { title: 'TDS', dataIndex: 'tdsAmount', key: 'tds', align: 'right', render: (v) => formatMoney(v) },
    {
      title: 'Reason',
      dataIndex: 'reason',
      key: 'reason',
      render: (reason, row) => (
        <Space orientation="vertical" size={0}>
          <span>{orDash(reason)}</span>
          {row.certificateNumber && <Text type="secondary">Certificate {row.certificateNumber}</Text>}
          {row.catchUp && <Tag color="purple">Catch-up</Tag>}
        </Space>
      ),
    },
    {
      title: 'Challan (BSR · date · serial · amount covered)',
      key: 'challans',
      render: (_, row) => {
        const challans = row.challans || [];
        const uncovered = Number(row.notCovered) > 0;
        return (
          <Space orientation="vertical" size={0}>
            {challans.map((c, i) => (
              <span key={`${c.bsrCode}-${c.challanSerialNo}-${i}`} data-testid="form131-challan-line">
                {c.bsrCode} · {formatDate(c.tenderDate)} · {c.challanSerialNo} · {formatMoney(c.amountCovered)}
              </span>
            ))}
            {uncovered && <Text type="danger">Not covered: {formatMoney(row.notCovered)}</Text>}
          </Space>
        );
      },
    },
  ];

  return (
    <div className="form-131-statement-container" data-testid="form131-statement">
      <style>
        {`
          @media print {
            body * { visibility: hidden; }
            .form-131-statement-container, .form-131-statement-container * { visibility: visible; }
            .form-131-statement-container { position: absolute; left: 0; top: 0; width: 100%; padding: 0; }
            .no-print { display: none !important; }
          }
        `}
      </style>

      <Card variant="borderless" className="saas-card" style={{ marginBottom: 16 }}>
        <Row justify="space-between" align="middle" gutter={[16, 16]}>
          <Col xs={24} md={18}>
            <Space orientation="vertical" size={2}>
              <Space wrap>
                <Title level={3} style={{ margin: 0 }}>
                  {title || 'FORM NO. 131'}
                </Title>
                <Tag
                  color={isFinal ? 'success' : 'warning'}
                  icon={isFinal ? <CheckCircleOutlined /> : <ClockCircleOutlined />}
                >
                  {isFinal ? 'Final' : 'Draft'}
                </Tag>
                <Tag color="cyan">Tax year {financialYear}</Tag>
                <Tag color="blue">{quarter}</Tag>
              </Space>
              {titleNote && (
                <Text type="secondary" data-testid="form131-title-note">
                  {titleNote}
                </Text>
              )}
              <Text type="secondary">
                Period {formatDate(periodFrom)} to {formatDate(periodTo)} · due {formatDate(dueDate)}
              </Text>
            </Space>
          </Col>
          <Col xs={24} md={6} style={{ textAlign: 'right' }} className="no-print">
            <Button icon={<PrinterOutlined />} type="primary" ghost onClick={() => window.print()}>
              Print
            </Button>
          </Col>
        </Row>
      </Card>

      {!isFinal && (
        <Alert
          type="warning"
          showIcon
          data-testid="form131-draft-banner"
          message="Draft — not final"
          description={
            draftReasons.length > 0 ? (
              <ul style={{ margin: 0, paddingLeft: 18 }}>
                {draftReasons.map((r) => (
                  <li key={r}>{r}</li>
                ))}
              </ul>
            ) : undefined
          }
          style={{ marginBottom: 16 }}
        />
      )}

      <Row gutter={[16, 16]} style={{ marginBottom: 16 }}>
        <Col xs={24} md={12}>
          <Card variant="borderless" className="saas-card" title="Deductor" data-testid="form131-deductor">
            <Descriptions column={1} size="small">
              <Descriptions.Item label="Name">{orDash(deductor.name)}</Descriptions.Item>
              <Descriptions.Item label="TAN">{orDash(deductor.tan)}</Descriptions.Item>
              <Descriptions.Item label="PAN">{orDash(deductor.pan)}</Descriptions.Item>
              <Descriptions.Item label="TDS circle">{orDash(deductor.tdsCircle)}</Descriptions.Item>
              <Descriptions.Item label="Signatory">
                {orDash(deductor.signatoryName)}
                {deductor.signatoryParentName ? `, child of ${deductor.signatoryParentName}` : ''}
                {deductor.signatoryDesignation ? ` (${deductor.signatoryDesignation})` : ''}
              </Descriptions.Item>
            </Descriptions>
          </Card>
        </Col>
        <Col xs={24} md={12}>
          <Card variant="borderless" className="saas-card" title="Deductee" data-testid="form131-deductee">
            <Descriptions column={1} size="small">
              <Descriptions.Item label="Name">{orDash(deductee.name)}</Descriptions.Item>
              <Descriptions.Item label="PAN">
{panText(deductee)}</Descriptions.Item>
              <Descriptions.Item label="Address">{orDash(deductee.address)}</Descriptions.Item>
              <Descriptions.Item label="Payment kind">
                {deductee.paymentKinds?.length ? deductee.paymentKinds.join(', ') : EMPTY}
              </Descriptions.Item>
            </Descriptions>
          </Card>
        </Col>
      </Row>

      <Card variant="borderless" className="saas-card" title="Summary" style={{ marginBottom: 16 }}>
        <Descriptions column={{ xs: 1, md: 3 }} size="small" data-testid="form131-summary">
          <Descriptions.Item label="Quarter">{orDash(summary.quarter || quarter)}</Descriptions.Item>
          <Descriptions.Item label="Form 140 token number">{orDash(summary.tokenNumber)}</Descriptions.Item>
          <Descriptions.Item label="Filed on">{formatDate(summary.filedOn)}</Descriptions.Item>
          <Descriptions.Item label="Amount paid or credited (excluding GST)">
            {formatMoney(summary.amountPaid)}
          </Descriptions.Item>
          <Descriptions.Item label="TDS deducted">{formatMoney(summary.tdsDeducted)}</Descriptions.Item>
          <Descriptions.Item label="TDS deposited">{formatMoney(summary.tdsDeposited)}</Descriptions.Item>
          {Number(summary.notCovered) > 0 && (
            <Descriptions.Item label="Not covered by a challan">
              <Text type="danger">{formatMoney(summary.notCovered)}</Text>
            </Descriptions.Item>
          )}
        </Descriptions>
      </Card>

      <Card variant="borderless" className="saas-card" title="Deductions">
        <Table
          size="small"
          pagination={false}
          columns={columns}
          dataSource={rows.map((r, i) => ({ ...r, key: r.deductionId || i }))}
          locale={{ emptyText: 'No TDS deducted from this payee in the quarter.' }}
          data-testid="form131-rows"
        />
        {generatedAt && (
          <Text type="secondary" style={{ display: 'block', marginTop: 8 }}>
            Generated {formatDate(generatedAt)}
          </Text>
        )}
      </Card>
    </div>
  );
}

Form131StatementView.propTypes = {
  statement: PropTypes.shape({
    title: PropTypes.string,
    titleNote: PropTypes.string,
    financialYear: PropTypes.string,
    quarter: PropTypes.string,
    periodFrom: PropTypes.string,
    periodTo: PropTypes.string,
    dueDate: PropTypes.string,
    final: PropTypes.bool,
    draftReasons: PropTypes.arrayOf(PropTypes.string),
    deductor: PropTypes.object,
    deductee: PropTypes.object,
    summary: PropTypes.object,
    rows: PropTypes.arrayOf(PropTypes.object),
    generatedAt: PropTypes.string,
  }),
};
