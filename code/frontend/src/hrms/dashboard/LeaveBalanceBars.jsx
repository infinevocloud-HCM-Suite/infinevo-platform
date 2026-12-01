import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Card, Col, Empty, Spin, theme } from 'antd';
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { useCan } from '@shell/screens';
import { leaveBalanceService } from '@core/leave/leaveBalanceService.js';
import { chartColors } from '@shared/ui/chartColors.js';

function toNum(value) {
  const n = Number(value);
  return Number.isFinite(n) ? n : 0;
}

/**
 * Self-contained Leave balance bars chart for `/hrms/dashboard` (W-122 §3, §6).
 * Only fetches `/v1/me/leave-balances` when `useCan('core.leave.read_own')` holds, filters out
 * `expired` rows, and hides only this chart if the call fails.
 */
export function LeaveBalanceBars() {
  const canReadLeave = useCan('core.leave.read_own');
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const colors = chartColors(token);

  const [balances, setBalances] = useState(null);
  const [loading, setLoading] = useState(false);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    if (!canReadLeave) {
      setBalances(null);
      setLoading(false);
      setFailed(false);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setFailed(false);
    leaveBalanceService
      .mine()
      .then((rows) => {
        if (!cancelled) {
          setBalances(Array.isArray(rows) ? rows : []);
          setLoading(false);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setBalances(null);
          setFailed(true);
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [canReadLeave]);

  if (!canReadLeave || failed) {
    return null;
  }

  const activeRows = (balances ?? [])
    .filter((row) => !row?.expired)
    .map((row) => ({
      name: row.leaveTypeName || row.leaveTypeCode || 'Leave',
      consumed: toNum(row.consumedDays),
      remaining: toNum(row.remainingDays),
    }));

  const openLeave = () => navigate('/me/leave');

  let content;
  if (loading && balances === null) {
    content = (
      <div style={{ textAlign: 'center', padding: 48 }}>
        <Spin />
      </div>
    );
  } else if (activeRows.length === 0) {
    content = <Empty description="No leave balances yet" />;
  } else {
    content = (
      <div style={{ width: '100%', minHeight: 240 }}>
        <ResponsiveContainer width="100%" height={240}>
          <BarChart data={activeRows} onClick={openLeave}>
            <CartesianGrid strokeDasharray="3 3" />
            <XAxis dataKey="name" />
            <YAxis allowDecimals={false} />
            <Tooltip />
            <Legend />
            <Bar dataKey="consumed" name="Used" fill={colors.warning} cursor="pointer" onClick={openLeave} />
            <Bar dataKey="remaining" name="Remaining" fill={colors.positive} cursor="pointer" onClick={openLeave} />
          </BarChart>
        </ResponsiveContainer>
      </div>
    );
  }

  return (
    <Col xs={24} lg={12}>
      <Card variant="borderless" size="small" title="Leave balances" data-testid="chart-leave-balances">
        {content}
      </Card>
    </Col>
  );
}
