import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import dayjs from 'dayjs';
import * as useCanModule from '@shell/screens';
import { Form24QPage, quarterOf } from './Form24QPage';
import { form24QService, saveFile } from './form24QService';

vi.mock('./form24QService', () => ({
  form24QService: {
    listChallans: vi.fn(),
    getAnnexure1Preview: vi.fn(),
    returns: vi.fn(),
    exportAnnexure1: vi.fn(),
    exportAnnexure2: vi.fn(),
    markFiled: vi.fn(),
    reopen: vi.fn(),
    deleteChallan: vi.fn(),
    candidates: vi.fn(),
    allocate: vi.fn(),
    getForm140Preview: vi.fn(),
    exportForm140: vi.fn(),
  },
  saveFile: vi.fn(),
}));

const challan = {
  id: 'c1',
  financialYear: '2026-2027',
  quarter: 'Q3',
  bsrCode: '0510304',
  challanSerialNo: '12',
  tenderDate: '2026-11-07',
  allocatableAmount: '1500.00',
  totalAmount: '1500.00',
  allocatedAmount: '1000.00',
  allocationStatus: 'PARTIAL',
  filed: false,
};
const preview = (problems) => ({
  totalTdsDeducted: '1500.00',
  totalTdsDeposited: '1000.00',
  unallocatedTds: '500.00',
  missingPanCount: 1,
  portalFileProblems: problems,
});

const renderPage = () =>
  render(
    <MemoryRouter>
      <Form24QPage />
    </MemoryRouter>,
  );

describe('Form24QPage (W-89)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    form24QService.listChallans.mockResolvedValue([challan]);
    form24QService.returns.mockResolvedValue([]);
  });

  it('opens on the quarter today is in', () => {
    expect(quarterOf(dayjs('2026-05-10'))).toBe('Q1');
    expect(quarterOf(dayjs('2026-11-25'))).toBe('Q3');
    expect(quarterOf(dayjs('2027-02-01'))).toBe('Q4');
  });

  it('shows the challan status and every problem, and keeps the portal file off until they are fixed', async () => {
    form24QService.getAnnexure1Preview.mockResolvedValue(preview(['Allocate the remaining 500.00 of TDS']));
    renderPage();
    await waitFor(() => expect(screen.getByTestId('status-c1').textContent).toBe('Partly allocated'));
    expect(screen.getByTestId('portal-problems').textContent).toContain('Allocate the remaining 500.00');
    expect(screen.getByTestId('btn-txt').disabled).toBe(true);
    expect(screen.getByText('Not yet covered')).toBeDefined();
  });

  it('downloads the Form 138 file when nothing is in the way', async () => {
    form24QService.getAnnexure1Preview.mockResolvedValue(preview([]));
    const blob = new Blob(['FH']);
    form24QService.exportAnnexure1.mockResolvedValue(blob);
    renderPage();
    await waitFor(() => expect(screen.getByTestId('btn-txt').disabled).toBe(false));
    fireEvent.click(screen.getByTestId('btn-txt'));
    await waitFor(() => expect(saveFile).toHaveBeenCalled());
    expect(saveFile.mock.calls[0][1]).toMatch(/_Form138\.txt$/);
  });

  it('a filed quarter shows its token and locks recording', async () => {
    form24QService.getAnnexure1Preview.mockResolvedValue(preview([]));
    form24QService.returns.mockResolvedValue([
      { quarter: quarterOf(), tokenNumber: '123456789012345', filedOn: '2026-10-30' },
    ]);
    renderPage();
    await waitFor(() => expect(screen.getByTestId('quarter-filed').textContent).toContain('123456789012345'));
    expect(screen.getByTestId('btn-add-challan').disabled).toBe(true);
    expect(screen.queryByTestId('btn-mark-filed')).toBeNull();
  });

  it('marking filed needs the 15-digit token', async () => {
    form24QService.getAnnexure1Preview.mockResolvedValue(preview([]));
    form24QService.markFiled.mockResolvedValue({});
    renderPage();
    await waitFor(() => expect(screen.getByTestId('btn-mark-filed')).toBeDefined());
    fireEvent.click(screen.getByTestId('btn-mark-filed'));
    const confirm = await screen.findByTestId('btn-confirm-filed');
    expect(confirm.disabled).toBe(true);
    fireEvent.change(screen.getByLabelText('Token number'), { target: { value: '1234-5678 9012345' } });
    expect(confirm.disabled).toBe(false);
    fireEvent.click(confirm);
    await waitFor(() =>
      expect(form24QService.markFiled).toHaveBeenCalledWith(
        expect.any(String),
        quarterOf(),
        '123456789012345',
        expect.any(String),
      ),
    );
  });

  it('hides the officer actions from someone who can only view', async () => {
    useCanModule.useCan.mockReturnValue(false);
    form24QService.getAnnexure1Preview.mockResolvedValue(preview(['Fill in: Deductor email']));
    renderPage();
    await waitFor(() => expect(screen.getByTestId('status-c1')).toBeDefined());
    expect(screen.queryByTestId('btn-add-challan')).toBeNull();
    expect(screen.queryByTestId('btn-allocate-c1')).toBeNull();
    // No empty column and no link to a settings screen they cannot open.
    expect(screen.queryByText('Actions')).toBeNull();
    expect(screen.queryByText('Deductor details')).toBeNull();
  });

  describe('Form 140 (W-125.10)', () => {
    const LAYOUT = 'Protean has not yet published the Form 140 file layout; the portal file will be made when it is';
    const preview140 = {
      form: '140',
      financialYear: '2026-2027',
      quarter: 'Q3',
      challans: [],
      rows: [
        {
          deductionId: 'd1',
          invoiceNumber: 'INV-7',
          payeeName: 'Ravi Consulting',
          pan: 'ABCDE1234F',
          kindName: 'Professional fees',
          oldSection: '194J(b)',
          deductionDate: '2026-10-12',
          amountPaid: '50000.00',
          ratePercent: '10',
          tdsDeducted: '5000.00',
          tdsDeposited: '0',
          reason: 'Rate for professional fees',
          challanSerial: 0,
        },
      ],
      totals: {
        bills: 1,
        amountPaid: '50000.00',
        tdsDeducted: '5000.00',
        covered: '0',
        notCovered: '5000.00',
        payeesWithoutPan: 0,
        challanTotal: '0',
      },
      filed: false,
      portalFileProblems: ['Allocate the remaining 5000.00 of TDS', LAYOUT],
    };

    const switchTo140 = async () => {
      form24QService.getAnnexure1Preview.mockResolvedValue(preview([]));
      form24QService.getForm140Preview.mockResolvedValue(preview140);
      renderPage();
      await waitFor(() => expect(screen.getByTestId('status-c1')).toBeDefined());
      fireEvent.click(screen.getByText('Form 140 (consultants and contractors)'));
      await waitFor(() => expect(screen.getByText('Ravi Consulting')).toBeDefined());
    };

    it('opens on Form 138 and calls nothing for Form 140', async () => {
      form24QService.getAnnexure1Preview.mockResolvedValue(preview([]));
      renderPage();
      await waitFor(() => expect(screen.getByTestId('status-c1')).toBeDefined());
      expect(form24QService.getForm140Preview).not.toHaveBeenCalled();
      expect(form24QService.listChallans).toHaveBeenCalledWith(expect.any(String), quarterOf());
      expect(form24QService.returns).toHaveBeenCalledWith(expect.any(String));
      expect(screen.getByTestId('btn-txt')).toBeDefined();
    });

    it('the switch loads Form 140 challans, filed quarters and statement with form=140', async () => {
      await switchTo140();
      expect(form24QService.listChallans).toHaveBeenLastCalledWith(expect.any(String), quarterOf(), '140');
      expect(form24QService.returns).toHaveBeenLastCalledWith(expect.any(String), '140');
      expect(form24QService.getForm140Preview).toHaveBeenCalledWith(expect.any(String), quarterOf());
      expect(screen.getByText('Not covered')).toBeDefined();
      expect(screen.getByText('Payees without PAN')).toBeDefined();
      expect(screen.getByTestId('portal-problems').textContent).toContain('Allocate the remaining 5000.00');
      // The Form 138 buttons are gone.
      expect(screen.queryByTestId('btn-txt')).toBeNull();
      expect(screen.queryByTestId('btn-a2')).toBeNull();
    });

    it('keeps the portal file off with Protean\'s layout as the reason, and downloads the statement CSV', async () => {
      form24QService.exportForm140.mockResolvedValue(new Blob(['csv']));
      await switchTo140();
      expect(screen.getByTestId('btn-txt-140').disabled).toBe(true);
      expect(screen.getByTestId('portal-file-reason').textContent).toBe(LAYOUT);
      fireEvent.click(screen.getByTestId('btn-csv-140'));
      await waitFor(() => expect(saveFile).toHaveBeenCalled());
      expect(form24QService.exportForm140).toHaveBeenCalledWith(expect.any(String), quarterOf(), 'CSV');
      expect(saveFile.mock.calls[0][1]).toMatch(/^Form140_\d{4}-\d{4}_Q[1-4]_Statement\.csv$/);
    });

    it('marks a Form 140 quarter filed and reopens it with form=140', async () => {
      form24QService.markFiled.mockResolvedValue({});
      await switchTo140();
      fireEvent.click(screen.getByTestId('btn-mark-filed'));
      fireEvent.change(await screen.findByLabelText('Token number'), { target: { value: '123456789012345' } });
      fireEvent.click(screen.getByTestId('btn-confirm-filed'));
      await waitFor(() =>
        expect(form24QService.markFiled).toHaveBeenCalledWith(
          expect.any(String),
          quarterOf(),
          '123456789012345',
          expect.any(String),
          '140',
        ),
      );
    });

    it('a filed Form 140 quarter reopens with form=140', async () => {
      form24QService.returns.mockImplementation(async (_fy, form) =>
        form === '140' ? [{ quarter: quarterOf(), tokenNumber: '999999999999999', filedOn: '2026-10-30', form: '140' }] : [],
      );
      form24QService.reopen.mockResolvedValue();
      await switchTo140();
      await waitFor(() => expect(screen.getByTestId('quarter-filed').textContent).toContain('999999999999999'));
      fireEvent.click(screen.getByTestId('btn-reopen'));
      fireEvent.click(await screen.findByRole('button', { name: /^OK$/i }));
      await waitFor(() => expect(form24QService.reopen).toHaveBeenCalledWith(expect.any(String), quarterOf(), '140'));
    });
  });
});
