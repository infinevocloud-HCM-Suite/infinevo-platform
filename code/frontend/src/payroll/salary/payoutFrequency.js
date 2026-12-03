/**
 * Payout months of a variable earning line (W-124.1). A variable earning paid quarterly, half-yearly
 * or yearly pays in the months its line names, an amount each; its yearly total is their sum
 * (PayoutPlans.java on the server). Every other earning is a monthly amount.
 */

export const MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

const PERIODIC = {
  QUARTERLY: { label: 'Quarterly', months: [1, 4, 7, 10] },
  HALF_YEARLY: { label: 'Half-yearly', months: [1, 7] },
  YEARLY: { label: 'Yearly', months: [1] },
};

/** The frequency the text names, read by its word like EarningFrequency.parse ("half" before "year"). */
function frequencyKey(text) {
  if (!text) return null;
  const t = String(text).trim().toLowerCase();
  if (t.includes('half')) return 'HALF_YEARLY';
  if (t.includes('quart')) return 'QUARTERLY';
  if (t.includes('year') || t.includes('annual')) return 'YEARLY';
  return null;
}

/** The payout rule of a catalogue earning, or null when it is a monthly amount. */
export function periodicPayout(component) {
  if (!component?.variable) return null;
  const key = frequencyKey(component.earningFrequency);
  return key ? PERIODIC[key] : null;
}

function round2(n) {
  return Math.round(n * 100) / 100;
}

/** `total` split equally over `months`, to the paisa; the last month takes what rounding leaves. */
export function splitTotal(months, total) {
  const n = months.length;
  const sum = Number(total);
  if (!n) return [];
  if (!Number.isFinite(sum)) return months.map((month) => ({ month, amount: '' }));
  const each = round2(sum / n);
  return months.map((month, i) => ({
    month,
    amount: (i === n - 1 ? round2(sum - each * (n - 1)) : each).toFixed(2),
  }));
}

/** The default months of a periodic earning, sharing `total` (blank amounts when there is none). */
export function defaultPayouts(component, total) {
  const rule = periodicPayout(component);
  if (!rule) return undefined;
  if (total == null || total === '') return rule.months.map((month) => ({ month, amount: '' }));
  return splitTotal(rule.months, total);
}

/** The sum of a plan's amounts; blank amounts count as zero. */
export function payoutTotal(payouts) {
  return round2((payouts || []).reduce((sum, p) => sum + (Number(p?.amount) || 0), 0));
}

/** "Jan ₹25,000 · Jul ₹25,000" with the caller's money formatter. */
export function payoutSummary(payouts, formatMoney) {
  return [...(payouts || [])]
    .sort((a, b) => a.month - b.month)
    .map((p) => `${MONTH_NAMES[p.month - 1]} ${formatMoney(p.amount)}`)
    .join(' · ');
}

/**
 * A saved plan as form rows: amounts as strings to 2 decimals. HR's amount for one month (W-124.2,
 * payAmount for payPeriod) is kept, so a revision does not lose it.
 */
export function formPayouts(payouts) {
  return (payouts || []).map((p) => {
    const row = { month: p.month, amount: Number(p.amount).toFixed(2) };
    if (p.payAmount != null && p.payPeriod) {
      row.payAmount = p.payAmount;
      row.payPeriod = p.payPeriod;
    }
    return row;
  });
}

/**
 * W-124: the months of a financial year that a pay run has paid or is paying, by component, from the
 * Variable pay view: `{ [componentId]: { [month]: { period, paid, status } } }`. The Revise drawer locks them.
 */
export function lockedPayoutMonths(view) {
  const locked = {};
  for (const line of view?.lines || []) {
    for (const m of line.months || []) {
      if (m.status !== 'PAID' && m.status !== 'IN_RUN') continue;
      const month = Number(String(m.period).slice(5, 7));
      locked[line.componentId] = { ...(locked[line.componentId] || {}), [month]: { period: m.period, paid: m.paid, status: m.status } };
    }
  }
  return locked;
}
