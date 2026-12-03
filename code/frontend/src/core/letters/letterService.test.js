import { describe, it, expect, vi, beforeEach } from 'vitest';
import { apiClient } from '@shared/api/client.js';
import { letterService, fileNameOf } from './letterService.js';

vi.mock('@shared/api/client.js', () => ({
  apiClient: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}));

describe('letterService (W-124.4)', () => {
  beforeEach(() => vi.clearAllMocks());

  it('fileNameOf reads the UTF-8 name, then the plain one, then the fallback', () => {
    expect(
      fileNameOf({ headers: { 'content-disposition': "attachment; filename*=UTF-8''Salary%20revision%20-%20P021.pdf" } }, 'x')
    ).toBe('Salary revision - P021.pdf');
    expect(fileNameOf({ headers: { 'content-disposition': 'attachment; filename="a.docx"' } }, 'x')).toBe('a.docx');
    expect(fileNameOf({ headers: {} }, 'Letter.pdf')).toBe('Letter.pdf');
  });

  it('a preview returns the blob and its name', async () => {
    const blob = new Blob(['%PDF'], { type: 'application/pdf' });
    apiClient.post.mockResolvedValue({
      status: 200,
      data: blob,
      headers: { 'content-disposition': 'attachment; filename="Preview.pdf"' },
    });
    const out = await letterService.preview({ letterType: 'SALARY_REVISION', bodyHtml: '<p>x</p>' });
    expect(out).toEqual({ blob, fileName: 'Preview.pdf' });
    expect(apiClient.post.mock.calls[0][0]).toBe('/v1/letter-templates/preview');
    expect(apiClient.post.mock.calls[0][2].responseType).toBe('blob');
  });

  it("a refused preview throws the server's reason, read from the blob", async () => {
    const body = { code: 'VALIDATION_FAILED', message: 'The request was not valid', fieldErrors: { fields: 'no value for bonus' } };
    apiClient.post.mockResolvedValue({ status: 400, data: new Blob([JSON.stringify(body)]), headers: {} });
    await expect(letterService.previewLetter({})).rejects.toMatchObject({
      status: 400,
      fieldErrors: { fields: 'no value for bonus' },
    });
  });

  it('a Word upload sends the file and the fields as multipart, leaving out blanks', async () => {
    apiClient.post.mockResolvedValue({ data: { id: 't1' } });
    const file = new File(['x'], 'revision.docx');
    await letterService.createWord(file, { letterType: 'SALARY_REVISION', name: 'Revision', signatoryName: '' });
    const [url, form] = apiClient.post.mock.calls[0];
    expect(url).toBe('/v1/letter-templates/word');
    expect(form.get('file')).toBe(file);
    expect(form.get('name')).toBe('Revision');
    expect(form.has('signatoryName')).toBe(false);
  });
});
