import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Card, Empty, Result, Select, Space, Spin } from 'antd';
import { useCan } from '@shell/screens';
import { dashboardService } from './dashboardService.js';
import { currentStartYear, options } from './financialYear.js';
import { CurrentRunCard } from './CurrentRunCard.jsx';
import { PayrollChartsGrid } from './PayrollChartsGrid.jsx';
import { PayrollKpiRow } from './PayrollKpiRow.jsx';
import { StatutoryTiles } from './StatutoryTiles.jsx';
import { YearTable } from './YearTable.jsx';
import { SetupCard } from './SetupCard.jsx';
import { readError } from '../tax/apiError.js';
import { PageHeader } from '@shared/ui/PageHeader.jsx';

/** How often the page re-reads the dashboard while the current run is `COMPUTING` (W-47.5 §3). */
export const POLL_MS = 10000;

/**
 * `/payroll/dashboard` (W-47.5 §5), built from `GET /v1/payroll/dashboard` alone. There are no
 * constants and no fallback figures (DEBT-028): a failed load shows an error with Retry.
 */
export function DashboardPage() {
  const canViewAmounts = useCan('payroll.run.view_amounts');
  const [fy, setFy] = useState(() => currentStartYear());
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const requestId = useRef(0);

  const load = useCallback(
    async ({ quiet = false } = {}) => {
      const id = ++requestId.current;
      if (!quiet) {
        setLoading(true);
        setError(null);
      }
      try {
        const next = await dashboardService.summary(fy);
        if (id === requestId.current) setData(next);
      } catch (err) {
        if (id === requestId.current) {
          setData(null);
          setError(readError(err, 'Could not load the payroll dashboard').message);
        }
      } finally {
        if (id === requestId.current) setLoading(false);
      }
    },
    [fy]
  );

  useEffect(() => {
    load();
  }, [load]);

  const computing = data?.current_run?.status === 'COMPUTING';

  useEffect(() => {
    if (!computing) return undefined;
    const timer = setInterval(() => load({ quiet: true }), POLL_MS);
    return () => clearInterval(timer);
  }, [computing, load]);

  const noRuns = data && !data.current_run && (data.recent_runs ?? []).length === 0;

  let body;
  if (error) {
    body = (
      <Result
        status="error"
        title="Could not load the payroll dashboard"
        subTitle={error}
        extra={
          <Button type="primary" onClick={() => load()}>
            Retry
          </Button>
        }
      />
    );
  } else if (loading && !data) {
    body = (
      <div style={{ textAlign: 'center', padding: 48 }}>
        <Spin />
      </div>
    );
  } else if (data) {
    body = (
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        {noRuns ? (
          <Card variant="borderless" title="Pay runs">
            <Empty description="No pay run yet">
              <Link to="/payroll/runs">Go to pay runs</Link>
            </Empty>
          </Card>
        ) : (
          <>
            <PayrollKpiRow months={data.months} employees={data.employees} canViewAmounts={canViewAmounts} />
            <PayrollChartsGrid
              months={data.months}
              statutory={data.statutory}
              employees={data.employees}
              fy={fy}
              canViewAmounts={canViewAmounts}
            />
            {data.current_run && <CurrentRunCard run={data.current_run} canViewAmounts={canViewAmounts} />}
            {canViewAmounts && <StatutoryTiles statutory={data.statutory} fy={fy} />}
            <YearTable
              months={data.months}
              yearTotals={data.year_totals}
              recentRuns={data.recent_runs}
              canViewAmounts={canViewAmounts}
            />
          </>
        )}
      </Space>
    );
  }

  return (
    <div className="saas-page-container" style={{ padding: 24, maxWidth: 1200, margin: '0 auto' }}>
      <PageHeader
        title="Payroll dashboard"
        actions={
          <Select
            aria-label="Financial year"
            value={fy}
            options={options()}
            onChange={setFy}
            style={{ width: 140 }}
          />
        }
      />
      <SetupCard />
      {body}
    </div>
  );
}
