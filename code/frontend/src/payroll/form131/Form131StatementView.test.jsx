import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, within } from '@testing-library/react';
import { Form131StatementView } from './Form131StatementView';

const statement = (over = {}) => ({
  form: '131',
  title: 'FORM NO. 131',
  titleNote:
    'Statement by the deductor in the Form 131 layout. The certificate issued from TRACES is the one to file with',
  financialYear: '2026-2027',
  quarter: 'Q3',
  periodFrom: '2026-10-01',
  periodTo: '2026-12-31',
  dueDate: '2027-02-15',
  final: false,
  draftReasons: ['Form 140 for Q3 is not marked filed', '500.00 of TDS is not covered by a challan'],
  deductor: {
    name: 'Infinevo Test Co',
    tan: 'BLRI12345E',
    pan: 'AAACI1234F',
    tdsCircle: 'Bengaluru',
    signatoryName: 'Asha Rao',
    signatoryParentName: 'R Rao',
    signatoryDesignation: 'Director',
  },
  deductee: {
    payeeId: 'p1',
    name: 'Acme Consulting LLP',
    pan: null,
    panStatus: 'MISSING',
    address: null,
    paymentKinds: ['Professional fees'],
  },
  summary: {
    quarter: 'Q3',
    tokenNumber: null,
    filedOn: null,
    amountPaid: '50000.00',
    tdsDeducted: '10000.00',
    tdsDeposited: '9500.00',
    notCovered: '500.00',
  },
  rows: [
    {
      deductionId: 'd1',
      deductionDate: '2026-10-15',
      invoiceNumber: 'INV-7',
      kindName: 'Professional fees',
      amount: '50000.00',
      ratePercent: '20.00',
      tdsAmount: '10000.00',
      reason: 'No PAN: 20%',
      certificateNumber: null,
      catchUp: false,
      tdsDeposited: '9500.00',
      notCovered: '500.00',
      challans: [
        { bsrCode: '0510304', tenderDate: '2026-11-07', challanSerialNo: '12', amountCovered: '6000.00' },
        { bsrCode: '0510304', tenderDate: '2026-12-07', challanSerialNo: '19', amountCovered: '3500.00' },
      ],
    },
  ],
  generatedAt: '2026-12-06T10:00:00Z',
  ...over,
});

describe('Form131StatementView (W-125.11)', () => {
  afterEach(() => vi.restoreAllMocks());

  it('shows the title note and a Draft banner listing each reason', () => {
    render(<Form131StatementView statement={statement()} />);
    expect(screen.getByTestId('form131-title-note').textContent).toMatch(/TRACES is the one to file with/);
    const banner = screen.getByTestId('form131-draft-banner');
    expect(within(banner).getByText('Draft — not final')).toBeTruthy();
    expect(within(banner).getByText('Form 140 for Q3 is not marked filed')).toBeTruthy();
    expect(within(banner).getByText('500.00 of TDS is not covered by a challan')).toBeTruthy();
    expect(screen.getByText('PAN not available')).toBeTruthy();
  });

  it('shows no draft banner when the statement is final', () => {
    render(<Form131StatementView statement={statement({ final: true, draftReasons: [] })} />);
    expect(screen.queryByTestId('form131-draft-banner')).toBeNull();
    expect(screen.getByText('Final')).toBeTruthy();
  });

  it('shows each challan of a deduction split across two challans', () => {
    render(<Form131StatementView statement={statement()} />);
    const lines = screen.getAllByTestId('form131-challan-line');
    expect(lines).toHaveLength(2);
    expect(lines[0].textContent).toContain('12');
    expect(lines[1].textContent).toContain('19');
  });

  it('Print calls window.print', () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => {});
    render(<Form131StatementView statement={statement()} />);
    fireEvent.click(screen.getByRole('button', { name: /print/i }));
    expect(print).toHaveBeenCalledTimes(1);
  });
});
