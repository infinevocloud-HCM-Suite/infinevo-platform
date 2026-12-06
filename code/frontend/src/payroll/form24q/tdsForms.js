import { fyOptions } from '../tax/financialYear';

/** W-125.10: the two quarterly TDS returns. Form 138 is salary (W-89); Form 140 (was 26Q) is consultants and contractors. */
export const FORM_138 = '138';
export const FORM_140 = '140';

export const FORM_OPTIONS = [
  { value: FORM_138, label: 'Form 138 (salary)' },
  { value: FORM_140, label: 'Form 140 (consultants and contractors)' },
];

/** Form 140 starts with tax year 2026-27; earlier years were 26Q and the server refuses them. */
export const FORM_140_FIRST_YEAR = 2026;

const startYear = (fy) => parseInt(String(fy).slice(0, 4), 10);

/** The year picker's choices for a form: every year for Form 138, 2026-27 onward for Form 140. */
export function fyOptionsFor(form) {
  const all = fyOptions();
  if (form !== FORM_140) return all;
  const allowed = all.filter((o) => startYear(o.value) >= FORM_140_FIRST_YEAR);
  return allowed.length > 0 ? allowed : [{ label: '2026-27', value: '2026-27' }];
}

/** The year to show when switching to a form: the same one when allowed, else the latest allowed. */
export function fyFor(form, fy) {
  const options = fyOptionsFor(form);
  return options.some((o) => o.value === fy) ? fy : options[0].value;
}
