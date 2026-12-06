import { describe, it, expect, vi, beforeEach } from 'vitest';
import { apiClient } from '@shared/api/client.js';
import { payeeService, FALLBACK_KINDS } from './payeeService.js';
import { tdsRateService } from '../settings/tdsRateService.js';

vi.mock('@shared/api/client.js', () => ({
  apiClient: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}));

vi.mock('../settings/tdsRateService.js', () => ({ tdsRateService: { list: vi.fn() } }));

const ok = (data) => ({ data: { status: 200, message: 'ok', data } });

describe('payeeService (W-125.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    apiClient.get.mockResolvedValue(ok({ id: 'p1' }));
    apiClient.post.mockResolvedValue(ok({ id: 'p1' }));
    apiClient.put.mockResolvedValue(ok({ id: 'p1' }));
  });

  it('maps every payee endpoint and unwraps the envelope', async () => {
    expect(await payeeService.get('p 1')).toEqual({ id: 'p1' });
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/payees/p%201');
    await payeeService.create({ a: 1 });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/payees', { a: 1 });
    await payeeService.update('p1', { a: 2 });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/payroll/payees/p1', { a: 2 });
    await payeeService.close('p1', '2027-03-31');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/payees/p1/close', { closed_on: '2027-03-31' });
    await payeeService.reopen('p1');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/payees/p1/reopen');
    await payeeService.certificates('p1');
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/payees/p1/certificates');
    await payeeService.addCertificate('p1', { c: 1 });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/payees/p1/certificates', { c: 1 });
    await payeeService.updateCertificate('p1', 'c1', { c: 2 });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/payroll/payees/p1/certificates/c1', { c: 2 });
    await payeeService.retireCertificate('p1', 'c1');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/payees/p1/certificates/c1/retire');
  });

  it('list sends only the filters chosen', async () => {
    apiClient.get.mockResolvedValue(ok([{ id: 'p1' }]));
    expect(await payeeService.list({ type: 'ALL', kind: '', status: 'ACTIVE', pan_status: 'MISSING', q: ' abc ' })).toEqual([
      { id: 'p1' },
    ]);
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/payees', {
      params: { status: 'ACTIVE', pan_status: 'MISSING', q: 'abc' },
    });
    await payeeService.list({});
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/payees', undefined);
  });

  it('kinds come from the TDS rates list, with the suggested rate', async () => {
    tdsRateService.list.mockResolvedValue([
      { kind_code: 'PROFESSIONAL_FEES', name: 'Professional fees', suggested: { rate_percent: 10 } },
    ]);
    expect(await payeeService.kinds()).toEqual([
      { kind_code: 'PROFESSIONAL_FEES', name: 'Professional fees', suggested_rate_percent: 10 },
    ]);
  });

  it('kinds fall back to the five codes when the rates read is refused', async () => {
    tdsRateService.list.mockRejectedValue({ status: 403 });
    const kinds = await payeeService.kinds();
    expect(kinds).toBe(FALLBACK_KINDS);
    expect(kinds.map((k) => k.kind_code)).toEqual([
      'PROFESSIONAL_FEES',
      'TECHNICAL_FEES',
      'CONTRACTOR_INDIVIDUAL',
      'CONTRACTOR_OTHER',
      'DIRECTOR_FEES',
    ]);
  });
});
