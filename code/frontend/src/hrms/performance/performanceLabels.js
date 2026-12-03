/** The fixed rating scale (W-106.1 section 2): 1 Needs improvement to 5 Outstanding. */
export const RATING_WORDS = {
  1: 'Needs improvement',
  2: 'Partially meets',
  3: 'Meets',
  4: 'Exceeds',
  5: 'Outstanding',
};

export const RATING_OPTIONS = [1, 2, 3, 4, 5].map((value) => ({
  value,
  label: `${value} - ${RATING_WORDS[value]}`,
}));

/** "4 - Exceeds", or the em dash when there is no rating. */
export function ratingText(value) {
  if (value === null || value === undefined || value === '') return '—';
  return RATING_WORDS[value] ? `${value} - ${RATING_WORDS[value]}` : String(value);
}

/** The field errors a 400 carries, set on the form fields it names; true when every one found a field. */
export function applyFieldErrors(form, err, fields) {
  const fieldErrors = err?.fieldErrors || {};
  const known = Object.entries(fieldErrors).filter(([name]) => fields.includes(name));
  if (known.length > 0) {
    form.setFields(known.map(([name, message]) => ({ name, errors: [String(message)] })));
  }
  return known.length > 0 && known.length === Object.keys(fieldErrors).length;
}

export const day = (value) => (value ? value.format('YYYY-MM-DD') : null);
