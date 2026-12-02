import { describe, it, expect, vi, beforeEach } from 'vitest';
import { apiClient } from '@shared/api/client.js';
import { settlementService } from './settlementService.js';
import { fieldMessage, serviceLength, workingRows, sameAmount } from './settlementLabels.js';

vi.mock('@shared/api/client.js', () => ({
  apiClient: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}));

describe('settlementService (W-90 §9)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    apiClient.get.mockResolvedValue({ data: { id: 's1' } });
    apiClient.post.mockResolvedValue({ data: { id: 's1' } });
    apiClient.put.mockResolvedValue({ data: { id: 's1' } });
    apiClient.delete.mockResolvedValue({ data: { id: 's1' } });
  });

  it('maps every settlement endpoint and answers the record itself', async () => {
    const body = { employeeId: 'e1' };

    expect(await settlementService.preview(body)).toEqual({ id: 's1' });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/settlements/preview', body);
    await settlementService.start(body);
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/settlements', body);
    await settlementService.get('s1');
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1');
    await settlementService.updateHeader('s1', body);
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1', body);
    await settlementService.updateLine('s1', 'l1', { included: false });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1/lines/l1', { included: false });
    await settlementService.addLine('s1', { code: 'OTHER_EARNING' });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1/lines', { code: 'OTHER_EARNING' });
    await settlementService.deleteLine('s1', 'l1');
    expect(apiClient.delete).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1/lines/l1');
    await settlementService.recalculate('s1');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1/recalculate');
    await settlementService.cancel('s1', 'Mistake');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1/cancel', { reason: 'Mistake' });
    await settlementService.approve('s1');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/payroll/settlements/s1/approve');
  });

  it('exitFacts() asks for the confirmed exit and reads a 204 as none (W-103.4)', async () => {
    apiClient.get.mockResolvedValueOnce({ status: 200, data: { exitId: 'x1', reason: 'RESIGNATION' } });
    expect(await settlementService.exitFacts('e1')).toEqual({ exitId: 'x1', reason: 'RESIGNATION' });
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/settlements/exit-facts', {
      params: { employeeId: 'e1' },
    });
    apiClient.get.mockResolvedValueOnce({ status: 204, data: '' });
    expect(await settlementService.exitFacts('e1')).toBeNull();
  });

  it('lists with the status only when one is chosen', async () => {
    apiClient.get.mockResolvedValue({ data: [{ id: 's1' }] });

    expect(await settlementService.list()).toEqual([{ id: 's1' }]);
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/settlements', { params: {} });
    await settlementService.list('DRAFT');
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/settlements', { params: { status: 'DRAFT' } });
  });

  it('own() reads a 404 as "nothing to show" and passes any other failure on', async () => {
    apiClient.get.mockRejectedValueOnce({ status: 404, code: 'NOT_FOUND', message: 'No settlement' });
    expect(await settlementService.own()).toBeNull();
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/me/settlement');

    apiClient.get.mockRejectedValueOnce({ status: 500, message: 'Busy' });
    await expect(settlementService.own()).rejects.toEqual({ status: 500, message: 'Busy' });
  });

  it('reads and saves the two company settings at their own paths', async () => {
    await settlementService.getSetting();
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/settlement-setting');
    await settlementService.saveSetting({ leaveDayRate: 'GROSS_30', noticeDayRate: 'BASIC_30' });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/payroll/settlement-setting', {
      leaveDayRate: 'GROSS_30',
      noticeDayRate: 'BASIC_30',
    });
    await settlementService.getGratuitySetting();
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/gratuity/setting');
    await settlementService.saveGratuitySetting({ wageBase: 'BASIC_DA' });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/payroll/gratuity/setting', { wageBase: 'BASIC_DA' });
  });
});

describe('settlementLabels', () => {
  it('counts service in years and months, both days included', () => {
    expect(serviceLength('2020-04-01', '2026-11-30')).toBe('6 years 8 months');
    expect(serviceLength('2025-12-01', '2026-11-30')).toBe('1 year');
    expect(serviceLength('2026-11-10', '2026-11-30')).toBe('Less than a month');
    expect(serviceLength(null, '2026-11-30')).toBe('—');
  });

  it('reads workings generically: money, counts, dates, codes and yes/no; ids and codes are left out', () => {
    const rows = workingRows({
      rule: 'GROSS_30',
      dayRate: '1234.5',
      shortfallDays: 12,
      completedYears: 6,
      requiredDaysSetByHr: true,
      noticeEndsOn: '2026-12-31',
      regime: 'NEW',
      formula: 'gratuity wage x 15 / 26 x completed years',
      leaveTypeCode: 'EL',
      employeeId: 'abc',
      nothing: null,
    });
    expect(rows.map((r) => `${r.label}=${r.value}`)).toEqual([
      'Day rate rule=Gross ÷ 30',
      'Day rate=₹ 1,234.50',
      'Shortfall days=12',
      'Completed years=6',
      'Required days set by HR=Yes',
      'Notice ends on=31 Dec 2026',
      'Regime=New',
      'Formula=gratuity wage x 15 / 26 x completed years',
    ]);
    expect(workingRows(null)).toEqual([]);
  });

  it('compares amounts as money and names the field in a server message', () => {
    expect(sameAmount('30000.00', 30000)).toBe(true);
    expect(sameAmount('30000.01', 30000)).toBe(false);
    expect(sameAmount('', 30000)).toBe(false);
    expect(fieldMessage('Last working day', 'must be on or after the joining date (2027-01-01)')).toBe(
      'Last working day must be on or after the joining date (1 Jan 2027)'
    );
  });
});
