import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { LetterTemplates } from './LetterTemplates.jsx';
import { letterService } from './letterService.js';
import * as useCanModule from '@shell/screens';

vi.mock('./letterService.js', () => ({
  letterService: {
    types: vi.fn(),
    list: vi.fn(),
    createEditor: vi.fn(),
    update: vi.fn(),
    retire: vi.fn(),
    remove: vi.fn(),
    copy: vi.fn(),
    sample: vi.fn(),
  },
  showFile: vi.fn(),
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn().mockResolvedValue(true),
  errorMsg: vi.fn().mockResolvedValue(true),
}));

const TYPES = [
  {
    type: 'SALARY_REVISION',
    label: 'Salary revision letter',
    fields: [
      { name: 'employee_name', label: 'Employee name', table: false },
      { name: 'salary_table', label: 'Salary table', table: true },
    ],
  },
];

const TEMPLATES = [
  {
    id: 't1',
    name: 'Revision',
    letterType: 'SALARY_REVISION',
    letterTypeLabel: 'Salary revision letter',
    format: 'EDITOR',
    isDefault: true,
    retired: false,
    used: true,
    lastIssuedAt: '2026-12-03T06:00:00Z',
    signatoryName: 'Priya Nair',
    signatoryTitle: 'Head of HR',
    unknownFields: [],
    bodyHtml: '<p>Dear {{employee_name}}</p>',
  },
  {
    id: 't2',
    name: 'Revision (Word)',
    letterType: 'SALARY_REVISION',
    letterTypeLabel: 'Salary revision letter',
    format: 'WORD',
    isDefault: false,
    retired: false,
    used: false,
    unknownFields: ['bogus'],
  },
];

function renderPage(can = () => true) {
  vi.spyOn(useCanModule, 'useCan').mockImplementation(can);
  return render(<LetterTemplates />);
}

describe('LetterTemplates (W-124.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    letterService.types.mockResolvedValue(TYPES);
    letterService.list.mockResolvedValue(TEMPLATES);
  });

  it('lists templates with default, format, signatory and a fix-fields warning; used ones retire, unused delete', async () => {
    renderPage();
    const first = (await screen.findByText('Revision')).closest('tr');
    expect(within(first).getByText('Default')).toBeDefined();
    expect(within(first).getByText('Editor (PDF)')).toBeDefined();
    expect(within(first).getByText('Priya Nair, Head of HR')).toBeDefined();
    expect(within(first).getByText('Retire')).toBeDefined();

    const second = screen.getByText('Revision (Word)').closest('tr');
    expect(within(second).getByText('Word (.docx)')).toBeDefined();
    expect(within(second).getByText('Fix fields')).toBeDefined();
    expect(within(second).getByText('Delete')).toBeDefined();
    expect(within(second).getByText('Make default')).toBeDefined();
  });

  it('Make default sends isDefault and reloads', async () => {
    letterService.update.mockResolvedValue({});
    renderPage();
    fireEvent.click(await screen.findByText('Make default'));
    await waitFor(() => expect(letterService.update).toHaveBeenCalledWith('t2', { isDefault: true }));
    await waitFor(() => expect(letterService.list).toHaveBeenCalledTimes(2));
  });

  it('New template opens the editor with a first draft and saves it', async () => {
    letterService.createEditor.mockResolvedValue({ ...TEMPLATES[0], id: 't3', name: 'New one', unknownFields: [] });
    renderPage();
    fireEvent.click(await screen.findByRole('button', { name: /New template/ }));
    const box = await screen.findByRole('textbox', { name: 'Letter text' });
    expect(box.innerHTML).toContain('{{salary_table}}');
    expect(screen.getByTestId('field-list').textContent).toContain('{{employee_name}} · Employee name');

    fireEvent.change(screen.getByLabelText('Template name'), { target: { value: 'New one' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(letterService.createEditor).toHaveBeenCalled());
    const body = letterService.createEditor.mock.calls[0][0];
    expect(body).toMatchObject({ name: 'New one', letterType: 'SALARY_REVISION', marginTopMm: 40, marginBottomMm: 25 });
    expect(body.bodyHtml).toContain('{{new_ctc}}');
  });

  it('without the manage action the page is not shown and nothing is loaded', () => {
    renderPage(() => false);
    expect(screen.queryByText('Letter templates')).toBeNull();
    expect(letterService.list).not.toHaveBeenCalled();
  });
});
