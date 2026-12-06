import PropTypes from 'prop-types';
import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert, Button, Card, Descriptions, Select, Space, Spin, Table, Tag, Typography } from 'antd';
import { ArrowLeftOutlined } from '@ant-design/icons';
import { useCan } from '@shell/screens';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { EMPTY, formatDate, formatMoney } from '@shared/ui/format.js';
import { currentFy } from '../tax/financialYear';
import { FORM_140, fyFor, fyOptionsFor } from '../form24q/tdsForms';
import { PanStatusTag } from '../payees/PanStatusTag.jsx';
import { form131Service } from './form131Service';
import { Form131StatementView } from './Form131StatementView';

const { Text } = Typography;

const QUARTER_OPTIONS = [
  { value: 'Q1', label: 'Q1 (Apr–Jun)' },
  { value: 'Q2', label: 'Q2 (Jul–Sep)' },
  { value: 'Q3', label: 'Q3 (Oct–Dec)' },
  { value: 'Q4', label: 'Q4 (Jan–Mar)' },
];

/** The tax-year quarter a date falls in. */
export function quarterNow(date = new Date()) {
  const m = date.getMonth() + 1;
  if (m >= 4 && m <= 6) return 'Q1';
  if (m >= 7 && m <= 9) return 'Q2';
  if (m >= 10) return 'Q3';
  return 'Q4';
}

/** 409 from either call: no TDS deductor yet, as Form 16. */
const isDeductorNotSet = (err) => err?.status === 409 || err?.code === 'CONFLICT';

function DeductorNotSet({ canManage }) {
  return (
    <Alert
      type="warning"
      showIcon
      data-testid="form131-deductor-not-set"
      message="Set the TDS deductor first"
      description="The company's TAN, PAN and signatory go on every Form 131 statement."
      action={
        canManage && (
          <Link to="/payroll/settings/tds-deductor">
            <Button size="small">Deductor details</Button>
          </Link>
        )
      }
      style={{ marginBottom: 16 }}
    />
  );
}

/**
 * Payroll › Tax › Form 131 (W-125.11 §2 row 8): the payees with TDS in a quarter, and each one's statement in the
 * Form 131 layout, printed from the browser. Tax year 2026-27 on, as Form 140.
 */
DeductorNotSet.propTypes = { canManage: PropTypes.bool.isRequired };

export function Form131Page() {
  const canManage = useCan('payroll.tax.manage');
  const [fy, setFy] = useState(() => fyFor(FORM_140, currentFy()));
  const [quarter, setQuarter] = useState(quarterNow());
  const [list, setList] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [payee, setPayee] = useState(null);
  const [statement, setStatement] = useState(null);
  const [statementLoading, setStatementLoading] = useState(false);
  const [statementError, setStatementError] = useState(null);

  const load = useCallback(async (year, q) => {
    setLoading(true);
    setError(null);
    try {
      setList(await form131Service.payees(year, q));
    } catch (err) {
      setList(null);
      setError(err);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load(fy, quarter);
  }, [fy, quarter, load]);

  const closeStatement = () => {
    setPayee(null);
    setStatement(null);
    setStatementError(null);
  };

  const openStatement = async (row) => {
    setPayee(row);
    setStatement(null);
    setStatementError(null);
    setStatementLoading(true);
    try {
      setStatement(await form131Service.statement(fy, quarter, row.payeeId));
    } catch (err) {
      setStatementError(err);
    } finally {
      setStatementLoading(false);
    }
  };

  const columns = [
    { title: 'Payee', dataIndex: 'name', key: 'name', render: (name) => <Text strong>{name}</Text> },
    { title: 'PAN', dataIndex: 'panStatus', key: 'pan', render: (s) => <PanStatusTag status={s} /> },
    { title: 'Deductions', dataIndex: 'deductions', key: 'deductions', align: 'right' },
    { title: 'Amount paid', dataIndex: 'amountPaid', key: 'paid', align: 'right', render: (v) => formatMoney(v) },
    { title: 'TDS', dataIndex: 'tdsDeducted', key: 'tds', align: 'right', render: (v) => formatMoney(v) },
    {
      title: 'Covered',
      key: 'covered',
      render: (_, row) =>
        Number(row.notCovered) > 0 ? (
          <Tag color="orange">Not covered {formatMoney(row.notCovered)}</Tag>
        ) : (
          <Tag color="green">Covered</Tag>
        ),
    },
    {
      title: 'Status',
      dataIndex: 'final',
      key: 'final',
      render: (isFinal) => <Tag color={isFinal ? 'success' : 'warning'}>{isFinal ? 'Final' : 'Draft'}</Tag>,
    },
  ];

  const deductorMissing = isDeductorNotSet(error) || (list && list.deductorSet === false);

  const pickers = (
    <Space wrap>
      <Text strong>Tax year</Text>
      <Select
        value={fy}
        onChange={(v) => {
          closeStatement();
          setFy(v);
        }}
        options={fyOptionsFor(FORM_140)}
        style={{ width: 120 }}
        aria-label="Tax year"
        data-testid="form131-year"
      />
      <Text strong>Quarter</Text>
      <Select
        value={quarter}
        onChange={(v) => {
          closeStatement();
          setQuarter(v);
        }}
        options={QUARTER_OPTIONS}
        style={{ width: 150 }}
        aria-label="Quarter"
        data-testid="form131-quarter"
      />
    </Space>
  );

  return (
    <div className="saas-page-container fadeSlideUp" style={{ padding: 24 }} data-testid="form131-page">
      <PageHeader
        title="Form 131"
        subtitle="TDS statement for each consultant and contractor, per quarter. The certificate from TRACES is the one to file with."
        actions={pickers}
      />

      {deductorMissing && <DeductorNotSet canManage={canManage} />}
      {error && !isDeductorNotSet(error) && (
        <Alert type="error" showIcon message={error.message || 'Form 131 could not be loaded.'} style={{ marginBottom: 16 }} />
      )}

      {payee ? (
        <div>
          <Button
            icon={<ArrowLeftOutlined />}
            onClick={closeStatement}
            className="no-print"
            style={{ marginBottom: 16 }}
          >
            All payees
          </Button>
          {statementLoading && <Spin />}
          {statementError &&
            (isDeductorNotSet(statementError) ? (
              <DeductorNotSet canManage={canManage} />
            ) : (
              <Alert
                type="error"
                showIcon
                message={
                  statementError.status === 404
                    ? 'This payee could not be found in this company.'
                    : statementError.message || 'The statement could not be loaded.'
                }
              />
            ))}
          {statement && <Form131StatementView statement={statement} />}
        </div>
      ) : (
        <>
          {list && (
            <Card variant="borderless" className="saas-card" style={{ marginBottom: 16 }}>
              <Descriptions size="small" column={{ xs: 1, md: 3 }} data-testid="form131-quarter-status">
                <Descriptions.Item label="Form 140">
                  {list.filed ? <Tag color="success">Filed</Tag> : <Tag color="warning">Not filed</Tag>}
                </Descriptions.Item>
                <Descriptions.Item label="Token number">{list.tokenNumber || EMPTY}</Descriptions.Item>
                <Descriptions.Item label="Form 131 due">{formatDate(list.dueDate)}</Descriptions.Item>
              </Descriptions>
            </Card>
          )}
          <Card variant="borderless" className="saas-card">
            <Table
              size="middle"
              loading={loading}
              columns={columns}
              dataSource={(list?.payees || []).map((p) => ({ ...p, key: p.payeeId }))}
              pagination={false}
              onRow={(row) => ({ onClick: () => openStatement(row), style: { cursor: 'pointer' } })}
              locale={{ emptyText: 'No TDS deducted from any payee in this quarter.' }}
              data-testid="form131-payees"
            />
          </Card>
        </>
      )}
    </div>
  );
}
