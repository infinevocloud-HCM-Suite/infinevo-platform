import PropTypes from 'prop-types';
import { Card, Col, Row, Typography, theme } from 'antd';
import { MoneyText } from '@shared/ui/MoneyText.jsx';
import { EMPTY, formatMonth } from '@shared/ui/format.js';
import { chartColors } from '@shared/ui/chartColors.js';
import { runStatus } from './labels.js';
import { momChange, regularSeries } from './regularSeries.js';

const { Text, Title } = Typography;

function periodCaption(run) {
  if (!run) return 'No regular run';
  return `${formatMonth(run.period)} · ${runStatus(run.status).label}`;
}

/**
 * Top 4 KPI tiles for `/payroll/dashboard` (W-121 §3).
 * Tiles 1–3 describe the latest regular run of the year; tile 4 describes `employees.as_at_run`.
 */
export function PayrollKpiRow({ months, employees, canViewAmounts = true }) {
  const { token } = theme.useToken();
  const colors = chartColors(token);
  const series = regularSeries(months);
  const latest = series.length > 0 ? series[series.length - 1] : null;
  const mom = momChange(series);
  const asAtRun = employees?.as_at_run;
  const caption = periodCaption(latest);

  return (
    <Row gutter={[16, 16]}>
      {canViewAmounts && (
        <>
          <Col xs={24} sm={12} lg={6}>
            <Card variant="borderless" size="small" data-testid="kpi-net-pay">
              <Text type="secondary">Net pay</Text>
              <Title level={4} style={{ margin: '4px 0' }}>
                <MoneyText value={latest?.net_pay} />
              </Title>
              {mom && (
                <div style={{ marginBottom: 4 }}>
                  <Text style={{ color: mom.direction === 'up' ? colors.positive : colors.danger }}>
                    {mom.direction === 'up' ? '↑' : '↓'} {mom.formatted}% vs {formatMonth(mom.vsPeriod)}
                  </Text>
                </div>
              )}
              <Text type="secondary" style={{ fontSize: 12 }}>
                {caption}
              </Text>
            </Card>
          </Col>

          <Col xs={24} sm={12} lg={6}>
            <Card variant="borderless" size="small" data-testid="kpi-gross">
              <Text type="secondary">Gross</Text>
              <Title level={4} style={{ margin: '4px 0' }}>
                <MoneyText value={latest?.gross} />
              </Title>
              <Text type="secondary" style={{ fontSize: 12 }}>
                {caption}
              </Text>
            </Card>
          </Col>

          <Col xs={24} sm={12} lg={6}>
            <Card variant="borderless" size="small" data-testid="kpi-deductions">
              <Text type="secondary">Deductions</Text>
              <Title level={4} style={{ margin: '4px 0' }}>
                <MoneyText value={latest?.deductions} />
              </Title>
              <div style={{ marginBottom: 4 }}>
                <Text type="secondary" style={{ fontSize: 12 }}>
                  of which tax <MoneyText value={latest?.tax} />
                </Text>
              </div>
              <Text type="secondary" style={{ fontSize: 12 }}>
                {caption}
              </Text>
            </Card>
          </Col>
        </>
      )}

      <Col xs={24} sm={12} lg={6}>
        <Card variant="borderless" size="small" data-testid="kpi-employees">
          <Text type="secondary">Employees</Text>
          <Title level={4} style={{ margin: '4px 0' }}>
            {asAtRun ? `${asAtRun.included} paid · ${asAtRun.skipped} skipped` : EMPTY}
          </Title>
          <div style={{ marginBottom: 4 }}>
            <Text type="secondary" style={{ fontSize: 12 }}>
              {employees?.active_today ?? 0} active today
            </Text>
          </div>
          <Text type="secondary" style={{ fontSize: 12 }}>
            {asAtRun ? formatMonth(asAtRun.period) : 'No run'}
          </Text>
        </Card>
      </Col>
    </Row>
  );
}

PayrollKpiRow.propTypes = {
  months: PropTypes.arrayOf(
    PropTypes.shape({
      payrun_id: PropTypes.string,
      period: PropTypes.string,
      status: PropTypes.string,
      run_type: PropTypes.string,
      gross: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
      deductions: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
      tax: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
      net_pay: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
    })
  ),
  employees: PropTypes.shape({
    active_today: PropTypes.number,
    as_at_run: PropTypes.shape({
      payrun_id: PropTypes.string,
      period: PropTypes.string,
      included: PropTypes.number,
      skipped: PropTypes.number,
    }),
  }),
  canViewAmounts: PropTypes.bool,
};
