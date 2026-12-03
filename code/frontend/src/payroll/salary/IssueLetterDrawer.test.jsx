import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { IssueLetterDrawer } from './IssueLetterDrawer.jsx';
import { letterService, showFile } from '@core/letters/letterService.js';

vi.mock('@core/letters/letterService.js', () => ({
  letterService: { list: vi.fn(), issued: vi.fn(), issue: vi.fn(), previewLetter: vi.fn(), send: vi.fn(), link: vi.fn() },
  showFile: vi.fn(),
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn().mockResolvedValue(true),
  errorMsg: vi.fn().mockResolvedValue(true),
}));

const VERSION = { id: 'v-2026', effectiveFrom: '2026-04-01' };
const TEMPLATES = [
  { id: 't-word', name: 'Word one', format: 'WORD', isDefault: false, retired: false, unknownFields: [] },
  {
    id: 't-pdf',
    name: 'Revision',
    format: 'EDITOR',
    isDefault: true,
    retired: false,
    signatoryName: 'Priya Nair',
    signatoryTitle: 'Head of HR',
    unknownFields: [],
  },
];
const LETTER = {
  id: 'l1',
  fileName: 'Salary revision 2026-04-01 - P021 Asha Verma.pdf',
  issuedAt: '2026-12-03T06:00:00Z',
  signatoryName: 'Ravi Rao',
  signatoryTitle: 'Head of HR',
  emailedAt: null,
};

function renderDrawer() {
  return render(
    <MemoryRouter>
      <IssueLetterDrawer open version={VERSION} onClose={() => {}} />
    </MemoryRouter>
  );
}

describe('IssueLetterDrawer (W-124.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    letterService.list.mockResolvedValue(TEMPLATES);
    letterService.issued.mockResolvedValue([]);
  });

  it('preselects the default template and its signatory; Issue sends the changed signatory and lists the letter', async () => {
    letterService.issue.mockResolvedValue(LETTER);
    renderDrawer();
    await waitFor(() => expect(screen.getByLabelText('Signatory name').value).toBe('Priya Nair'));
    expect(screen.getByText('Revision (default) · PDF')).toBeDefined();

    fireEvent.change(screen.getByLabelText('Signatory name'), { target: { value: 'Ravi Rao' } });
    letterService.issued.mockResolvedValue([LETTER]);
    fireEvent.click(screen.getByRole('button', { name: /Issue letter/ }));

    await waitFor(() =>
      expect(letterService.issue).toHaveBeenCalledWith({
        templateId: 't-pdf',
        letterType: 'SALARY_REVISION',
        subjectId: 'v-2026',
        signatoryName: 'Ravi Rao',
        signatoryTitle: 'Head of HR',
      })
    );
    expect(await screen.findByText(LETTER.fileName)).toBeDefined();
    expect(screen.getByText('Not sent')).toBeDefined();
  });

  it('Preview shows the file without issuing', async () => {
    const file = { blob: new Blob(['%PDF']), fileName: 'x.pdf' };
    letterService.previewLetter.mockResolvedValue(file);
    renderDrawer();
    await waitFor(() => expect(screen.getByLabelText('Signatory name').value).toBe('Priya Nair'));
    fireEvent.click(screen.getByRole('button', { name: /Preview/ }));
    await waitFor(() => expect(showFile).toHaveBeenCalledWith(file));
    expect(letterService.issue).not.toHaveBeenCalled();
  });

  it('Send emails an issued letter after confirming', async () => {
    letterService.issued.mockResolvedValue([LETTER]);
    letterService.send.mockResolvedValue({ ...LETTER, emailedAt: '2026-12-03T07:00:00Z' });
    renderDrawer();
    fireEvent.click(await screen.findByRole('button', { name: /Send/ }));
    fireEvent.click(await screen.findByRole('button', { name: 'OK' }));
    await waitFor(() => expect(letterService.send).toHaveBeenCalledWith('l1'));
  });

  it('with no template it points to Settings', async () => {
    letterService.list.mockResolvedValue([]);
    renderDrawer();
    expect(await screen.findByText('There is no salary revision letter template yet')).toBeDefined();
    expect(screen.getByRole('link', { name: /Letter templates/ }).getAttribute('href')).toBe('/settings/letter-templates');
  });
});
