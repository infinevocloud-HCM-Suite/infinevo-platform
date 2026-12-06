/** Labels and option lists of Payroll → Payees (W-125.6). */

export const MANAGE_ACTION = 'payroll.payee.manage';

export const TYPE_LABELS = { LINKED: 'Linked person', OUTSIDE: 'Outside' };

export const TYPE_OPTIONS = [
  { value: 'LINKED', label: 'Linked person' },
  { value: 'OUTSIDE', label: 'Outside payee' },
];

export const CONSTITUTION_OPTIONS = [
  { value: 'INDIVIDUAL', label: 'Individual' },
  { value: 'HUF', label: 'HUF' },
  { value: 'FIRM', label: 'Firm' },
  { value: 'COMPANY', label: 'Company' },
  { value: 'OTHER', label: 'Other' },
];

export const FEE_BASIS_OPTIONS = [
  { value: 'FIXED', label: 'Fixed' },
  { value: 'HOURLY', label: 'Per hour' },
  { value: 'DAILY', label: 'Per day' },
  { value: 'MONTHLY', label: 'Per month' },
];

export const PAYMENT_MODE_OPTIONS = [
  { value: 'BANK_TRANSFER', label: 'Bank transfer' },
  { value: 'CHEQUE', label: 'Cheque' },
  { value: 'CASH', label: 'Cash' },
];

export const ACCOUNT_TYPE_OPTIONS = [
  { value: 'SAVINGS', label: 'Savings' },
  { value: 'CURRENT', label: 'Current' },
  { value: 'SALARY', label: 'Salary' },
];

export const TRANSFER_TYPE_OPTIONS = [
  { value: 'FT', label: 'FT (same bank)' },
  { value: 'NEFT', label: 'NEFT' },
  { value: 'RTGS', label: 'RTGS' },
  { value: 'IMPS', label: 'IMPS' },
];

export const STATUS_FILTER_OPTIONS = [
  { value: 'ALL', label: 'All statuses' },
  { value: 'ACTIVE', label: 'Active' },
  { value: 'CLOSED', label: 'Closed' },
];

export const TYPE_FILTER_OPTIONS = [{ value: 'ALL', label: 'All types' }, ...TYPE_OPTIONS];

export const PAN_STATUS_FILTER_OPTIONS = [
  { value: 'ALL', label: 'Any PAN status' },
  { value: 'VALID', label: 'PAN valid' },
  { value: 'MISSING', label: 'No PAN' },
  { value: 'INOPERATIVE', label: 'PAN inoperative' },
];

export const PAN_STATUS = {
  VALID: { label: 'PAN valid', color: 'green' },
  MISSING: { label: 'No PAN', color: 'red' },
  INOPERATIVE: { label: 'PAN inoperative', color: 'orange' },
};

/** The PAN rule of the deductor screen (`TdsDeductorSettings.jsx`). */
export const PAN_PATTERN = /^[A-Z]{5}[0-9]{4}[A-Z]$/;

/** Upper-cases what is typed, as the deductor screen does. */
export const upper = (e) => e?.target?.value?.toUpperCase();

/** The contractor kind that fits a constitution (W-125.6 §2 row 3). */
export function contractorKindFor(constitution) {
  return constitution === 'INDIVIDUAL' || constitution === 'HUF' ? 'CONTRACTOR_INDIVIDUAL' : 'CONTRACTOR_OTHER';
}

/** Today as `YYYY-MM-DD` in local time. */
export function todayIso() {
  const d = new Date();
  const pad = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}
