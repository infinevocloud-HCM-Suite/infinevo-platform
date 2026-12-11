import { describe, it, expect } from 'vitest';
import { buildReturnUrl, parseIsoDate, parsePositiveInt, resolveBackTarget } from './listView.js';

describe('listView helpers (D-164)', () => {
  it('resolveBackTarget accepts matching path and query, rejects unsafe or unrelated targets', () => {
    expect(resolveBackTarget('/leave/requests?status=APPROVED&page=2', ['/leave/requests'], '/leave/requests')).toBe(
      '/leave/requests?status=APPROVED&page=2'
    );
    expect(resolveBackTarget('/approvals?flowType=LEAVE', ['/leave/requests', '/approvals'], '/leave/requests')).toBe(
      '/approvals?flowType=LEAVE'
    );
    expect(resolveBackTarget('/hrms/overtime-requests/all?from=2026-12-01', ['/hrms/overtime-requests/all', '/hrms/overtime-requests'], '/hrms/overtime-requests')).toBe(
      '/hrms/overtime-requests/all?from=2026-12-01'
    );
    expect(resolveBackTarget('https://evil.example/leave/requests', ['/leave/requests'], '/leave/requests')).toBe(
      '/leave/requests'
    );
    expect(resolveBackTarget('//evil.example/leave/requests', ['/leave/requests'], '/leave/requests')).toBe(
      '/leave/requests'
    );
    expect(resolveBackTarget('/leave/requests-other', ['/leave/requests'], '/leave/requests')).toBe(
      '/leave/requests'
    );
    expect(resolveBackTarget(undefined, ['/leave/requests'], '/leave/requests')).toBe('/leave/requests');
  });

  it('buildReturnUrl formats clean base paths and query strings', () => {
    expect(buildReturnUrl('/payroll/claims', {})).toBe('/payroll/claims');
    expect(buildReturnUrl('/payroll/claims', { status: 'APPROVED', focus: 'c-1' })).toBe(
      '/payroll/claims?status=APPROVED&focus=c-1'
    );
  });

  it('parsePositiveInt and parseIsoDate validate inputs safely', () => {
    expect(parsePositiveInt('3', 1)).toBe(3);
    expect(parsePositiveInt('0', 1)).toBe(1);
    expect(parsePositiveInt('-2', 1)).toBe(1);
    expect(parsePositiveInt('abc', 1)).toBe(1);

    expect(parseIsoDate('2026-12-01')?.format('YYYY-MM-DD')).toBe('2026-12-01');
    expect(parseIsoDate('not-a-date')).toBeNull();
    expect(parseIsoDate('')).toBeNull();
  });
});
