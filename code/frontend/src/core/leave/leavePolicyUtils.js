import dayjs from 'dayjs';

export const DOCUMENT_THRESHOLD_PRESETS = ['1', '2', '3', '4'];

/**
 * Returns true if the given leave type represents Sick Leave (code SL/SICK or name containing "sick").
 */
export function isSickLeaveType(leaveType) {
  if (!leaveType) return false;
  const code = (leaveType.code || '').trim().toUpperCase();
  if (code === 'SL' || code === 'SICK') {
    return true;
  }
  return (leaveType.name || '').toLowerCase().includes('sick');
}

/**
 * Parses a saved policy's document configuration into PolicyForm field state.
 */
export function parseDocumentPolicyFields(policy) {
  if (!policy?.requiresDocument) {
    return {
      requiresDocument: false,
      docThresholdMode: 'always',
      customDocumentDays: undefined,
    };
  }
  const threshold = policy.documentRequiredAfterDays;
  if (threshold == null) {
    return {
      requiresDocument: true,
      docThresholdMode: 'always',
      customDocumentDays: undefined,
    };
  }
  const num = Number(threshold);
  const preset = DOCUMENT_THRESHOLD_PRESETS.find((p) => Number(p) === num);
  if (preset) {
    return {
      requiresDocument: true,
      docThresholdMode: preset,
      customDocumentDays: undefined,
    };
  }
  return {
    requiresDocument: true,
    docThresholdMode: 'custom',
    customDocumentDays: num,
  };
}

/**
 * Formats a policy's Sick Leave document requirement for summary badges.
 */
export function getDocumentRequirementSummary(policy) {
  if (!policy?.requiresDocument) return null;
  if (policy.documentRequiredAfterDays != null) {
    const days = Number(policy.documentRequiredAfterDays);
    return `Doc > ${days}d`;
  }
  return 'Doc required';
}

/**
 * Estimates requested working days on the client for UI hints/validation.
 * Holidays are evaluated authoritatively by the backend on submit.
 */
export function estimateRequestedDays({ fromDate, toDate, isHalfDay, includeWeekend }) {
  if (!fromDate || !toDate) return null;
  const start = dayjs(fromDate).startOf('day');
  const end = dayjs(toDate).startOf('day');
  if (!start.isValid() || !end.isValid() || start.isAfter(end)) return null;

  let count = 0;
  let cursor = start;
  while (!cursor.isAfter(end)) {
    const day = cursor.day();
    const isWeekend = day === 0 || day === 6;
    if (!isWeekend || includeWeekend) {
      count += 1;
    }
    cursor = cursor.add(1, 'day');
  }

  if (isHalfDay) {
    return count === 0 ? 0 : 0.5;
  }
  return count;
}

/**
 * Evaluates Sick Leave document requirement status for a leave application form row.
 */
export function getSickLeaveDocumentRule(leaveType, { fromDate, toDate, isHalfDay } = {}) {
  if (!isSickLeaveType(leaveType) || !leaveType?.policy?.requiresDocument) {
    return {
      applies: false,
      requiredNow: false,
      hint: null,
      threshold: null,
      estimatedDays: null,
    };
  }

  const rawThreshold = leaveType.policy.documentRequiredAfterDays;
  const threshold = rawThreshold != null ? Number(rawThreshold) : null;
  const estimatedDays = estimateRequestedDays({
    fromDate,
    toDate,
    isHalfDay: Boolean(isHalfDay),
    includeWeekend: Boolean(leaveType.policy.includeWeekend),
  });

  const hint =
    threshold != null
      ? `Supporting document required when Sick Leave exceeds ${threshold} day(s).`
      : 'Supporting document required for Sick Leave.';

  const requiredNow =
    threshold == null ? true : estimatedDays != null && estimatedDays > threshold;

  return {
    applies: true,
    requiredNow,
    hint,
    threshold,
    estimatedDays,
  };
}
