import { describe, it, expect } from 'vitest';
import {
  actionBadges,
  deriveRoleCode,
  groupActionsByModuleAndResource,
  parseActionCode,
  suggestReadDependency,
} from './permissionGroups.js';

describe('permissionGroups (W-126.2)', () => {
  it('derives kebab-case role codes up to 64 characters', () => {
    expect(deriveRoleCode('Payroll Processor (IN)')).toBe('payroll-processor-in');
    expect(deriveRoleCode('  --- Junior   Payroll ---  ')).toBe('junior-payroll');
    expect(deriveRoleCode('a'.repeat(80)).length).toBeLessThanOrEqual(64);
  });

  it('parses module.resource.verb action codes', () => {
    expect(parseActionCode('payroll.salary.read')).toEqual({
      module: 'payroll',
      resource: 'salary',
      verb: 'read',
    });
    expect(parseActionCode('invalid')).toBeNull();
  });

  it('assigns Salary data and Payout badges accurately including overlaps', () => {
    expect(actionBadges('payroll.salary.read')).toEqual(['Salary data']);
    expect(actionBadges('payroll.run.view_amounts')).toEqual(['Salary data']);
    expect(actionBadges('payroll.payslip.read')).toEqual(['Salary data']);
    expect(actionBadges('core.employee_bank.read')).toEqual(['Salary data']);
    expect(actionBadges('payroll.run.approve')).toEqual(['Payout']);
    expect(actionBadges('payroll.report.export')).toEqual(['Payout']);
    expect(actionBadges('payroll.payslip.publish')).toEqual(['Salary data', 'Payout']);
    expect(actionBadges('payroll.bank_file.export')).toEqual(['Salary data', 'Payout']);
    expect(actionBadges('core.employee.read')).toEqual([]);
  });

  it('groups actions by module (Core, HRMS, Payroll) then by resource', () => {
    const actions = [
      { code: 'payroll.salary.manage', name: 'Manage salaries', module: 'PAYROLL' },
      { code: 'payroll.salary.read', name: 'Read salaries', module: 'PAYROLL' },
      { code: 'core.employee.read', name: 'Read employees', module: 'CORE' },
      { code: 'hrms.timesheet.approve', name: 'Approve timesheets', module: 'HRMS' },
    ];

    const grouped = groupActionsByModuleAndResource(actions);
    expect(grouped.map((g) => g.module)).toEqual(['core', 'hrms', 'payroll']);
    expect(grouped.map((g) => g.label)).toEqual(['Core', 'HRMS', 'Payroll']);
    expect(grouped[2].resources).toEqual([
      {
        resource: 'salary',
        label: 'Salary',
        actions: [
          { code: 'payroll.salary.manage', name: 'Manage salaries', module: 'PAYROLL' },
          { code: 'payroll.salary.read', name: 'Read salaries', module: 'PAYROLL' },
        ],
      },
    ]);
  });

  it('suggests matching read action for write, manage, approve, or verify verbs only when available and unselected', () => {
    const all = new Set([
      'payroll.salary.read',
      'payroll.salary.manage',
      'payroll.tax_declaration.read',
      'payroll.tax_declaration.verify',
      'core.leave.read',
      'core.leave.approve',
      'core.org.write',
      'core.org.read',
      'core.approval_definition.manage',
    ]);

    expect(suggestReadDependency('payroll.salary.manage', [], all)).toBe('payroll.salary.read');
    expect(suggestReadDependency('payroll.tax_declaration.verify', [], all)).toBe('payroll.tax_declaration.read');
    expect(suggestReadDependency('core.leave.approve', [], all)).toBe('core.leave.read');
    expect(suggestReadDependency('core.org.write', [], all)).toBe('core.org.read');

    // Already selected -> no hint
    expect(suggestReadDependency('payroll.salary.manage', ['payroll.salary.read'], all)).toBeNull();
    // No matching .read in catalogue -> no hint
    expect(suggestReadDependency('core.approval_definition.manage', [], all)).toBeNull();
    // Non-mutating verb -> no hint
    expect(suggestReadDependency('payroll.salary.read', [], all)).toBeNull();
  });
});
