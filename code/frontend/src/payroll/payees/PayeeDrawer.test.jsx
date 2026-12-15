import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import * as useCanModule from '@shell/screens';
import { PayeeDrawer, ownRateNeedsReason, suggestedRateFor, toPayeeRequest } from './PayeeDrawer.jsx';
import { toCertificateRequest } from './PayeeCertificates.jsx';
import { payeeService, FALLBACK_KINDS } from './payeeService.js';
import { claimService } from '../claims/claimService.js';

vi.mock('./payeeService.js', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    payeeService: {
      list: vi.fn(),
      get: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
      close: vi.fn(),
      reopen: vi.fn(),
      certificates: vi.fn(),
      addCertificate: vi.fn(),
      updateCertificate: vi.fn(),
      retireCertificate: vi.fn(),
      kinds: vi.fn(),
    },
  };
});

vi.mock('../claims/claimService.js', () => ({
  claimService: { searchEmployees: vi.fn(), getEmployee: vi.fn() },
}));

const KINDS = FALLBACK_KINDS.map((k) => ({
  ...k,
  suggested_rate_percent: k.kind_code.startsWith('CONTRACTOR') ? 2 : 10,
}));

const LINKED = {
  id: 'p1',
  payee_type: 'LINKED',
  employee_id: 'e1',
  employee_number: 'C-001',
  name: 'Meera Iyer',
  legal_name: null,
  constitution: 'INDIVIDUAL',
  pan: 'ABCPI1234K',
  pan_status: 'INOPERATIVE',
  pan_inoperative: true,
  default_kind_code: 'PROFESSIONAL_FEES',
  default_kind_name: 'Professional fees',
  own_rate_percent: null,
  company_rate_percent: 10,
  suggested_rate_percent: 10,
  bank: {
    source: 'EMPLOYEE',
    payment_mode: 'BANK_TRANSFER',
    account_holder_name: 'Meera Iyer',
    bank_name: 'HDFC Bank',
    ifsc_code: 'HDFC0001234',
    bank_account_number_masked: 'XXXXXXXX5678',
    bank_account_type: 'SAVINGS',
    transfer_type: 'NEFT',
  },
  status: 'ACTIVE',
  closed_on: null,
  warnings: [],
};

const OUTSIDE = {
  id: 'p2',
  payee_type: 'OUTSIDE',
  employee_id: null,
  name: 'ABC Caterers',
  legal_name: 'ABC Caterers',
  constitution: 'INDIVIDUAL',
  pan: 'AAAFA1234B',
  pan_status: 'VALID',
  pan_inoperative: false,
  default_kind_code: 'CONTRACTOR_INDIVIDUAL',
  default_kind_name: 'Contractor – individual or HUF',
  own_rate_percent: null,
  company_rate_percent: 1,
  suggested_rate_percent: 1,
  bank: {
    source: 'PAYEE',
    payment_mode: 'BANK_TRANSFER',
    bank_account_number_masked: 'XXXXXX4321',
    ifsc_code: 'SBIN0001234',
  },
  status: 'ACTIVE',
  closed_on: null,
  warnings: ['The PAN AAAFA1234B is of a firm (4th letter F), not an individual'],
};

async function pick(label, option) {
  fireEvent.mouseDown(screen.getByRole('combobox', { name: label }));
  const items = await screen.findAllByText(option, { selector: '.ant-select-item-option-content' });
  fireEvent.click(items[items.length - 1]);
}

const renderDrawer = (props = {}) =>
  render(<PayeeDrawer open payeeId={null} onClose={() => {}} onSaved={() => {}} {...props} />);

describe('PayeeDrawer (W-125.6)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(true);
    payeeService.kinds.mockResolvedValue(KINDS);
    payeeService.certificates.mockResolvedValue([]);
    claimService.searchEmployees.mockResolvedValue([
      { id: 'e1', firstName: 'Meera', lastName: 'Iyer', employeeNumber: 'C-001' },
    ]);
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('a new outside payee has its own name, PAN (upper-cased) and bank, and saves them', async () => {
    payeeService.create.mockResolvedValue({ ...OUTSIDE, id: 'p9' });
    const onSaved = vi.fn();
    renderDrawer({ onSaved });

    fireEvent.change(await screen.findByLabelText('Legal name'), { target: { value: 'ABC Caterers' } });
    await pick('Constitution', 'Firm');
    fireEvent.change(screen.getByLabelText('PAN'), { target: { value: 'aaafa1234b' } });
    expect(screen.getByLabelText('PAN').value).toBe('AAAFA1234B');
    await pick('Payment kind', 'Contractor – firm, company or other');
    fireEvent.change(screen.getByLabelText('IFSC'), { target: { value: 'sbin0001234' } });
    fireEvent.change(screen.getByLabelText('Account number'), { target: { value: '1234 5678 9012' } });

    fireEvent.click(screen.getByTestId('btn-save-payee'));

    await waitFor(() => expect(payeeService.create).toHaveBeenCalledTimes(1));
    const body = payeeService.create.mock.calls[0][0];
    expect(body).toMatchObject({
      payee_type: 'OUTSIDE',
      legal_name: 'ABC Caterers',
      constitution: 'FIRM',
      pan: 'AAAFA1234B',
      default_kind_code: 'CONTRACTOR_OTHER',
      ifsc_code: 'SBIN0001234',
      bank_account_number: '123456789012',
      pan_inoperative: false,
    });
    expect(body).not.toHaveProperty('employee_id');
    await waitFor(() => expect(onSaved).toHaveBeenCalledWith(expect.objectContaining({ id: 'p9' })));
  });

  it('a new linked person has no name, PAN or bank boxes; the bank is from the employee record', async () => {
    payeeService.create.mockResolvedValue(LINKED);
    renderDrawer();

    fireEvent.click(await screen.findByText('Linked person'));
    await waitFor(() => expect(screen.queryByLabelText('Legal name')).toBeNull());
    expect(screen.queryByLabelText('PAN')).toBeNull();
    expect(screen.queryByLabelText('Account number')).toBeNull();
    expect(screen.getByText('From the employee record')).toBeDefined();

    await pick('Person', 'C-001 — Meera Iyer');
    expect(claimService.searchEmployees).toHaveBeenCalledWith('', { employmentNature: 'NON_EMPLOYEE' });
    await pick('Payment kind', 'Professional fees');
    fireEvent.click(screen.getByLabelText('PAN not linked with Aadhaar'));
    fireEvent.click(screen.getByTestId('btn-save-payee'));

    await waitFor(() => expect(payeeService.create).toHaveBeenCalledTimes(1));
    const body = payeeService.create.mock.calls[0][0];
    expect(body).toEqual({
      payee_type: 'LINKED',
      employee_id: 'e1',
      constitution: 'INDIVIDUAL',
      pan_inoperative: true,
      default_kind_code: 'PROFESSIONAL_FEES',
      own_rate_percent: null,
      own_rate_reason: null,
      fee_basis: null,
      fee_rate: null,
    });
  });

  it('a person the server refuses shows its message against the person', async () => {
    payeeService.create.mockRejectedValue({
      status: 400,
      code: 'VALIDATION_FAILED',
      message: 'Validation failed',
      fieldErrors: { employee_id: "This person's type is permanent and is paid through the pay run" },
    });
    renderDrawer();
    fireEvent.click(await screen.findByText('Linked person'));
    await pick('Person', 'C-001 — Meera Iyer');
    expect(claimService.searchEmployees).toHaveBeenCalledWith('', { employmentNature: 'NON_EMPLOYEE' });
    await pick('Payment kind', 'Professional fees');
    fireEvent.click(screen.getByTestId('btn-save-payee'));

    expect(await screen.findByText("This person's type is permanent and is paid through the pay run")).toBeDefined();
  });

  it('a saved linked payee shows the employee PAN, its status tag and the masked bank', async () => {
    payeeService.get.mockResolvedValue(LINKED);
    renderDrawer({ payeeId: 'p1' });

    expect(await screen.findByTestId('linked-pan')).toHaveProperty('textContent', 'ABCPI1234K');
    expect(screen.getAllByText('PAN inoperative').length).toBeGreaterThan(0);
    expect(screen.getByTestId('linked-person').textContent).toBe('C-001 — Meera Iyer');
    const bank = screen.getByTestId('employee-bank');
    expect(within(bank).getByText('XXXXXXXX5678')).toBeDefined();
    expect(screen.getByLabelText('PAN not linked with Aadhaar').checked).toBe(true);
  });

  it('an own rate below the suggestion warns and asks for a reason before saving', async () => {
    payeeService.get.mockResolvedValue(LINKED);
    payeeService.update.mockResolvedValue({ ...LINKED, own_rate_percent: 5, own_rate_reason: 'Lower-rate agreement' });
    renderDrawer({ payeeId: 'p1' });

    const rate = await screen.findByLabelText('Own TDS rate');
    expect(screen.queryByTestId('own-rate-warning')).toBeNull();
    fireEvent.change(rate, { target: { value: '5' } });

    expect(await screen.findByTestId('own-rate-warning')).toBeDefined();
    expect(screen.getByText(/5\.00% is below the suggested 10\.00%/)).toBeDefined();

    fireEvent.click(screen.getByTestId('btn-save-payee'));
    expect(await screen.findByText('Give the reason for the lower rate')).toBeDefined();
    expect(payeeService.update).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText('Reason for the lower rate'), { target: { value: 'Lower-rate agreement' } });
    fireEvent.click(screen.getByTestId('btn-save-payee'));
    await waitFor(() => expect(payeeService.update).toHaveBeenCalledTimes(1));
    expect(payeeService.update.mock.calls[0][0]).toBe('p1');
    expect(payeeService.update.mock.calls[0][1]).toMatchObject({
      payee_type: 'LINKED',
      own_rate_percent: '5',
      own_rate_reason: 'Lower-rate agreement',
    });
  });

  it('a saved outside payee shows its warnings; an empty account number box keeps the saved one', async () => {
    payeeService.get.mockResolvedValue(OUTSIDE);
    payeeService.update.mockResolvedValue(OUTSIDE);
    renderDrawer({ payeeId: 'p2' });

    expect(await screen.findByTestId('payee-warnings')).toBeDefined();
    expect(screen.getByText(/4th letter F/)).toBeDefined();
    expect(screen.getByText('Saved: XXXXXX4321. Leave empty to keep it.')).toBeDefined();

    fireEvent.click(screen.getByTestId('btn-save-payee'));
    await waitFor(() => expect(payeeService.update).toHaveBeenCalledTimes(1));
    expect(payeeService.update.mock.calls[0][1].bank_account_number).toBeNull();
    expect(payeeService.update.mock.calls[0][1].pan).toBe('AAAFA1234B');
  });

  it('adds a lower-deduction certificate on the Certificates tab', async () => {
    payeeService.get.mockResolvedValue(OUTSIDE);
    payeeService.addCertificate.mockResolvedValue({ id: 'c1' });
    renderDrawer({ payeeId: 'p2' });

    fireEvent.click(await screen.findByText('Certificates'));
    fireEvent.click(await screen.findByTestId('btn-add-certificate'));

    fireEvent.change(await screen.findByLabelText('Certificate number'), { target: { value: 'LDC-2026-001' } });
    await pick('Certificate payment kind', 'Contractor – firm, company or other');
    fireEvent.change(screen.getByLabelText('Certificate rate'), { target: { value: '0.5' } });
    fireEvent.change(screen.getByLabelText('Valid from'), { target: { value: '2026-04-01' } });
    fireEvent.change(screen.getByLabelText('Valid to'), { target: { value: '2027-03-31' } });
    fireEvent.change(screen.getByLabelText('Amount limit'), { target: { value: '500000' } });
    fireEvent.click(screen.getByTestId('btn-save-certificate'));

    await waitFor(() => expect(payeeService.addCertificate).toHaveBeenCalledTimes(1));
    expect(payeeService.addCertificate).toHaveBeenCalledWith('p2', {
      certificate_number: 'LDC-2026-001',
      kind_code: 'CONTRACTOR_OTHER',
      rate_percent: '0.5',
      valid_from: '2026-04-01',
      valid_to: '2027-03-31',
      amount_limit: '500000',
    });
    await waitFor(() => expect(payeeService.certificates).toHaveBeenCalledTimes(2));
  });

  it('closes a payee on the chosen date, and a closed one can be reopened', async () => {
    payeeService.get.mockResolvedValue(OUTSIDE);
    payeeService.close.mockResolvedValue({ ...OUTSIDE, status: 'CLOSED', closed_on: '2027-03-31' });
    payeeService.reopen.mockResolvedValue(OUTSIDE);
    renderDrawer({ payeeId: 'p2' });

    fireEvent.click(await screen.findByTestId('btn-close-payee'));
    fireEvent.change(await screen.findByLabelText('Closed on'), { target: { value: '2027-03-31' } });
    fireEvent.click(screen.getByTestId('btn-confirm-close'));
    await waitFor(() => expect(payeeService.close).toHaveBeenCalledWith('p2', '2027-03-31'));

    fireEvent.click(await screen.findByTestId('btn-reopen-payee'));
    await waitFor(() => expect(payeeService.reopen).toHaveBeenCalledWith('p2'));
  });

  it('without payroll.payee.manage there is no Save, Close or Add certificate', async () => {
    useCanModule.useCan.mockReturnValue(false);
    payeeService.get.mockResolvedValue(OUTSIDE);
    renderDrawer({ payeeId: 'p2' });

    await screen.findByTestId('payee-warnings');
    expect(screen.queryByTestId('btn-save-payee')).toBeNull();
    expect(screen.queryByTestId('btn-close-payee')).toBeNull();
    fireEvent.click(screen.getByText('Certificates'));
    await waitFor(() => expect(payeeService.certificates).toHaveBeenCalled());
    expect(screen.queryByTestId('btn-add-certificate')).toBeNull();
  });
});

describe('payee helpers (W-125.6)', () => {
  it('ownRateNeedsReason compares as decimals', () => {
    expect(ownRateNeedsReason('5', 10)).toBe(true);
    expect(ownRateNeedsReason('10.00', 10)).toBe(false);
    expect(ownRateNeedsReason('12', 10)).toBe(false);
    expect(ownRateNeedsReason(null, 10)).toBe(false);
    expect(ownRateNeedsReason('5', null)).toBe(false);
  });

  it('suggestedRateFor uses the saved payee for its own kind, else the rates list', () => {
    expect(suggestedRateFor('PROFESSIONAL_FEES', LINKED, KINDS)).toBe(10);
    expect(suggestedRateFor('CONTRACTOR_OTHER', LINKED, KINDS)).toBe(2);
    expect(suggestedRateFor('CONTRACTOR_OTHER', null, FALLBACK_KINDS)).toBeNull();
    expect(suggestedRateFor(undefined, LINKED, KINDS)).toBeNull();
  });

  it('toPayeeRequest drops the reason without an own rate and the fee without a basis', () => {
    const body = toPayeeRequest(
      { legal_name: ' X ', constitution: 'FIRM', own_rate_reason: 'old', fee_rate: '100', pan: 'abcfx1234y' },
      { type: 'OUTSIDE' }
    );
    expect(body).toMatchObject({ legal_name: 'X', own_rate_reason: null, fee_basis: null, fee_rate: null, pan: 'ABCFX1234Y' });
  });

  it('toCertificateRequest keeps a nil rate and blanks as null', () => {
    expect(
      toCertificateRequest({ certificate_number: ' N1 ', kind_code: 'TECHNICAL_FEES', rate_percent: '0', valid_from: '', valid_to: undefined })
    ).toEqual({
      certificate_number: 'N1',
      kind_code: 'TECHNICAL_FEES',
      rate_percent: '0',
      valid_from: null,
      valid_to: null,
      amount_limit: null,
    });
  });
});
