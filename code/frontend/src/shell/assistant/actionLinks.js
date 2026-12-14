/**
 * Where a carried-out action can be opened (W-114.9). One line per `actionCode`; a code with no line
 * shows no link. Every path is checked against the route tables (`src/shell/routes.js`,
 * `src/core/index.js`). Later parts (W-114.17, .18, .20, .28, .29) add their lines here; the card does not change.
 */
const leaveRequest = (result) =>
  result.leaveRequestId ? '/me/leave/requests/' + encodeURIComponent(result.leaveRequestId) : null;
// A WFH request has no page of its own: the portal's WFH tab lists it (W-114.17).
const wfhTab = (result) => (result.wfhRequestId ? '/me/wfh' : null);

// A set-up step (W-114.28) opens the list that now holds what was made.
const listOnce = (key, path) => (result) => (result[key] ? path : null);

const LINKS = {
  'core.leave.apply': leaveRequest,
  'core.leave.withdraw': leaveRequest,
  'core.leave.cancel': leaveRequest,
  'core.wfh.apply': wfhTab,
  'core.wfh.withdraw': wfhTab,
  'core.wfh.cancel': wfhTab,
  'core.approval.decide': (result) =>
    result.instanceId ? '/approvals/' + encodeURIComponent(result.instanceId) : null,
  'core.employee.create': (result) =>
    result.employeeId ? '/employees/' + encodeURIComponent(result.employeeId) : null,
  'core.org.department.create': listOnce('id', '/org/departments'),
  'core.org.designation.create': listOnce('id', '/org/designations'),
  'core.org.location.create': listOnce('id', '/org/work-locations'),
  'core.org.employment_type.create': listOnce('id', '/org/employment-types'),
  'core.holiday.add': (result) =>
    result.calendarId ? '/holidays/' + encodeURIComponent(result.calendarId) : null,
  'core.user.invite': listOnce('email', '/users'),
  'payroll.bank_file_template.create': listOnce('templateId', '/payroll/settings/bank-files'),
  // W-90: the draft the helper started, to check its lines.
  'payroll.settlement.start': (result) =>
    result.settlementId ? '/payroll/settlements/' + encodeURIComponent(result.settlementId) : null,
  // W-103: the exit HR now confirms on its page; the employee's resignation on the portal tab.
  'hrms.exit.record': (result) => (result.exitId ? '/hrms/exits/' + encodeURIComponent(result.exitId) : null),
  'hrms.exit.resign': (result) => (result.exitId ? '/me/exit' : null),
  // W-106.1: the employee's own self-review, on the portal's Reviews tab.
  'hrms.performance.self_review': (result) => (result.reviewId ? '/me/reviews' : null),
  // HR steps (W-114.29): the screen the step mirrors.
  'core.leave.allocate': listOnce('allocationId', '/leave/allocations'),
  'core.wfh.allocate': listOnce('allocationId', '/wfh/allocations'),
  'core.approval.delegate_create': listOnce('delegationId', '/approvals/delegations'),
  // The checklist is on the employee's Onboarding tab; the page has no tab in its path.
  'core.onboarding.assign': (result) =>
    result.employeeId ? '/employees/' + encodeURIComponent(result.employeeId) : null,
  // W-124.5: the Salary tab (bonus month) and the Documents tab (letter) are on the employee's page.
  'payroll.bonus_payout.set': (result) =>
    result.employeeId ? '/employees/' + encodeURIComponent(result.employeeId) : null,
  'core.letter.issue': (result) =>
    result.employeeId ? '/employees/' + encodeURIComponent(result.employeeId) : null,
  'core.letter.send': (result) =>
    result.employeeId ? '/employees/' + encodeURIComponent(result.employeeId) : null,
  // W-125.5: the company's TDS values for the kind, under Payroll settings, TDS, Consultant rates.
  'payroll.tds_payee_rate.set': listOnce('kind', '/payroll/settings/tds/rates'),
  // W-125.6: the outside payee the helper added, in the payees list (bank details are entered there).
  'payroll.payee.create': listOnce('name', '/payroll/payees'),
  // W-125.7: the draft bill the helper saved, to approve on Payees and bills, Bills tab (the helper never approves).
  'payroll.payee_bill.draft': listOnce('payee', '/payroll/payees/bills'),
  // W-126.6: a role the helper made, changed or archived is on the Roles screen.
  'core.role.create': listOnce('code', '/roles'),
  'core.role.update': listOnce('code', '/roles'),
  'core.role.archive': listOnce('code', '/roles'),
  // W-125.9: the draft bill the helper made from approved timesheet hours, on the same screen.
  'payroll.payee_bill.from_timesheet': listOnce('payee', '/payroll/payees/bills'),
};

/** The words of each link, kept next to its path so the card holds no action-specific text. */
const LABELS = {
  'core.leave.apply': 'Open the leave request',
  'core.approval.decide': 'Open the approval',
  'core.employee.create': 'Open the employee to set the manager and the rest',
  'core.leave.withdraw': 'Open the leave request',
  'core.leave.cancel': 'Open the leave request',
  'core.wfh.apply': 'Open work from home',
  'core.wfh.withdraw': 'Open work from home',
  'core.wfh.cancel': 'Open work from home',
  'core.org.department.create': 'Open departments',
  'core.org.designation.create': 'Open designations',
  'core.org.location.create': 'Open work locations',
  'core.org.employment_type.create': 'Open employment types',
  'core.holiday.add': 'Open the holiday calendar',
  'core.user.invite': 'Open users and invitations',
  'payroll.bank_file_template.create': 'Open bank file templates',
  'payroll.settlement.start': 'Open the settlement to check its lines',
  'hrms.exit.record': 'Open the exit to confirm it',
  'hrms.exit.resign': 'Open your resignation',
  'hrms.performance.self_review': 'Open your reviews',
  'core.leave.allocate': 'Open leave allocations',
  'core.wfh.allocate': 'Open work from home allocations',
  'core.approval.delegate_create': 'Open delegations',
  'core.onboarding.assign': 'Open the employee (Onboarding tab)',
  'payroll.bonus_payout.set': 'Open the employee (Salary tab, Variable pay)',
  'core.letter.issue': 'Open the employee (Documents tab)',
  'core.letter.send': 'Open the employee (Documents tab)',
  'payroll.tds_payee_rate.set': 'Open consultant TDS rates',
  'payroll.payee.create': 'Open payees',
  'payroll.payee_bill.draft': 'Open payee bills',
  'core.role.create': 'Open roles',
  'core.role.update': 'Open roles',
  'core.role.archive': 'Open roles',
  'payroll.payee_bill.from_timesheet': 'Open payee bills',
};

const has = (map, key) => typeof key === 'string' && Object.prototype.hasOwnProperty.call(map, key);

/** The path to open what `actionCode` created, or null when there is none (or the result lacks its id). */
export function linkFor(actionCode, result) {
  if (!has(LINKS, actionCode) || !result) return null;
  try {
    const path = LINKS[actionCode](result);
    return typeof path === 'string' && path ? path : null;
  } catch {
    return null;
  }
}

/**
 * The server's link to read the item before deciding (W-114.18), or null. Only a plain app path is
 * followed: one leading slash, letters, digits, dashes and slashes - never another site.
 */
export function viewLinkFor(link) {
  return typeof link === 'string' && /^\/[A-Za-z0-9][A-Za-z0-9\-/]*$/.test(link) ? link : null;
}

/** The text of that link. */
export function linkLabelFor(actionCode) {
  return has(LABELS, actionCode) ? LABELS[actionCode] : 'Open it';
}
