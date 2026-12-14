import PropTypes from 'prop-types';
import { useNavigate } from 'react-router-dom';
import { Card, Col, Empty, Row, Typography, theme } from 'antd';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Legend,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { chartColors } from '@shared/ui/chartColors.js';
import { formatCompactMoney, formatMoney, formatMonth } from '@shared/ui/format.js';
import { label as fyLabel } from './financialYear.js';
import { skipReasonLabel } from './labels.js';
import { regularSeries } from './regularSeries.js';

const { Text } = Typography;

function toNum(value) {
  const n = Number(value);
  return Number.isFinite(n) ? n : 0;
}

function buildStatutorySlices(statutory, colors) {
  const epf = toNum(statutory?.epf?.employee) + toNum(statutory?.epf?.employer);
  const esi = toNum(statutory?.esi?.employee) + toNum(statutory?.esi?.employer);
  const pt = toNum(statutory?.professional_tax?.employee);
  const tds = toNum(statutory?.tds?.employee);
  return [
    { name: 'EPF', value: epf, color: colors.primary },
    { name: 'ESI', value: esi, color: colors.positive },
    { name: 'Professional tax', value: pt, color: colors.warning },
    { name: 'TDS', value: tds, color: colors.muted },
  ].filter((slice) => slice.value > 0);
}

/**
 * 2×2 chart grid for `/payroll/dashboard` (W-121 §3):
 * 1. Monthly payroll bar chart (regular runs, clickable)
 * 2. Net pay trend line (regular runs, clickable)
 * 3. Statutory donut (PAID runs of the FY, not clickable)
 * 4. Included vs skipped ring (latest run, clickable)
 */
export function PayrollChartsGrid({ months, statutory, employees, fy, canViewAmounts = true }) {
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const colors = chartColors(token);

  const series = regularSeries(months).map((row) => ({
    ...row,
    label: formatMonth(row.period),
    grossNum: toNum(row.gross),
    deductionsNum: toNum(row.deductions),
    netPayNum: toNum(row.net_pay),
  }));

  const statutorySlices = buildStatutorySlices(statutory, colors);

  const asAtRun = employees?.as_at_run;
  const ringSlices = asAtRun
    ? [
        { name: 'Included', value: asAtRun.included ?? 0, color: colors.positive },
        { name: 'Skipped', value: asAtRun.skipped ?? 0, color: colors.danger },
      ].filter((s) => s.value > 0)
    : [];
  const skipReasons = Object.entries(asAtRun?.skipped_by_reason ?? {});

  const openRun = (payrunId) => {
    if (payrunId) navigate(`/payroll/runs/${payrunId}`);
  };

  const handlePointClick = (entry) => {
    const payrunId = entry?.payrun_id ?? entry?.payload?.payrun_id;
    openRun(payrunId);
  };

  return (
    <Row gutter={[16, 16]}>
      {canViewAmounts && (
        <>
          <Col xs={24} lg={12}>
            <Card
              variant="borderless"
              size="small"
              title="Monthly payroll"
              extra={<Text type="secondary">Regular runs</Text>}
              data-testid="chart-monthly-payroll"
            >
              {series.length === 0 ? (
                <Empty description="No regular runs yet" />
              ) : (
                <div style={{ width: '100%', minHeight: 260 }}>
                  <ResponsiveContainer width="100%" height={260}>
                    <BarChart data={series} onClick={(state) => handlePointClick(state?.activePayload?.[0])}>
                      <CartesianGrid strokeDasharray="3 3" />
                      <XAxis dataKey="label" />
                      <YAxis tickFormatter={(v) => formatCompactMoney(v)} width={76} />
                      <Tooltip formatter={(v) => formatMoney(v)} />
                      <Legend />
                      {/* The chart-level onClick opens the run; a per-Bar onClick as well would navigate twice. */}
                      <Bar dataKey="grossNum" name="Gross" fill={colors.primary} cursor="pointer" />
                      <Bar dataKey="deductionsNum" name="Deductions" fill={colors.warning} cursor="pointer" />
                      <Bar dataKey="netPayNum" name="Net pay" fill={colors.positive} cursor="pointer" />
                    </BarChart>
                  </ResponsiveContainer>
                </div>
              )}
            </Card>
          </Col>

          <Col xs={24} lg={12}>
            <Card
              variant="borderless"
              size="small"
              title="Net pay trend"
              extra={<Text type="secondary">Regular runs</Text>}
              data-testid="chart-net-pay-trend"
            >
              {series.length === 0 ? (
                <Empty description="No regular runs yet" />
              ) : (
                <div style={{ width: '100%', minHeight: 260 }}>
                  <ResponsiveContainer width="100%" height={260}>
                    <LineChart data={series} onClick={(state) => handlePointClick(state?.activePayload?.[0])}>
                      <CartesianGrid strokeDasharray="3 3" />
                      <XAxis dataKey="label" />
                      <YAxis tickFormatter={(v) => formatCompactMoney(v)} width={76} />
                      <Tooltip formatter={(v) => formatMoney(v)} />
                      <Line
                        type="monotone"
                        dataKey="netPayNum"
                        name="Net pay"
                        stroke={colors.positive}
                        strokeWidth={2}
                        dot={{ r: 4, cursor: 'pointer' }}
                        activeDot={{ r: 6, cursor: 'pointer' }}
                      />
                    </LineChart>
                  </ResponsiveContainer>
                </div>
              )}
            </Card>
          </Col>

          <Col xs={24} lg={12}>
            <Card
              variant="borderless"
              size="small"
              title={`Statutory, PAID runs, FY ${fyLabel(fy)}`}
              data-testid="chart-statutory-donut"
            >
              {statutorySlices.length === 0 ? (
                <Empty description="No statutory deductions yet" />
              ) : (
                <div style={{ width: '100%', minHeight: 260 }}>
                  <ResponsiveContainer width="100%" height={260}>
                    <PieChart>
                      <Pie
                        data={statutorySlices}
                        dataKey="value"
                        nameKey="name"
                        cx="50%"
                        cy="50%"
                        innerRadius={55}
                        outerRadius={85}
                      >
                        {statutorySlices.map((slice) => (
                          <Cell key={slice.name} fill={slice.color} />
                        ))}
                      </Pie>
                      <Tooltip formatter={(v) => formatMoney(v)} />
                      <Legend />
                    </PieChart>
                  </ResponsiveContainer>
                </div>
              )}
            </Card>
          </Col>
        </>
      )}

      <Col xs={24} lg={12}>
        <Card
          variant="borderless"
          size="small"
          title="Included vs skipped"
          extra={asAtRun ? <Text type="secondary">{formatMonth(asAtRun.period)}</Text> : null}
          data-testid="chart-included-skipped"
        >
          {ringSlices.length === 0 ? (
            <Empty description="No run data yet" />
          ) : (
            <>
              <div style={{ width: '100%', minHeight: 220 }}>
                <ResponsiveContainer width="100%" height={220}>
                  <PieChart>
                    <Pie
                      data={ringSlices}
                      dataKey="value"
                      nameKey="name"
                      cx="50%"
                      cy="50%"
                      innerRadius={55}
                      outerRadius={80}
                      cursor="pointer"
                      onClick={() => openRun(asAtRun?.payrun_id)}
                    >
                      {ringSlices.map((slice) => (
                        <Cell key={slice.name} fill={slice.color} />
                      ))}
                    </Pie>
                    <Tooltip />
                    <Legend />
                  </PieChart>
                </ResponsiveContainer>
              </div>
              {skipReasons.length > 0 && (
                <ul aria-label="Skipped by reason" style={{ margin: '4px 0 0', paddingLeft: 20 }}>
                  {skipReasons.map(([code, count]) => (
                    <li key={code}>
                      <Text type="secondary" style={{ fontSize: 12 }}>
                        {skipReasonLabel(code)}: {count}
                      </Text>
                    </li>
                  ))}
                </ul>
              )}
            </>
          )}
        </Card>
      </Col>
    </Row>
  );
}

PayrollChartsGrid.propTypes = {
  months: PropTypes.arrayOf(
    PropTypes.shape({
      payrun_id: PropTypes.string,
      period: PropTypes.string,
      status: PropTypes.string,
      run_type: PropTypes.string,
      gross: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
      deductions: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
      net_pay: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
    })
  ),
  statutory: PropTypes.shape({
    epf: PropTypes.shape({
      employee: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
      employer: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
    }),
    esi: PropTypes.shape({
      employee: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
      employer: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
    }),
    professional_tax: PropTypes.shape({
      employee: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
    }),
    tds: PropTypes.shape({
      employee: PropTypes.oneOfType([PropTypes.number, PropTypes.string]),
    }),
  }),
  employees: PropTypes.shape({
    as_at_run: PropTypes.shape({
      payrun_id: PropTypes.string,
      period: PropTypes.string,
      included: PropTypes.number,
      skipped: PropTypes.number,
      skipped_by_reason: PropTypes.objectOf(PropTypes.number),
    }),
  }),
  fy: PropTypes.number.isRequired,
  canViewAmounts: PropTypes.bool,
};
