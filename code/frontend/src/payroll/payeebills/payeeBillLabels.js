/** Labels, option lists and words of Payroll → Payees and bills, Bills tab (W-125.7). */
import { EMPTY, formatMoney } from '@shared/ui/format.js';
import { fyForApi, fyOptions } from '../tax/financialYear.js';

export const READ_ACTION = 'payroll.payee.read';
export const MANAGE_ACTION = 'payroll.payee_bill.manage';
export const APPROVE_ACTION = 'payroll.payee_bill.approve';

export const STATUS = {
  DRAFT: { label: 'Draft', color: 'default' },
  APPROVED: { label: 'Approved', color: 'blue' },
  PAID: { label: 'Paid', color: 'green' },
  CANCELLED: { label: 'Cancelled', color: 'red' },
};

export const STATUS_FILTER_OPTIONS = [
  { value: 'ALL', label: 'All statuses' },
  ...Object.entries(STATUS).map(([value, s]) => ({ value, label: s.label })),
];

export const SOURCE_LABELS = { FIXED_FEE: 'Fixed fee', TIMESHEET: 'Timesheet', OPENING: 'Opening entry' };

export const UNIT_LABELS = { HOUR: 'Hours', DAY: 'Days', MONTH: 'Months', LUMP_SUM: 'Lump sum' };

export const PAYMENT_MODE_OPTIONS = [
  { value: 'BANK_TRANSFER', label: 'Bank transfer' },
  { value: 'CHEQUE', label: 'Cheque' },
  { value: 'CASH', label: 'Cash' },
  { value: 'UPI', label: 'UPI' },
];

export const PAYMENT_MODE_LABELS = Object.fromEntries(PAYMENT_MODE_OPTIONS.map((o) => [o.value, o.label]));

export const QUARTER_OPTIONS = [
  { value: 'Q1', label: 'Q1 (Apr–Jun)' },
  { value: 'Q2', label: 'Q2 (Jul–Sep)' },
  { value: 'Q3', label: 'Q3 (Oct–Dec)' },
  { value: 'Q4', label: 'Q4 (Jan–Mar)' },
];

/** Tax years for a filter, as the API wants them ("2026-2027"), labelled short ("2026-27"). */
export function yearOptions(today = new Date()) {
  return fyOptions(3, today).map((o) => ({ value: fyForApi(o.value), label: o.label }));
}

/** The tax quarter of a date: Q1 April–June … Q4 January–March. */
export function quarterOf(today = new Date()) {
  const m = today.getMonth();
  if (m >= 3 && m <= 5) return 'Q1';
  if (m >= 6 && m <= 8) return 'Q2';
  if (m >= 9) return 'Q3';
  return 'Q4';
}

const isBlank = (v) => v === null || v === undefined || (typeof v === 'string' && v.trim() === '');

/** A rate as few digits as it needs: 20 → "20%", 1.50 → "1.5%". */
export function shortPercent(value) {
  if (isBlank(value)) return EMPTY;
  const s = String(value);
  if (!/^\d+(\.\d+)?$/.test(s)) return EMPTY;
  const trimmed = s.includes('.') ? s.replace(/0+$/, '').replace(/\.$/, '') : s;
  return `${trimmed}%`;
}

/** Why a ledger or preview row got its rate, in words (W-125.7 §5). */
export function reasonText(row) {
  switch (row?.rate_reason) {
    case 'CERTIFICATE':
      return row.certificate_number
        ? `Lower-deduction certificate ${row.certificate_number}`
        : 'Lower-deduction certificate';
    case 'PAYEE':
      return "Payee's own rate";
    case 'COMPANY':
      return 'Company rate';
    case 'NO_PAN':
      return `No valid PAN: ${shortPercent(row.rate_percent)}`;
    case 'BELOW_THRESHOLD':
      return 'Below the threshold: no TDS';
    default:
      return EMPTY;
  }
}

/** "₹ 40,000.00 of ₹ 50,000.00 used": how much of the yearly threshold the payee has used before this bill. */
export function thresholdText(preview) {
  if (!preview) return null;
  if (preview.threshold_rule === 'NONE') return 'No threshold for this kind: every bill is taxed';
  if (isBlank(preview.annual_threshold)) return null;
  return `${formatMoney(preview.year_to_date)} of ${formatMoney(preview.annual_threshold)} used`;
}

/** True when a money value is above zero. */
export function positive(value) {
  if (isBlank(value)) return false;
  const n = Number(value);
  return Number.isFinite(n) && n > 0;
}
