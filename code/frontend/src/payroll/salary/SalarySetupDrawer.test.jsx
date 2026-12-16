import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import { MemoryRouter } from 'react-router-dom';
import { SalarySetupDrawer } from './SalarySetupDrawer.jsx';
import { salaryService } from './salaryService.js';
import { statutoryProfileService } from './statutoryProfileService.js';
import { statutoryService } from '../settings/statutoryService.js';
import { successMsg } from '@shared/ui/msgHelper.js';
import salaryReducer from './salarySlice.js';
import * as useCanModule from '@shell/screens';

vi.mock('./salaryService.js', () => ({
  salaryService: {
    preview: vi.fn(),
    create: vi.fn(),
    revise: vi.fn(),
    update: vi.fn(),
    bonusPayouts: vi.fn(() => Promise.resolve({ lines: [] })),
  },
}));

vi.mock('./statutoryProfileService.js', () => ({
  statutoryProfileService: {
    get: vi.fn(),
    save: vi.fn(),
  },
}));

vi.mock('../settings/statutoryService.js', () => ({
  statutoryService: {
    get: vi.fn(),
  },
}));

vi.mock('@shared/ui/msgHelper.js', () => ({
  successMsg: vi.fn().mockResolvedValue(true),
  errorMsg: vi.fn().mockResolvedValue(true),
}));

function earning(code, name, overrides = {}) {
  return {
    id: code.toLowerCase(),
    code,
    name,
    calculationType: 'FLAT',
    defaultValue: '0',
    percentageOf: null,
    includedInCtc: true,
    includedInSalaryStructure: true,
    variable: false,
    fbpComponent: false,
    active: true,
    ...overrides,
  };
}

// The India catalogue: Basic 50% of CTC, HRA 50% of Basic, Special Allowance.
const CATALOGUE = [
  earning('BASIC', 'Basic', { calculationType: 'PERCENTAGE', defaultValue: '50.0000', percentageOf: 'CTC' }),
  earning('HRA', 'House Rent Allowance', { calculationType: 'PERCENTAGE', defaultValue: '50.0000', percentageOf: 'BASIC' }),
  earning('SPECIAL', 'Special Allowance'),
];

const PREVIEW = {
  employeeId: 'emp-1',
  annualCtc: '600000.0000',
  monthlyCtc: '50000.0000',
  earnings: [
    { componentId: 'basic', componentName: 'Basic', monthlyAmount: '25000.0000', annualAmount: '300000.0000', includedInCtc: true },
    { componentId: 'hra', componentName: 'House Rent Allowance', monthlyAmount: '12500.0000', annualAmount: '150000.0000', includedInCtc: true },
    { componentId: 'special', componentName: 'Special Allowance', monthlyAmount: '12500.0000', annualAmount: '150000.0000', includedInCtc: true },
  ],
  benefits: [],
  reimbursements: [],
  statutory: [
    { componentCode: 'EPF_EMPLOYEE', share: 'EMPLOYEE', wageBase: '15000.0000', rate: '12.0000', monthlyAmount: '1800.0000', annualAmount: '21600.0000', includedInCtc: false },
    { componentCode: 'EPF_EMPLOYER', share: 'EMPLOYER', wageBase: '15000.0000', rate: '3.6700', monthlyAmount: '550.5000', annualAmount: '6606.0000', includedInCtc: false },
  ],
  grossMonthly: '50000.0000',
  employeeDeductionsMonthly: [
    { componentCode: 'EPF_EMPLOYEE', monthlyAmount: '1800.0000', includedInCtc: false },
    { componentCode: 'PT', monthlyAmount: '200.0000', includedInCtc: false },
  ],
  employerContributionsMonthly: [{ componentCode: 'EPF_EMPLOYER', monthlyAmount: '550.5000', includedInCtc: false }],
  takeHomeMonthlyEstimate: '48000.0000',
  ptEstimated: true,
  balancingComponentId: 'special',
};

function renderDrawer(props = {}, { canManage = true, catalogue = CATALOGUE } = {}) {
  vi.spyOn(useCanModule, 'useCan').mockReturnValue(canManage);
  const store = configureStore({
    reducer: { salary: salaryReducer },
    preloadedState: {
      salary: {
        components: { earnings: catalogue, deductions: [], benefits: [], reimbursements: [] },
        loadedAt: Date.now(),
        loading: false,
        error: null,
      },
    },
  });
  const onClose = vi.fn();
  const onSuccess = vi.fn();
  const utils = render(
    <Provider store={store}>
      <MemoryRouter>
        <SalarySetupDrawer open employeeId="emp-1" onClose={onClose} onSuccess={onSuccess} {...props} />
      </MemoryRouter>
    </Provider>
  );
  return { ...utils, onClose, onSuccess };
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
// The debounce alone is 400 ms; under a loaded full-suite run the default 1 s waitFor is too tight.
const SLOW = { timeout: 5000 };

describe('SalarySetupDrawer (W-75.2 §7)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    statutoryProfileService.get.mockResolvedValue({
      eligibleForPf: true,
      eligibleForPt: true,
      eligibleForEsi: false,
      eligibleForEps: true,
      eligibleForLwf: false,
      director: false,
      uan: '',
      pfAccountNumber: '',
      esiNumber: '',
    });
    statutoryProfileService.save.mockResolvedValue({ id: 'p1' });
    statutoryService.get.mockImplementation((kind) => Promise.resolve({ is_enabled: true, kind }));
    salaryService.preview.mockResolvedValue(PREVIEW);
    salaryService.create.mockResolvedValue({ id: 'v1' });
  });

  it('pre-fills Basic, HRA and Special from the catalogue, Special marked balancing', async () => {
    renderDrawer();

    await waitFor(() => {
      expect(screen.getByTestId('earning-row-2')).toBeDefined();
    }, SLOW);
    // W-117: the option reads the name and the component type; the code is no longer shown.
    const basic = within(screen.getByTestId('earning-row-0'));
    expect(basic.getByText('Basic')).toBeDefined();
    expect(basic.getByText('Fixed')).toBeDefined();
    expect(basic.queryByText('Basic (BASIC)')).toBeNull();
    expect(within(screen.getByTestId('earning-row-0')).getByDisplayValue('50.0000')).toBeDefined();
    expect(within(screen.getByTestId('earning-row-1')).getByText('House Rent Allowance')).toBeDefined();
    const special = within(screen.getByTestId('earning-row-2'));
    expect(special.getByText('Special Allowance')).toBeDefined();
    expect(special.getByText('Balances to CTC')).toBeDefined();
    expect(screen.queryByTestId('earning-row-3')).toBeNull();
  });

  it('the dropdown option for a variable earning carries its type (W-117)', async () => {
    renderDrawer(
      {},
      {
        catalogue: [
          ...CATALOGUE,
          earning('QINC', 'Quarterly Incentive', { variable: true, earningFrequency: 'QUARTERLY' }),
        ],
      }
    );

    await waitFor(() => {
      expect(screen.getByTestId('earning-row-0')).toBeDefined();
    }, SLOW);
    fireEvent.mouseDown(within(screen.getByTestId('earning-row-0')).getAllByRole('combobox')[0]);

    const option = await screen.findByText('Quarterly Incentive', { selector: '.ant-select-item-option-content span' });
    const content = option.closest('.ant-select-item-option-content');
    expect(content.textContent).toBe('Quarterly Incentive Variable · Quarterly');
    expect(content.textContent).not.toContain('QINC');
  });

  it('W-124.1: a half-yearly bonus shows its months and amounts; the total splits; the in-CTC switch is sent', async () => {
    salaryService.update.mockResolvedValue({ id: 'v1' });
    const bonus = earning('BONUS', 'Bonus', { variable: true, earningFrequency: 'HALF_YEARLY' });
    const initialValues = {
      id: 'v1',
      annualCtc: '650000',
      effectiveFrom: '2026-04-01',
      earnings: [
        { componentId: 'basic', calculationType: 'PERCENTAGE', value: '50', percentageOf: 'CTC', enabled: true },
        {
          componentId: 'bonus',
          calculationType: 'FLAT',
          value: '50000',
          annualAmount: '50000',
          enabled: true,
          includedInCtc: true,
          payouts: [
            { month: 1, amount: '25000.0000' },
            { month: 7, amount: '25000.0000' },
          ],
        },
      ],
      benefits: [],
      reimbursements: [],
    };
    renderDrawer({ mode: 'edit', initialValues }, { catalogue: [...CATALOGUE, bonus] });

    const editor = await screen.findByTestId('payout-editor-1', {}, SLOW);
    expect(within(editor).getByLabelText('Amount in Jan').value).toBe('25000.00');
    expect(within(editor).getByLabelText('Amount in Jul').value).toBe('25000.00');

    const total = within(editor).getByLabelText('Yearly total');
    fireEvent.change(total, { target: { value: '60000' } });
    fireEvent.blur(total);
    await waitFor(() => expect(within(editor).getByLabelText('Amount in Jan').value).toBe('30000.00'));
    fireEvent.change(within(editor).getByLabelText('Amount in Jul'), { target: { value: '20000' } });
    await waitFor(() => expect(within(editor).getByLabelText('Yearly total').value).toBe('50000.00'));

    fireEvent.click(screen.getByTestId('in-ctc-1'));
    await waitFor(() => expect(screen.getByText('Outside CTC')).toBeDefined());

    await waitFor(() => expect(document.getElementById('btn-salary-version-submit').disabled).toBe(false), SLOW);
    fireEvent.click(document.getElementById('btn-salary-version-submit'));
    await waitFor(() => expect(salaryService.update).toHaveBeenCalledTimes(1), SLOW);

    const [, , payload] = salaryService.update.mock.calls[0];
    const line = payload.earnings.find((e) => e.componentId === 'bonus');
    expect(line).toMatchObject({
      calculationType: 'FLAT',
      value: 50000,
      includedInCtc: false,
      payouts: [
        { month: 1, amount: '30000.00' },
        { month: 7, amount: '20000' },
      ],
    });
  });

  it('typing the CTC calls preview once, after the debounce, and the summary shows the take-home', async () => {
    renderDrawer();
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);

    const ctc = document.getElementById('input-annual-ctc');
    fireEvent.change(ctc, { target: { value: '6' } });
    fireEvent.change(ctc, { target: { value: '6000' } });
    fireEvent.change(ctc, { target: { value: '600000' } });
    expect(salaryService.preview).not.toHaveBeenCalled();

    await waitFor(() => expect(salaryService.preview).toHaveBeenCalledTimes(1), SLOW);
    await sleep(600);
    expect(salaryService.preview).toHaveBeenCalledTimes(1);

    const [employeeId, body, options] = salaryService.preview.mock.calls[0];
    expect(employeeId).toBe('emp-1');
    expect(body.annualCtc).toBe('600000');
    expect(body.statutoryProfile).toMatchObject({ eligibleForPf: true, eligibleForPt: true });
    expect(options.signal).toBeDefined();

    await waitFor(() => {
      expect(screen.getByTestId('salary-take-home').textContent).toBe('₹ 48,000.00');
    }, SLOW);
    expect(screen.getByText('before TDS and loss of pay')).toBeDefined();
    expect(within(screen.getByTestId('balancing-amount')).getByText('₹ 12,500.00 / month')).toBeDefined();
    expect(document.getElementById('table-salary-preview-statutory')).toBeTruthy();
    expect(screen.getByText('Professional tax')).toBeDefined();
  });

  it('W-124: a bonus paid in set months shows regular-month gross and its own month lines', async () => {
    salaryService.preview.mockResolvedValue({
      ...PREVIEW,
      grossMonthly: '45833.3333',
      takeHomeMonthlyEstimate: '43833.3333',
      variableMonths: [
        { month: 1, componentNames: ['Bonus'], amount: '25000.0000', grossInMonth: '70833.3333', takeHomeInMonth: '68833.3333' },
        { month: 7, componentNames: ['Bonus'], amount: '25000.0000', grossInMonth: '70833.3333', takeHomeInMonth: '68833.3333' },
      ],
    });
    renderDrawer();
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);
    fireEvent.change(document.getElementById('input-annual-ctc'), { target: { value: '600000' } });

    await waitFor(() => expect(screen.getByTestId('salary-take-home').textContent).toBe('₹ 43,833.33'), SLOW);
    expect(screen.getByText('Gross (regular month)')).toBeDefined();
    expect(screen.getByText('Estimated take-home (regular month)')).toBeDefined();
    expect(screen.getByText('In Jan')).toBeDefined();
    expect(screen.getByText('In Jul')).toBeDefined();
    expect(screen.getByTestId('salary-variable-month-1').textContent).toContain('take-home about ₹ 68,833.33');
  });

  it('Save sends balancing: true on Special and saves the statutory profile first', async () => {
    const { onSuccess, onClose } = renderDrawer();
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);

    fireEvent.change(document.getElementById('input-annual-ctc'), { target: { value: '600000' } });
    const save = document.getElementById('btn-salary-version-submit');
    expect(save.disabled).toBe(true);
    await waitFor(() => expect(screen.getByTestId('salary-take-home')).toBeDefined(), SLOW);
    await waitFor(() => expect(document.getElementById('btn-salary-version-submit').disabled).toBe(false), SLOW);

    fireEvent.click(document.getElementById('btn-salary-version-submit'));

    await waitFor(() => expect(salaryService.create).toHaveBeenCalledTimes(1), SLOW);
    expect(statutoryProfileService.save).toHaveBeenCalledTimes(1);
    expect(statutoryProfileService.save.mock.invocationCallOrder[0]).toBeLessThan(
      salaryService.create.mock.invocationCallOrder[0]
    );

    const [, payload] = salaryService.create.mock.calls[0];
    expect(payload.annualCtc).toBe('600000');
    expect(payload.earnings).toHaveLength(3);
    expect(payload.earnings[2]).toMatchObject({ componentId: 'special', calculationType: 'FLAT', balancing: true });
    expect(payload.earnings[0]).toMatchObject({
      componentId: 'basic',
      calculationType: 'PERCENTAGE',
      value: '50.0000',
      percentageOf: 'CTC',
      balancing: false,
    });
    expect(payload.earnings[1]).toMatchObject({ componentId: 'hra', percentageOf: 'BASIC', balancing: false });
    expect(payload).not.toHaveProperty('statutoryProfile');

    const [, profile] = statutoryProfileService.save.mock.calls[0];
    // D-141 adds tdsApplicable to the ten W-76.2 fields.
    expect(Object.keys(profile)).toHaveLength(11);
    expect(profile.tdsApplicable).toBe(true);
    expect(profile).toMatchObject({ eligibleForPf: true, eligibleForEps: true, eligibleForPt: true });
    expect(profile).toMatchObject({ eligibleForLwf: false, director: false });

    await waitFor(() => expect(onSuccess).toHaveBeenCalled(), SLOW);
    expect(onClose).toHaveBeenCalled();
  });

  it('loads LWF and Director into the drawer and sends what the officer ticks (W-76.2)', async () => {
    statutoryProfileService.get.mockResolvedValue({
      eligibleForPf: true,
      eligibleForEps: true,
      eligibleForLwf: true,
      director: false,
      uan: '',
      pfAccountNumber: '',
      esiNumber: '',
    });
    renderDrawer();
    await waitFor(() => expect(document.getElementById('chk-statutory-lwf').checked).toBe(true), SLOW);
    expect(document.getElementById('chk-statutory-director').checked).toBe(false);

    fireEvent.click(document.getElementById('chk-statutory-director'));
    fireEvent.change(document.getElementById('input-annual-ctc'), { target: { value: '600000' } });
    await waitFor(() => expect(document.getElementById('btn-salary-version-submit').disabled).toBe(false), SLOW);
    fireEvent.click(document.getElementById('btn-salary-version-submit'));

    await waitFor(() => expect(statutoryProfileService.save).toHaveBeenCalledTimes(1), SLOW);
    const [, profile] = statutoryProfileService.save.mock.calls[0];
    expect(profile).toMatchObject({ eligibleForLwf: true, director: true });
  });

  it('D-141: loads TDS applicable, defaults it on, and sends tdsApplicable false when unticked', async () => {
    renderDrawer();
    // The beforeEach profile has no tdsApplicable: a profile saved before D-141 reads as applicable.
    await waitFor(() => expect(document.getElementById('chk-statutory-tds').checked).toBe(true), SLOW);
    expect(screen.getByText('Off: no TDS is deducted for this employee in pay runs')).toBeDefined();

    fireEvent.click(document.getElementById('chk-statutory-tds'));
    fireEvent.change(document.getElementById('input-annual-ctc'), { target: { value: '600000' } });
    await waitFor(() => expect(document.getElementById('btn-salary-version-submit').disabled).toBe(false), SLOW);
    fireEvent.click(document.getElementById('btn-salary-version-submit'));

    await waitFor(() => expect(statutoryProfileService.save).toHaveBeenCalledTimes(1), SLOW);
    const [, profile] = statutoryProfileService.save.mock.calls[0];
    expect(profile.tdsApplicable).toBe(false);
  });

  it('D-141: a profile with tdsApplicable false loads unticked', async () => {
    statutoryProfileService.get.mockResolvedValue({ eligibleForPf: true, tdsApplicable: false, uan: '' });
    renderDrawer();
    await waitFor(() => expect(document.getElementById('chk-statutory-tds').checked).toBe(false), SLOW);
  });

  it('keeps the drawer open with the server message when the salary save fails after the profile saved', async () => {
    salaryService.create.mockRejectedValueOnce({
      code: 'VALIDATION_FAILED',
      message: 'Basic salary component is required in CTC structure',
      fieldErrors: {},
    });
    const { onClose } = renderDrawer();
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);
    fireEvent.change(document.getElementById('input-annual-ctc'), { target: { value: '600000' } });
    await waitFor(() => expect(document.getElementById('btn-salary-version-submit').disabled).toBe(false), SLOW);

    fireEvent.click(document.getElementById('btn-salary-version-submit'));

    await waitFor(() => {
      expect(screen.getByText('Basic salary component is required in CTC structure')).toBeDefined();
    }, SLOW);
    expect(statutoryProfileService.save).toHaveBeenCalledTimes(1);
    expect(onClose).not.toHaveBeenCalled();
  });

  it('shows a negative-balance preview error under CTC and disables Save', async () => {
    salaryService.preview.mockRejectedValue({
      code: 'VALIDATION_FAILED',
      message: 'Validation failed',
      fieldErrors: { annualCtc: 'Components and employer contributions exceed the CTC by 1200.00' },
    });
    renderDrawer();
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);

    fireEvent.change(document.getElementById('input-annual-ctc'), { target: { value: '100000' } });

    await waitFor(() => {
      expect(screen.getByText('Components and employer contributions exceed the CTC by 1200.00')).toBeDefined();
    }, SLOW);
    expect(document.getElementById('btn-salary-version-submit').disabled).toBe(true);
  });

  it('keeps Save off and never PUTs the profile when the statutory profile fails to load', async () => {
    statutoryProfileService.get.mockRejectedValue({ code: 'INTERNAL', message: 'boom' });
    renderDrawer();
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);
    fireEvent.change(document.getElementById('input-annual-ctc'), { target: { value: '600000' } });

    await waitFor(() => expect(screen.getByTestId('statutory-profile-load-error')).toBeDefined(), SLOW);
    await waitFor(() => expect(screen.getByTestId('salary-take-home')).toBeDefined(), SLOW);
    const save = document.getElementById('btn-salary-version-submit');
    expect(save.disabled).toBe(true);
    fireEvent.click(save);
    expect(statutoryProfileService.save).not.toHaveBeenCalled();
    expect(salaryService.create).not.toHaveBeenCalled();
  });

  it('refuses an 11-digit UAN under the field', async () => {
    renderDrawer();
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);

    fireEvent.change(document.getElementById('input-uan'), { target: { value: '10012345678' } });

    await waitFor(() => expect(screen.getByText('UAN must be exactly 12 digits')).toBeDefined(), SLOW);
    expect(document.getElementById('input-uan').getAttribute('maxlength')).toBe('16');
  });

  it('alerts when EPF is switched off for the company', async () => {
    statutoryService.get.mockImplementation((kind) => Promise.resolve({ is_enabled: kind !== 'epf' }));
    renderDrawer();

    await waitFor(() => expect(screen.getByText('EPF is switched off for the company')).toBeDefined(), SLOW);
    expect(screen.queryByText('ESI is switched off for the company')).toBeNull();
    expect(screen.getByRole('link', { name: /Settings/ }).getAttribute('href')).toBe('/payroll/settings/epf');
  });

  it('finance (no payroll.salary.manage) sees no Save and calls no preview', async () => {
    renderDrawer({}, { canManage: false });
    await waitFor(() => expect(screen.getByTestId('earning-row-2')).toBeDefined(), SLOW);

    expect(document.getElementById('btn-salary-version-submit')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Save' })).toBeNull();
    await sleep(500);
    expect(salaryService.preview).not.toHaveBeenCalled();
  });

  it('D-145: with company TDS on the TDS tick is usable and there is no note', async () => {
    renderDrawer();

    await waitFor(() => expect(document.getElementById('chk-statutory-tds').checked).toBe(true), SLOW);
    expect(statutoryService.get).toHaveBeenCalledWith('tds');
    expect(document.getElementById('chk-statutory-tds').disabled).toBe(false);
    expect(screen.queryByTestId('tds-company-off-note')).toBeNull();
  });

  it('D-145: with company TDS off the TDS tick is greyed out with the note', async () => {
    statutoryService.get.mockImplementation((kind) =>
      Promise.resolve(kind === 'tds' ? { enabled: false, source: 'PERSISTED' } : { is_enabled: true })
    );
    renderDrawer();

    await waitFor(() => expect(screen.getByTestId('tds-company-off-note')).toBeDefined(), SLOW);
    expect(screen.getByTestId('tds-company-off-note').textContent).toBe(
      'Company TDS is off. This setting takes effect when it is turned on'
    );
    expect(document.getElementById('chk-statutory-tds').disabled).toBe(true);
  });

  it('W-114.32: shows pay run impact line, one-click earlier date button sets effectiveFrom, and save repeats sentence', async () => {
    const impact = {
      first_period: '2026-12',
      first_period_state: 'OPEN_RUN',
      earlier_open_period: '2026-11',
      message:
        'The December 2026 pay run will use this salary. November 2026 is not approved yet and will keep the old salary.',
    };
    salaryService.preview.mockResolvedValue({ ...PREVIEW, pay_run_impact: impact });
    salaryService.revise.mockResolvedValue({ id: 'ver-2' });

    renderDrawer({ mode: 'revise', initialValues: { annualCtc: 600000, earnings: [] } });

    await waitFor(() => expect(screen.getByText(impact.message)).toBeDefined(), SLOW);
    const useBtn = screen.getByRole('button', { name: 'Use 1 Nov 2026' });
    fireEvent.click(useBtn);

    await waitFor(() => {
      const lastCall = salaryService.preview.mock.calls.at(-1)?.[1];
      expect(lastCall?.effectiveFrom).toBe('2026-11-01');
    }, SLOW);

    fireEvent.click(document.getElementById('btn-salary-version-submit'));
    await waitFor(() => expect(salaryService.revise).toHaveBeenCalled(), SLOW);
    expect(successMsg).toHaveBeenCalledWith('Success', `Salary revision created. ${impact.message}`);
  });
});
