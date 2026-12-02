import { describe, it, expect, vi, beforeEach } from 'vitest';
import { configure, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { ExitLetterPage, ExitLetterView } from './ExitLetter.jsx';
import { exitService } from './exitService.js';
import { LETTER } from './exitFixtures.js';

configure({ asyncUtilTimeout: 20000 });

const can = { value: true };
vi.mock('@shell/screens', () => ({
  useCan: () => can.value,
  NotEntitled: () => <div>Not entitled</div>,
}));

vi.mock('./exitService.js', () => ({
  exitService: { letter: vi.fn() },
}));

const renderPage = () =>
  render(
    <MemoryRouter initialEntries={['/hrms/exits/exit-1/letters/experience']}>
      <Routes>
        <Route path="/hrms/exits/:id/letters/:kind" element={<ExitLetterPage />} />
      </Routes>
    </MemoryRouter>
  );

describe('ExitLetter (W-103.5)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    can.value = true;
  });

  it('lays out the letter: company, date, addressee, paragraphs and signatory', () => {
    render(<ExitLetterView letter={LETTER} />);
    expect(screen.getByText('Acme Pvt Ltd')).toBeDefined();
    expect(screen.getByText('Pune, Maharashtra 411001')).toBeDefined();
    expect(screen.getByText('EXPERIENCE CERTIFICATE')).toBeDefined();
    expect(screen.getByText('Date: 10 Dec 2026')).toBeDefined();
    expect(screen.getByText('TO WHOM IT MAY CONCERN')).toBeDefined();
    expect(screen.getByText(/sincere and hard-working/)).toBeDefined();
    expect(screen.getByText('For Acme Pvt Ltd')).toBeDefined();
    expect(screen.getByText('Neha Shah')).toBeDefined();
    expect(screen.getByText('HR Manager')).toBeDefined();
  });

  it('a relieving letter shows the recipient, subject and salutation; no name line when none is set', () => {
    render(
      <ExitLetterView
        letter={{
          ...LETTER,
          kind: 'RELIEVING',
          title: null,
          addressee: null,
          recipient: ['Asha Rao', 'Employee No. E-001'],
          subject: 'Relieving letter',
          salutation: 'Dear Asha,',
          signatoryName: null,
          signatoryTitle: 'HR',
        }}
      />
    );
    expect(screen.getByText('Employee No. E-001')).toBeDefined();
    expect(screen.getByText('Subject: Relieving letter')).toBeDefined();
    expect(screen.getByText('Dear Asha,')).toBeDefined();
    expect(screen.queryByText('Neha Shah')).toBeNull();
    expect(screen.getByText('HR')).toBeDefined();
  });

  it('the page loads the letter and prints it', async () => {
    exitService.letter.mockResolvedValue(LETTER);
    const print = vi.spyOn(window, 'print').mockImplementation(() => {});
    renderPage();
    await waitFor(() => expect(screen.getByTestId('exit-letter')).toBeDefined());
    expect(exitService.letter).toHaveBeenCalledWith('exit-1', 'experience');
    fireEvent.click(screen.getByRole('button', { name: /Print or save as PDF/ }));
    expect(print).toHaveBeenCalled();
    print.mockRestore();
  });

  it('a letter not ready yet shows the reason; without manage the page is refused', async () => {
    exitService.letter.mockRejectedValue({ status: 409, message: 'The relieving letter is ready once the final settlement is paid.' });
    const { unmount } = renderPage();
    await waitFor(() =>
      expect(screen.getByTestId('letter-not-ready').textContent).toContain('ready once the final settlement is paid')
    );
    unmount();
    can.value = false;
    renderPage();
    expect(screen.getByText('Not entitled')).toBeDefined();
  });
});
