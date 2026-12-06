import PropTypes from 'prop-types';
import dayjs from 'dayjs';
import { Card, Row, Col, Statistic, Table, Tag, Typography, theme } from 'antd';
import { formatMoney } from '@shared/ui/format.js';

const { Text } = Typography;

const date = (d) => (d ? dayjs(d).format('DD MMM YYYY') : '');

/**
 * W-125.10: the Form 140 statement of a quarter — totals, and one row per deduction and covering challan (a row no
 * challan covers shows "Not covered").
 */
export function Form140Preview({ preview, loading }) {
  const { token } = theme.useToken();
  const totals = preview?.totals || {};
  const notCovered = Number(totals.notCovered || 0);

  return (
    <>
      <Row gutter={16} style={{ marginBottom: 16 }} data-testid="form140-totals">
        <Col xs={12} md={4}>
          <Card variant="borderless">
            <Statistic title="Bills" value={totals.bills ?? 0} />
          </Card>
        </Col>
        <Col xs={12} md={4}>
          <Card variant="borderless">
            <Statistic title="Amount paid" value={formatMoney(totals.amountPaid)} />
          </Card>
        </Col>
        <Col xs={12} md={4}>
          <Card variant="borderless">
            <Statistic title="TDS deducted" value={formatMoney(totals.tdsDeducted)} />
          </Card>
        </Col>
        <Col xs={12} md={4}>
          <Card variant="borderless">
            <Statistic title="Covered by challans" value={formatMoney(totals.covered)} />
          </Card>
        </Col>
        <Col xs={12} md={4}>
          <Card variant="borderless">
            <Statistic
              title="Not yet covered"
              value={formatMoney(totals.notCovered)}
              valueStyle={notCovered > 0 ? { color: token.colorError } : undefined}
            />
          </Card>
        </Col>
        <Col xs={12} md={4}>
          <Card variant="borderless">
            <Statistic title="Payees without PAN" value={totals.payeesWithoutPan ?? 0} />
          </Card>
        </Col>
      </Row>

      <Card variant="borderless" title="Form 140 statement" style={{ marginBottom: 16 }}>
        <Table
          size="small"
          loading={loading}
          rowKey={(r) => `${r.deductionId}:${r.challanSerial}`}
          dataSource={preview?.rows || []}
          pagination={{ pageSize: 20 }}
          scroll={{ x: 1200 }}
          locale={{ emptyText: 'No payee TDS deduction in this quarter' }}
          columns={[
            { title: 'Payee', dataIndex: 'payeeName', key: 'payee', ellipsis: true },
            { title: 'PAN', dataIndex: 'pan', key: 'pan', width: 120 },
            { title: 'Kind', dataIndex: 'kindName', key: 'kind', ellipsis: true },
            { title: 'Old section', dataIndex: 'oldSection', key: 'section', width: 100 },
            { title: 'Bill no.', dataIndex: 'invoiceNumber', key: 'bill', width: 120 },
            { title: 'Date', dataIndex: 'deductionDate', key: 'date', width: 110, render: date },
            { title: 'Amount paid', key: 'paid', align: 'right', render: (_, r) => formatMoney(r.amountPaid) },
            {
              title: 'Rate',
              key: 'rate',
              align: 'right',
              width: 70,
              render: (_, r) => (r.ratePercent == null ? '' : `${Number(r.ratePercent)}%`),
            },
            { title: 'TDS', key: 'tds', align: 'right', render: (_, r) => formatMoney(r.tdsDeducted) },
            {
              title: 'Reason',
              key: 'reason',
              ellipsis: true,
              render: (_, r) => (
                <>
                  {r.reason}
                  {r.certificateNumber ? <Text type="secondary"> ({r.certificateNumber})</Text> : null}
                  {r.catchUp ? <Tag style={{ marginLeft: 4 }}>Catch-up</Tag> : null}
                </>
              ),
            },
            {
              title: 'Challan',
              key: 'challan',
              width: 170,
              render: (_, r) =>
                r.challanSerial > 0 ? (
                  <span>
                    {r.bsrCode} / {r.challanSerialNo}
                    <Text type="secondary"> {date(r.challanDate)}</Text>
                  </span>
                ) : (
                  <Tag color="red">Not covered</Tag>
                ),
            },
          ]}
        />
      </Card>
    </>
  );
}

Form140Preview.propTypes = {
  preview: PropTypes.object,
  loading: PropTypes.bool,
};
