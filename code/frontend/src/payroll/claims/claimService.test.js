import { describe, it, expect, vi, beforeEach } from 'vitest';
import { claimService } from './claimService';
import { apiClient } from '@shared/api/client';

vi.mock('@shared/api/client', () => ({
  apiClient: {
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
  },
}));

const envelope = (data) => ({ data: { status: 'OK', message: 'done', data } });

describe('claimService (W-47.4 §7)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('components reads the claimable list and unwraps data.data', async () => {
    const rows = [{ id: 'c1', code: 'FUEL', name: 'Fuel', max_limit: 2000 }];
    apiClient.get.mockResolvedValueOnce(envelope(rows));

    await expect(claimService.components()).resolves.toEqual(rows);
    expect(apiClient.get).toHaveBeenCalledWith('/v1/me/reimbursement-claims/components');
  });

  it('submit posts the body to /v1/me/reimbursement-claims and unwraps data.data', async () => {
    const body = { reimbursement_id: 'c1', requested_amount: '2500.00', bill_date: '2026-09-30' };
    apiClient.post.mockResolvedValueOnce(envelope({ id: 'claim-1', status: 'SUBMITTED' }));

    await expect(claimService.submit(body)).resolves.toEqual({ id: 'claim-1', status: 'SUBMITTED' });
    expect(apiClient.post).toHaveBeenCalledWith('/v1/me/reimbursement-claims', body);
  });

  it('listOwn and getOwn read the employee paths and unwrap data.data', async () => {
    apiClient.get.mockResolvedValueOnce(envelope([{ id: 'claim-1' }]));
    await expect(claimService.listOwn()).resolves.toEqual([{ id: 'claim-1' }]);
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/me/reimbursement-claims');

    apiClient.get.mockResolvedValueOnce(envelope({ id: 'claim-1' }));
    await expect(claimService.getOwn('claim-1')).resolves.toEqual({ id: 'claim-1' });
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/me/reimbursement-claims/claim-1');
  });

  it('list sends only the filters given and returns the Page from data.data', async () => {
    const page = { content: [{ id: 'claim-1' }], totalElements: 1 };
    apiClient.get.mockResolvedValueOnce(envelope(page));

    const res = await claimService.list({
      employeeId: 'emp-1',
      status: 'APPROVED',
      from: '2026-09-01',
      to: '2026-09-30',
      page: 2,
      size: 25,
    });
    expect(res).toEqual(page);
    expect(apiClient.get).toHaveBeenCalledWith('/v1/payroll/reimbursement-claims', {
      params: { employeeId: 'emp-1', status: 'APPROVED', from: '2026-09-01', to: '2026-09-30', page: 2, size: 25 },
    });

    apiClient.get.mockResolvedValueOnce(envelope(page));
    await claimService.list({ status: undefined, employeeId: '' });
    expect(apiClient.get).toHaveBeenLastCalledWith('/v1/payroll/reimbursement-claims', {
      params: { page: 0, size: 25 },
    });
  });

  it('get reads the officer path and unwraps data.data', async () => {
    apiClient.get.mockResolvedValueOnce(envelope({ id: 'claim-9' }));
    await expect(claimService.get('claim-9')).resolves.toEqual({ id: 'claim-9' });
    expect(apiClient.get).toHaveBeenCalledWith('/v1/payroll/reimbursement-claims/claim-9');
  });

  it('searchEmployees reads the bare Page of core employees (no envelope)', async () => {
    const content = [{ id: 'e1', firstName: 'Asha', lastName: 'Rao', employeeNumber: 'E01' }];
    apiClient.get.mockResolvedValueOnce({ data: { content, totalElements: 1 } });

    await expect(claimService.searchEmployees('As')).resolves.toEqual(content);
    expect(apiClient.get).toHaveBeenCalledWith('/v1/employees', { params: { size: 20, q: 'As' } });
  });

  it('searchEmployees forwards employmentNature when provided', async () => {
    const content = [{ id: 'c1', firstName: 'Meera', lastName: 'Iyer', employeeNumber: 'C-001' }];
    apiClient.get.mockResolvedValueOnce({ data: { content, totalElements: 1 } });

    await expect(claimService.searchEmployees('Me', { employmentNature: 'NON_EMPLOYEE' })).resolves.toEqual(content);
    expect(apiClient.get).toHaveBeenCalledWith('/v1/employees', {
      params: { size: 20, q: 'Me', employmentNature: 'NON_EMPLOYEE' },
    });
  });

  it('getEmployee reads one core employee by id (no envelope)', async () => {
    const emp = { id: 'e1', firstName: 'Asha', lastName: 'Rao', employeeNumber: 'E01' };
    apiClient.get.mockResolvedValueOnce({ data: emp });

    await expect(claimService.getEmployee('e1')).resolves.toEqual(emp);
    expect(apiClient.get).toHaveBeenCalledWith('/v1/employees/e1');
  });

  it('updateOwn and deleteOwn call the employee paths and unwrap data.data', async () => {
    const body = { reimbursement_id: 'c1', requested_amount: '3000.00', bill_date: '2026-10-01' };
    apiClient.put.mockResolvedValueOnce(envelope({ id: 'claim-1', requested_amount: '3000.00' }));
    await expect(claimService.updateOwn('claim-1', body)).resolves.toEqual({ id: 'claim-1', requested_amount: '3000.00' });
    expect(apiClient.put).toHaveBeenCalledWith('/v1/me/reimbursement-claims/claim-1', body);

    apiClient.delete.mockResolvedValueOnce(envelope(null));
    await expect(claimService.deleteOwn('claim-1')).resolves.toBeNull();
    expect(apiClient.delete).toHaveBeenCalledWith('/v1/me/reimbursement-claims/claim-1');
  });

  it('uploadReceipt, getDocument, and receiptLink call the core document endpoints without envelope', async () => {
    const file = new File(['receipt'], 'receipt.pdf', { type: 'application/pdf' });
    apiClient.post.mockResolvedValueOnce({ data: { id: 'doc-1', kind: 'REIMBURSEMENT_RECEIPT' } });

    await expect(claimService.uploadReceipt(file)).resolves.toEqual({
      id: 'doc-1',
      kind: 'REIMBURSEMENT_RECEIPT',
    });
    expect(apiClient.post).toHaveBeenCalledWith(
      '/v1/documents?kind=REIMBURSEMENT_RECEIPT',
      expect.any(FormData),
      { headers: { 'Content-Type': 'multipart/form-data' } }
    );

    apiClient.get.mockResolvedValueOnce({ data: { id: 'doc-1', originalFilename: 'receipt.pdf' } });
    await expect(claimService.getDocument('doc-1')).resolves.toEqual({
      id: 'doc-1',
      originalFilename: 'receipt.pdf',
    });
    expect(apiClient.get).toHaveBeenCalledWith('/v1/documents/doc-1');

    apiClient.get.mockResolvedValueOnce({ data: { url: 'https://blob.example/signed', expiresAt: '2026-12-14T12:00:00Z' } });
    await expect(claimService.receiptLink('doc-1')).resolves.toEqual({
      url: 'https://blob.example/signed',
      expiresAt: '2026-12-14T12:00:00Z',
    });
    expect(apiClient.get).toHaveBeenCalledWith('/v1/documents/doc-1/link');

    apiClient.get.mockResolvedValueOnce({ data: { instanceId: 'appr-1', steps: [] } });
    await expect(claimService.approvalHistory('appr-1')).resolves.toEqual({ instanceId: 'appr-1', steps: [] });
    expect(apiClient.get).toHaveBeenCalledWith('/v1/approvals/appr-1/history');
  });

  it('fetchReceiptBlob fetches signed link, metadata, and file blob', async () => {
    const fakeBlob = new Blob(['img'], { type: 'image/png' });
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce({
      ok: true,
      blob: vi.fn().mockResolvedValueOnce(fakeBlob),
    });
    apiClient.get
      .mockResolvedValueOnce({ data: { url: '/api/v1/documents/download?t=abc' } })
      .mockResolvedValueOnce({ data: { originalFilename: 'bill.png', contentType: 'image/png' } });

    const res = await claimService.fetchReceiptBlob('doc-77');
    expect(res).toEqual({ blob: fakeBlob, filename: 'bill.png', contentType: 'image/png' });
    expect(fetchSpy).toHaveBeenCalledWith('/api/v1/documents/download?t=abc');
    fetchSpy.mockRestore();
  });
});
