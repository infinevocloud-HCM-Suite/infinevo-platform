import { describe, it, expect, vi, beforeEach } from 'vitest';
import { apiClient } from '@shared/api/client';
import { exitService } from './exitService.js';

vi.mock('@shared/api/client', () => ({
  apiClient: { get: vi.fn(), post: vi.fn(), put: vi.fn() },
}));

describe('exitService (W-103 §9)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    apiClient.get.mockResolvedValue({ data: { id: 'x1' } });
    apiClient.post.mockResolvedValue({ data: { id: 'x1' } });
    apiClient.put.mockResolvedValue({ data: { id: 'x1' } });
  });

  it('lists open, due or all exits and answers a plain array', async () => {
    apiClient.get.mockResolvedValue({ data: [{ id: 'x1' }] });
    expect(await exitService.list()).toEqual([{ id: 'x1' }]);
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/hrms/exits', { params: { open: true } });
    await exitService.list('due');
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/hrms/exits', { params: { due: true } });
    await exitService.list('all');
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/hrms/exits', { params: {} });
    apiClient.get.mockResolvedValue({ data: null });
    expect(await exitService.list('all')).toEqual([]);
  });

  it('maps every HR endpoint and answers the record itself', async () => {
    expect(await exitService.get('x 1')).toEqual({ id: 'x1' });
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/hrms/exits/x%201');
    await exitService.record({ employeeId: 'e1' });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/hrms/exits', { employeeId: 'e1' });
    await exitService.update('x1', { lastWorkingDay: '2026-12-31' });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/hrms/exits/x1', { lastWorkingDay: '2026-12-31' });
    await exitService.agree('x1', { note: 'ok' });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/hrms/exits/x1/agree', { note: 'ok' });
    await exitService.confirm('x1');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/hrms/exits/x1/confirm', {});
    await exitService.cancel('x1', 'Mistake');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/hrms/exits/x1/cancel', { reason: 'Mistake' });
    await exitService.markLeft('x1');
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/hrms/exits/x1/mark-left');
    await exitService.updateClearance('x1', 'c1', 'WAIVED', 'Lost');
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/hrms/exits/x1/clearance/c1', { status: 'WAIVED', note: 'Lost' });
    await exitService.letter('x1', 'experience');
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/hrms/exits/x1/letters/experience');
  });

  it("maps the employee's own endpoints and the settings", async () => {
    await exitService.mine();
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/me/exit');
    await exitService.resign({ lastWorkingDay: '2026-12-10' });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/me/exit', { lastWorkingDay: '2026-12-10' });
    await exitService.withdraw();
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/me/exit/withdraw');
    await exitService.ownLetter('relieving');
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/me/exit/letters/relieving');
    await exitService.settings();
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/hrms/exit-settings');
    await exitService.saveSettings({ signatoryTitle: 'HR' });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/hrms/exit-settings', { signatoryTitle: 'HR' });
    apiClient.get.mockResolvedValue({ data: [{ id: 'i1' }] });
    expect(await exitService.items()).toEqual([{ id: 'i1' }]);
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/hrms/exit-settings/items');
    await exitService.createItem({ title: 'Laptop' });
    expect(apiClient.post).toHaveBeenLastCalledWith('/v1/hrms/exit-settings/items', { title: 'Laptop' });
    await exitService.updateItem('i1', { active: false });
    expect(apiClient.put).toHaveBeenLastCalledWith('/v1/hrms/exit-settings/items/i1', { active: false });
  });
});
