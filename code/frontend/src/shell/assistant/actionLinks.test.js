import { describe, it, expect } from 'vitest';
import { linkFor, linkLabelFor, viewLinkFor } from './actionLinks.js';

describe('actionLinks', () => {
  it('builds the leave request link from leaveRequestId', () => {
    expect(linkFor('core.leave.apply', { leaveRequestId: 'lr-1', status: 'PENDING' })).toBe('/me/leave/requests/lr-1');
    expect(linkLabelFor('core.leave.apply')).toBe('Open the leave request');
  });

  it('links a decided approval to its request page (W-114.18)', () => {
    expect(linkFor('core.approval.decide', { instanceId: 'ai-1', decision: 'APPROVED' })).toBe('/approvals/ai-1');
    expect(linkFor('core.approval.decide', {})).toBeNull();
    expect(linkLabelFor('core.approval.decide')).toBe('Open the approval');
  });

  it('viewLinkFor accepts a plain app path only', () => {
    expect(viewLinkFor('/approvals/abc-1')).toBe('/approvals/abc-1');
    expect(viewLinkFor('//evil.example')).toBeNull();
    expect(viewLinkFor('https://evil.example')).toBeNull();
    expect(viewLinkFor('/a?b=1')).toBeNull();
    expect(viewLinkFor(null)).toBeNull();
  });

  it('links an added employee to their page (W-114.20)', () => {
    expect(linkFor('core.employee.create', { employeeId: 'e-1', employeeNumber: 'E-207' })).toBe('/employees/e-1');
    expect(linkFor('core.employee.create', {})).toBeNull();
  });

  it('W-114.17: withdraw and cancel of leave open the request; every WFH action opens the WFH tab', () => {
    for (const code of ['core.leave.withdraw', 'core.leave.cancel']) {
      expect(linkFor(code, { leaveRequestId: 'lr 2', status: 'WITHDRAWN' })).toBe('/me/leave/requests/lr%202');
      expect(linkLabelFor(code)).toBe('Open the leave request');
    }
    for (const code of ['core.wfh.apply', 'core.wfh.withdraw', 'core.wfh.cancel']) {
      expect(linkFor(code, { wfhRequestId: 'w-1', status: 'PENDING' })).toBe('/me/wfh');
      expect(linkFor(code, {})).toBeNull();
      expect(linkLabelFor(code)).toBe('Open work from home');
    }
  });

  it('W-114.28: each set-up step opens the list that holds what was made', () => {
    const cases = [
      ['core.org.department.create', { id: 'd-1', code: 'FIN' }, '/org/departments', 'Open departments'],
      ['core.org.designation.create', { id: 'g-1', code: 'MGR' }, '/org/designations', 'Open designations'],
      ['core.org.location.create', { id: 'l-1', code: 'PUN' }, '/org/work-locations', 'Open work locations'],
      ['core.holiday.add', { calendarId: 'c 1', holidayId: 'h-1' }, '/holidays/c%201', 'Open the holiday calendar'],
      ['core.user.invite', { email: 'a@b.in' }, '/users', 'Open users and invitations'],
      ['core.role.create', { code: 'junior-payroll' }, '/roles', 'Open roles'],
      ['core.role.update', { code: 'hr' }, '/roles', 'Open roles'],
      ['core.role.archive', { code: 'old-role' }, '/roles', 'Open roles'],
      [
        'payroll.bank_file_template.create',
        { templateId: 't-1' },
        '/payroll/settings/bank-files',
        'Open bank file templates',
      ],
    ];
    for (const [code, result, path, label] of cases) {
      expect(linkFor(code, result)).toBe(path);
      expect(linkFor(code, {})).toBeNull();
      expect(linkLabelFor(code)).toBe(label);
    }
  });

  it('W-90: a started final settlement opens its own page', () => {
    expect(linkFor('payroll.settlement.start', { settlementId: 's 1' })).toBe('/payroll/settlements/s%201');
    expect(linkFor('payroll.settlement.start', {})).toBeNull();
    expect(linkLabelFor('payroll.settlement.start')).toBe('Open the settlement to check its lines');
  });

  it('W-124.5: a bonus month and a letter open the employee', () => {
    expect(linkFor('payroll.bonus_payout.set', { employeeId: 'e 1', period: '2027-01' })).toBe('/employees/e%201');
    expect(linkFor('core.letter.issue', { employeeId: 'e1', letterIssueId: 'l1' })).toBe('/employees/e1');
    expect(linkFor('core.letter.send', {})).toBeNull();
    expect(linkLabelFor('payroll.bonus_payout.set')).toBe('Open the employee (Salary tab, Variable pay)');
    expect(linkLabelFor('core.letter.send')).toBe('Open the employee (Documents tab)');
  });

  it('W-103: a recorded exit opens its page; a resignation opens the portal tab', () => {
    expect(linkFor('hrms.exit.record', { exitId: 'x 1' })).toBe('/hrms/exits/x%201');
    expect(linkFor('hrms.exit.record', {})).toBeNull();
    expect(linkLabelFor('hrms.exit.record')).toBe('Open the exit to confirm it');
    expect(linkFor('hrms.exit.resign', { exitId: 'x-1' })).toBe('/me/exit');
    expect(linkFor('hrms.exit.resign', {})).toBeNull();
    expect(linkLabelFor('hrms.exit.resign')).toBe('Open your resignation');
  });

  it('W-106.1: a submitted self-review opens the portal Reviews tab', () => {
    expect(linkFor('hrms.performance.self_review', { reviewId: 'r-1' })).toBe('/me/reviews');
    expect(linkFor('hrms.performance.self_review', {})).toBeNull();
    expect(linkLabelFor('hrms.performance.self_review')).toBe('Open your reviews');
  });

  it('W-114.29: each HR step opens the screen it mirrors', () => {
    const cases = [
      ['core.leave.allocate', { allocationId: 'a-1' }, '/leave/allocations', 'Open leave allocations'],
      ['core.wfh.allocate', { allocationId: 'a-2' }, '/wfh/allocations', 'Open work from home allocations'],
      ['core.approval.delegate_create', { delegationId: 'd-1' }, '/approvals/delegations', 'Open delegations'],
      ['core.onboarding.assign', { employeeId: 'e 1' }, '/employees/e%201', 'Open the employee (Onboarding tab)'],
    ];
    for (const [code, result, path, label] of cases) {
      expect(linkFor(code, result)).toBe(path);
      expect(linkFor(code, {})).toBeNull();
      expect(linkLabelFor(code)).toBe(label);
    }
  });

  it('W-125.5: a set TDS rate opens Consultant rates under Payroll settings, TDS', () => {
    expect(linkFor('payroll.tds_payee_rate.set', { kind: 'PROFESSIONAL_FEES' })).toBe('/payroll/settings/tds/rates');
    expect(linkFor('payroll.tds_payee_rate.set', {})).toBeNull();
    expect(linkLabelFor('payroll.tds_payee_rate.set')).toBe('Open consultant TDS rates');
  });

  it('W-125.6: an added payee opens the payees list', () => {
    expect(linkFor('payroll.payee.create', { name: 'ABC Caterers' })).toBe('/payroll/payees');
    expect(linkFor('payroll.payee.create', {})).toBeNull();
    expect(linkLabelFor('payroll.payee.create')).toBe('Open payees');
  });

  it('W-125.7: a drafted payee bill opens the payee bills screen', () => {
    expect(linkFor('payroll.payee_bill.draft', { payee: 'Meera Iyer', status: 'Draft' })).toBe('/payroll/payees/bills');
    expect(linkFor('payroll.payee_bill.draft', {})).toBeNull();
    expect(linkLabelFor('payroll.payee_bill.draft')).toBe('Open payee bills');
  });

  it('W-125.9: a bill made from timesheet hours opens the payee bills screen', () => {
    expect(linkFor('payroll.payee_bill.from_timesheet', { payee: 'Meera Iyer', status: 'Draft' })).toBe(
      '/payroll/payees/bills'
    );
    expect(linkFor('payroll.payee_bill.from_timesheet', {})).toBeNull();
    expect(linkLabelFor('payroll.payee_bill.from_timesheet')).toBe('Open payee bills');
  });

  it('returns nothing for an unknown code, or a result without the id', () => {
    expect(linkFor('core.made.up', { leaveRequestId: 'lr-1' })).toBeNull();
    expect(linkFor(undefined, {})).toBeNull();
    expect(linkFor('toString', {})).toBeNull();
    expect(linkFor('core.leave.apply', null)).toBeNull();
    expect(linkFor('core.leave.apply', {})).toBeNull();
  });
});
