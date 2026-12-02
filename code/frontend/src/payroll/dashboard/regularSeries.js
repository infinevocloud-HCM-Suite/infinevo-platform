/**
 * Pure helpers for the payroll dashboard's regular-run series and month-on-month delta (W-121 §3).
 */

/**
 * Keeps only `REGULAR` runs from `months[]`, one per period, oldest first.
 * If a period has multiple regular rows, the later row in `months[]` wins.
 *
 * @param {Array<object>} [months=[]]
 * @returns {Array<object>}
 */
export function regularSeries(months = []) {
  const byPeriod = new Map();
  for (const row of months ?? []) {
    if (row?.run_type !== 'REGULAR' || !row.period) continue;
    byPeriod.set(row.period, row);
  }
  return Array.from(byPeriod.values()).sort((a, b) => a.period.localeCompare(b.period));
}

/**
 * Compares the last two entries of `regularSeries(months)`.
 * Returns `null` when fewer than 2 entries exist or the earlier `net_pay` is `<= 0`.
 *
 * @param {Array<object>} [series=[]]
 * @returns {{ pct: number, formatted: string, direction: 'up'|'down', vsPeriod: string } | null}
 */
export function momChange(series = []) {
  if (!Array.isArray(series) || series.length < 2) return null;
  const prev = series[series.length - 2];
  const curr = series[series.length - 1];
  const prevNet = Number(prev?.net_pay);
  const currNet = Number(curr?.net_pay);
  if (!Number.isFinite(prevNet) || !Number.isFinite(currNet) || prevNet <= 0) return null;
  const pct = ((currNet - prevNet) / prevNet) * 100;
  return {
    pct,
    formatted: Math.abs(pct).toFixed(1),
    direction: pct >= 0 ? 'up' : 'down',
    vsPeriod: prev.period,
  };
}
