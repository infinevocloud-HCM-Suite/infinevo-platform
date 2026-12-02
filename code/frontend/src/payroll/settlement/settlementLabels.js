import dayjs from 'dayjs';
import { EMPTY, formatDate, formatMoney, humanize } from '@shared/ui/format.js';

/** Why the employee is leaving (`SettlementReason`), in words. */
export const REASON_LABELS = {
  RESIGNATION: 'Resignation',
  RETIREMENT: 'Retirement',
  TERMINATION: 'Termination by company',
  DEATH: 'Death',
  DISABLEMENT: 'Disablement',
};

export const REASON_OPTIONS = Object.entries(REASON_LABELS).map(([value, label]) => ({ value, label }));

export function reasonLabel(code) {
  return REASON_LABELS[code] || humanize(code);
}

/** What a recovery is for (`SettlementDeductionType`), in words. */
export const RECOVERY_TYPE_LABELS = {
  ADVANCE_RECOVERY: 'Advance',
  LOAN_RECOVERY: 'Loan',
  ASSET_RECOVERY: 'Asset',
  DAMAGE: 'Damage',
  EXCESS_PAYMENT: 'Excess payment',
  OTHER: 'Other',
};

export const RECOVERY_TYPE_OPTIONS = Object.entries(RECOVERY_TYPE_LABELS).map(([value, label]) => ({
  value,
  label,
}));

export function recoveryTypeLabel(code) {
  return RECOVERY_TYPE_LABELS[code] || humanize(code);
}

export const STATUS_OPTIONS = [
  { value: 'ALL', label: 'All statuses' },
  { value: 'DRAFT', label: 'Draft' },
  { value: 'APPROVED', label: 'Approved' },
  { value: 'PAID', label: 'Paid' },
  { value: 'CANCELLED', label: 'Cancelled' },
];

/** The company settings (W-90 §2 decisions 3 and 4, W-91), default first. */
export const LEAVE_DAY_RATE_OPTIONS = [
  { value: 'BASIC_DA_30', label: '(Basic + DA) ÷ 30' },
  { value: 'BASIC_DA_26', label: '(Basic + DA) ÷ 26' },
  { value: 'GROSS_30', label: 'Gross ÷ 30' },
];

export const NOTICE_DAY_RATE_OPTIONS = [
  { value: 'GROSS_30', label: 'Gross ÷ 30' },
  { value: 'BASIC_30', label: 'Basic ÷ 30' },
];

export const GRATUITY_WAGE_OPTIONS = [
  { value: 'BASIC_DA_MIN_HALF_GROSS', label: 'Basic + DA, at least half of monthly gross' },
  { value: 'BASIC_DA', label: 'Basic + DA only' },
];

/** '2026-11' as "November 2026"; anything else as it came. */
export function monthAndYear(month) {
  if (!month) return EMPTY;
  const parsed = dayjs(`${month}-01`);
  return /^\d{4}-\d{2}$/.test(String(month)) && parsed.isValid() ? parsed.format('MMMM YYYY') : String(month);
}

/**
 * The warning on a cancelled settlement that had held the last salary when the monthly run was
 * already locked without the employee (`unpaidSalaryMonth`): nobody pays that month until HR acts.
 */
export function unpaidSalaryWarning(month) {
  return `${monthAndYear(month)} salary was left out of the monthly run and is not paid by this settlement. Pay it with an off-cycle run or a new settlement.`;
}

/** The same warning in a few words, for a list row. */
export function unpaidSalaryShort(month) {
  return `${monthAndYear(month)} salary not paid`;
}

/** True when the amount is a number above zero; the server sends BigDecimal as a number or a string. */
export function isPositive(amount) {
  const n = Number(amount);
  return Number.isFinite(n) && n > 0;
}

/** True when two amounts are the same money value, however each is spelled ('1000', 1000.0, '1000.00'). */
export function sameAmount(a, b) {
  if (a === null || a === undefined || a === '' || b === null || b === undefined || b === '') return false;
  return Math.round(Number(a) * 100) === Math.round(Number(b) * 100);
}

/**
 * Length of service from the joining date to the last working day, both counted: "4 years 2 months".
 *
 * @param {string|null} joinedOn
 * @param {string|null} lastWorkingDay
 * @returns {string}
 */
export function serviceLength(joinedOn, lastWorkingDay) {
  if (!joinedOn || !lastWorkingDay) return EMPTY;
  const from = dayjs(joinedOn);
  const to = dayjs(lastWorkingDay).add(1, 'day');
  if (!from.isValid() || !to.isValid() || to.isBefore(from)) return EMPTY;
  const months = to.diff(from, 'month');
  const years = Math.floor(months / 12);
  const rest = months % 12;
  const parts = [];
  if (years > 0) parts.push(`${years} ${years === 1 ? 'year' : 'years'}`);
  if (rest > 0) parts.push(`${rest} ${rest === 1 ? 'month' : 'months'}`);
  return parts.length > 0 ? parts.join(' ') : 'Less than a month';
}

/** "EMP-001 — Asha Rao", or whichever part the server sent. */
export function employeeTitle(employee) {
  if (!employee) return EMPTY;
  const parts = [employee.number, employee.name].filter(Boolean);
  return parts.length > 0 ? parts.join(' — ') : EMPTY;
}

/*
 * The workings of a line are free-form JSON: each line code stores its own keys (days, rates,
 * limits). They are shown generically, so a key the server adds later still reads as words.
 */

const WORKING_KEY_LABELS = {
  da: 'DA',
  rule: 'Day rate rule',
  wageBase: 'Gratuity wage rule',
  lastDrawnDa: 'Last drawn DA',
  exemptFrom5YrRule: 'Exempt from the five-year rule',
  requiredDaysSetByHr: 'Required days set by HR',
  taxExemptAmount: 'Tax-free amount',
  limitLifetimeCeilingLeft: 'Limit: lifetime ceiling left',
  limitTenMonthsSalary: 'Limit: ten months of salary',
  limitThirtyDaysPerYear: 'Limit: thirty days for each year',
  deductedSoFar: 'Tax deducted so far',
  error: 'Could not be worked out',
};

const WORKING_VALUE_LABELS = {
  BASIC_DA_30: '(Basic + DA) ÷ 30',
  BASIC_DA_26: '(Basic + DA) ÷ 26',
  GROSS_30: 'Gross ÷ 30',
  BASIC_30: 'Basic ÷ 30',
  BASIC_DA: 'Basic + DA only',
  BASIC_DA_MIN_HALF_GROSS: 'Basic + DA, at least half of monthly gross',
};

const COUNT_KEY = /(days|years|months|count)$/i;
const HIDDEN_KEY = /(code|id)$/i;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
const NUMERIC = /^-?\d+(\.\d+)?$/;
const ENUM_CODE = /^[A-Z][A-Z0-9]*(_[A-Z0-9]+)*$/;

/** 'limitTenMonthsSalary' reads 'Limit: ten months of salary'; an unknown key is split into words. */
export function workingLabel(key) {
  if (WORKING_KEY_LABELS[key]) return WORKING_KEY_LABELS[key];
  return humanize(String(key).replace(/([a-z0-9])([A-Z])/g, '$1 $2'));
}

function plainNumber(value) {
  const n = Number(value);
  return Number.isInteger(n) ? String(n) : String(Number(n.toFixed(2)));
}

/** One stored value as text: a count as it is, any other number as money, a date as a date, a code in words. */
export function workingValue(key, value) {
  if (value === null || value === undefined || value === '') return EMPTY;
  if (typeof value === 'boolean') return value ? 'Yes' : 'No';
  if (typeof value === 'number' || (typeof value === 'string' && NUMERIC.test(value.trim()))) {
    return COUNT_KEY.test(key) ? plainNumber(value) : formatMoney(value);
  }
  if (typeof value === 'string') {
    const text = value.trim();
    if (ISO_DATE.test(text)) return formatDate(text);
    if (WORKING_VALUE_LABELS[text]) return WORKING_VALUE_LABELS[text];
    if (ENUM_CODE.test(text)) return humanize(text);
    return text;
  }
  if (Array.isArray(value)) {
    return value.map((item) => workingValue(key, item)).join('; ');
  }
  if (typeof value === 'object') {
    return workingRows(value)
      .map((row) => `${row.label}: ${row.value}`)
      .join(', ');
  }
  return String(value);
}

/**
 * The rows of a workings object, in the server's order: `[{ key, label, value }]`. Internal codes
 * and ids are left out.
 */
export function workingRows(workings) {
  if (!workings || typeof workings !== 'object' || Array.isArray(workings)) return [];
  return Object.entries(workings)
    .filter(([key, value]) => !HIDDEN_KEY.test(key) && value !== null && value !== undefined)
    .map(([key, value]) => ({ key, label: workingLabel(key), value: workingValue(key, value) }));
}

/**
 * A server field message with the field's name in front: 'must not be null' on lastWorkingDay
 * reads "Last working day must not be null". A date the server spells '2027-01-01' reads "1 Jan 2027".
 */
export function fieldMessage(label, message) {
  if (!message) return null;
  return `${label} ${String(message).replace(/\b\d{4}-\d{2}-\d{2}\b/g, (date) => formatDate(date))}`;
}

/** The request body of the start and "Edit details" forms, from the antd form values. */
export function headerBody(values, employeeId) {
  const days = values.requiredNoticeDays;
  return {
    employeeId: employeeId ?? values.employeeId ?? null,
    lastWorkingDay: values.lastWorkingDay ? values.lastWorkingDay.format('YYYY-MM-DD') : null,
    noticeGivenOn: values.noticeGivenOn ? values.noticeGivenOn.format('YYYY-MM-DD') : null,
    reason: values.reason || null,
    requiredNoticeDays: days === null || days === undefined || days === '' ? null : Number(days),
    salaryHeld: Boolean(values.salaryHeld),
  };
}
