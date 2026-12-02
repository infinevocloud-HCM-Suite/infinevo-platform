/** Words for the exit process (W-103 §11): reasons, stages and the settlement's state. */

export const REASON_OPTIONS = [
  { value: 'RESIGNATION', label: 'Resignation' },
  { value: 'TERMINATION', label: 'Termination by company' },
  { value: 'RETIREMENT', label: 'Retirement' },
  { value: 'DEATH', label: 'Death' },
  { value: 'DISABLEMENT', label: 'Disablement' },
];

export function reasonLabel(reason) {
  return REASON_OPTIONS.find((o) => o.value === reason)?.label || reason || '';
}

/** Whether HR is asked for a notice date: required for resignation and termination, optional for retirement. */
export function noticeDateApplies(reason) {
  return reason === 'RESIGNATION' || reason === 'TERMINATION' || reason === 'RETIREMENT';
}

export function noticeDateRequired(reason) {
  return reason === 'RESIGNATION' || reason === 'TERMINATION';
}

/** What happens next at each stage, for the exit page and the portal. */
export function nextStepText(exit, own = false) {
  if (!exit) return '';
  switch (exit.status) {
    case 'SUBMITTED':
      return own
        ? 'Your manager agrees the last working day, then HR confirms it.'
        : 'Waiting for the reporting manager to agree the last working day. HR can confirm now.';
    case 'WAITING_HR':
      return own ? 'Waiting for HR to confirm the last working day.' : 'Waiting for HR to confirm the last working day.';
    case 'CONFIRMED':
      return 'Confirmed. From the day after the last working day, HR marks the employee as left.';
    case 'LEFT':
      return 'Marked as left.';
    case 'WITHDRAWN':
      return 'Withdrawn.';
    case 'CANCELLED':
      return 'Cancelled by HR.';
    default:
      return '';
  }
}

export const LETTER_TITLES = {
  EXPERIENCE: 'Experience letter',
  RELIEVING: 'Relieving letter',
};

/** The path segment the letter endpoints take. */
export function letterPath(kind) {
  return String(kind || '').toLowerCase();
}
