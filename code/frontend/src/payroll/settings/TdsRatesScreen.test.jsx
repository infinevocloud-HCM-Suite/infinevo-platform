import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react';
import * as useCanModule from '@shell/screens';
import {
  TdsRatesScreen,
  compareDecimal,
  deviationsFor,
  fieldsFor,
  formatPercent,
  toRateRequest,
} from './TdsRatesScreen.jsx';
import { tdsRateService } from './tdsRateService.js';

vi.mock('./tdsRateService.js', () => ({
  tdsRateService: { list: vi.fn(), save: vi.fn(), reset: vi.fn(), history: vi.fn() },
}));

const professionalSuggested = {
  rate_percent: 10,
  single_bill_threshold: null,
  annual_threshold: 50000,
  no_pan_rate_percent: 20,
};

const professional = {
  kind_code: 'PROFESSIONAL_FEES',
  name: 'Professional fees',
  act_section: 's.393(1)',
  table_sl_no: '6(iii)',
  sub_item: 'D(b)',
  threshold_rule: 'ANNUAL',
  rule_effective_from: '2026-04-01',
  suggested: professionalSuggested,
  company: null,
  effective: professionalSuggested,
  source: 'SUGGESTED',
  warnings: [],
};

const contractorSuggested = {
  rate_percent: 1,
  single_bill_threshold: 30000,
  annual_threshold: 100000,
  no_pan_rate_percent: 20,
};
const contractorCompany = { ...contractorSuggested, rate_percent: 0.5 };
const contractor = {
  kind_code: 'CONTRACTOR_INDIVIDUAL',
  name: 'Contractor – individual or HUF',
  act_section: 's.393(1)',
  table_sl_no: '6(i)',
  sub_item: 'D(a)',
  threshold_rule: 'SINGLE_OR_ANNUAL',
  rule_effective_from: '2026-04-01',
  suggested: contractorSuggested,
  company: contractorCompany,
  effective: contractorCompany,
  source: 'COMPANY',
  warnings: ['rate_percent'],
};

const director = {
  kind_code: 'DIRECTOR_FEES',
  name: 'Director sitting fees',
  act_section: 's.393(1)',
  table_sl_no: '6(iii)',
  sub_item: 'D(b)',
  threshold_rule: 'NONE',
  rule_effective_from: '2026-04-01',
  suggested: { rate_percent: 10, single_bill_threshold: null, annual_threshold: null, no_pan_rate_percent: 20 },
  company: null,
  effective: { rate_percent: 10, single_bill_threshold: null, annual_threshold: null, no_pan_rate_percent: 20 },
  source: 'SUGGESTED',
  warnings: [],
};

async function renderLoaded() {
  render(<TdsRatesScreen />);
  await waitFor(() => expect(screen.getByText('Professional fees')).toBeDefined());
}

function change(label, value) {
  const input = screen.getByLabelText(label);
  fireEvent.change(input, { target: { value } });
  fireEvent.blur(input);
}

describe('TdsRatesScreen helpers (W-125.5)', () => {
  it('compares decimals by digits, so 10 and 10.00 are equal', () => {
    expect(compareDecimal(10, '10.00')).toBe(0);
    expect(compareDecimal('5', 10)).toBe(-1);
    expect(compareDecimal(75000, 50000)).toBe(1);
    expect(compareDecimal('0.5', '1')).toBe(-1);
    expect(compareDecimal(null, 1)).toBeNull();
  });

  it('shows only the thresholds the rule allows', () => {
    expect(fieldsFor('NONE').map((f) => f.key)).toEqual(['rate_percent', 'no_pan_rate_percent']);
    expect(fieldsFor('ANNUAL').map((f) => f.key)).toEqual(['rate_percent', 'annual_threshold', 'no_pan_rate_percent']);
    expect(fieldsFor('SINGLE_OR_ANNUAL')).toHaveLength(4);
  });

  it('flags a rate below and a threshold above the suggestion, not a lowered threshold', () => {
    const below = deviationsFor(professionalSuggested, { ...professionalSuggested, rate_percent: 5 }, 'ANNUAL');
    expect(below.map((d) => d.key)).toEqual(['rate_percent']);
    const above = deviationsFor(professionalSuggested, { ...professionalSuggested, annual_threshold: 75000 }, 'ANNUAL');
    expect(above.map((d) => d.key)).toEqual(['annual_threshold']);
    expect(deviationsFor(professionalSuggested, { ...professionalSuggested, annual_threshold: 40000 }, 'ANNUAL')).toEqual(
      [],
    );
  });

  it('builds the request: unused thresholds null, blank reason null', () => {
    expect(toRateRequest({ rate_percent: 10, single_bill_threshold: 5, annual_threshold: 50000, no_pan_rate_percent: 20, reason: '  ' }, 'ANNUAL')).toEqual({
      rate_percent: 10,
      single_bill_threshold: null,
      annual_threshold: 50000,
      no_pan_rate_percent: 20,
      reason: null,
    });
    expect(formatPercent(10)).toBe('10.00%');
    expect(formatPercent('0.5')).toBe('0.50%');
  });
});

describe('TdsRatesScreen (W-125.5)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockImplementation((code) => code === 'payroll.tds_rate.manage');
    tdsRateService.list.mockResolvedValue([professional, contractor, director]);
  });

  it('lists the kinds with Act reference, suggested values and an amber warning tag', async () => {
    await renderLoaded();
    expect(screen.getAllByText('s.393(1), Sl. 6(iii) D(b)').length).toBeGreaterThan(0);
    expect(screen.getByTestId('warning-CONTRACTOR_INDIVIDUAL').textContent).toMatch(/Rate/);
    expect(screen.queryByTestId('warning-PROFESSIONAL_FEES')).toBeNull();
    expect(screen.getByText('0.50%')).toBeDefined();
    expect(screen.getByText('Suggested 1.00%')).toBeDefined();
    // Reset only where the company saved its own values.
    expect(screen.getByTestId('reset-CONTRACTOR_INDIVIDUAL')).toBeDefined();
    expect(screen.queryByTestId('reset-PROFESSIONAL_FEES')).toBeNull();
  });

  it('a rate below the suggestion warns, asks a reason, and the save sends it', async () => {
    tdsRateService.save.mockResolvedValue({
      ...professional,
      company: { ...professionalSuggested, rate_percent: 5 },
      effective: { ...professionalSuggested, rate_percent: 5 },
      source: 'COMPANY',
      warnings: ['rate_percent'],
    });
    await renderLoaded();
    fireEvent.click(screen.getByTestId('edit-PROFESSIONAL_FEES'));
    await waitFor(() => expect(screen.getByLabelText('Rate')).toBeDefined());
    // ANNUAL rule: no single-bill input.
    expect(screen.queryByLabelText('Single-bill threshold')).toBeNull();
    expect(screen.queryByLabelText('Reason')).toBeNull();

    change('Rate', '5');
    await waitFor(() => expect(screen.getByTestId('deviation-warning')).toBeDefined());
    expect(screen.getByTestId('deviation-warning').textContent).toMatch(/Rate 5\.00% is below the suggested 10\.00%/);
    expect(screen.getByLabelText('Reason')).toBeDefined();

    // Without a reason the form refuses.
    fireEvent.click(screen.getByTestId('btn-save-tds-rate'));
    await waitFor(() => expect(screen.getByText('A reason is required for these values')).toBeDefined());
    expect(tdsRateService.save).not.toHaveBeenCalled();

    change('Reason', 'Agreed with the consultant');
    fireEvent.click(screen.getByTestId('btn-save-tds-rate'));
    await waitFor(() => expect(tdsRateService.save).toHaveBeenCalled());
    expect(tdsRateService.save).toHaveBeenCalledWith('PROFESSIONAL_FEES', {
      rate_percent: 5,
      single_bill_threshold: null,
      annual_threshold: 50000,
      no_pan_rate_percent: 20,
      reason: 'Agreed with the consultant',
    });
  });

  it('a yearly threshold above the suggestion warns and asks a reason', async () => {
    await renderLoaded();
    fireEvent.click(screen.getByTestId('edit-PROFESSIONAL_FEES'));
    await waitFor(() => expect(screen.getByLabelText('Yearly threshold')).toBeDefined());
    change('Yearly threshold', '75000');
    await waitFor(() => expect(screen.getByTestId('deviation-warning')).toBeDefined());
    expect(screen.getByTestId('deviation-warning').textContent).toMatch(/Yearly threshold .*75,000.* is above/);
    expect(screen.getByLabelText('Reason')).toBeDefined();
  });

  it('shows the server field errors on a 400', async () => {
    tdsRateService.save.mockRejectedValue({
      status: 400,
      code: 'VALIDATION_FAILED',
      message: 'A reason is required: the rate 5.00% is below the suggested 10.00%',
      fieldErrors: { reason: 'A reason is required' },
    });
    await renderLoaded();
    fireEvent.click(screen.getByTestId('edit-DIRECTOR_FEES'));
    await waitFor(() => expect(screen.getByLabelText('Rate')).toBeDefined());
    // NONE rule: no threshold inputs at all.
    expect(screen.queryByLabelText('Yearly threshold')).toBeNull();
    expect(screen.queryByLabelText('Single-bill threshold')).toBeNull();
    fireEvent.click(screen.getByTestId('btn-save-tds-rate'));
    await waitFor(() =>
      expect(screen.getByText('A reason is required: the rate 5.00% is below the suggested 10.00%')).toBeDefined(),
    );
  });

  it('resets to the suggestion after a confirm, with the optional reason', async () => {
    tdsRateService.reset.mockResolvedValue(undefined);
    await renderLoaded();
    fireEvent.click(screen.getByTestId('reset-CONTRACTOR_INDIVIDUAL'));
    await waitFor(() => expect(screen.getByLabelText('Reason for the reset (optional)')).toBeDefined());
    expect(tdsRateService.reset).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('Reason for the reset (optional)'), { target: { value: 'Back to law' } });
    fireEvent.click(screen.getByTestId('btn-confirm-reset'));
    await waitFor(() => expect(tdsRateService.reset).toHaveBeenCalledWith('CONTRACTOR_INDIVIDUAL', 'Back to law'));
    await waitFor(() => expect(tdsRateService.list).toHaveBeenCalledTimes(2));
  });

  it('a viewer without payroll.tds_rate.manage sees no Edit or Reset', async () => {
    useCanModule.useCan.mockReturnValue(false);
    await renderLoaded();
    expect(screen.queryByTestId('edit-PROFESSIONAL_FEES')).toBeNull();
    expect(screen.queryByTestId('reset-CONTRACTOR_INDIVIDUAL')).toBeNull();
    expect(screen.getByTestId('history-PROFESSIONAL_FEES')).toBeDefined();
  });

  it('the history drawer shows date, who, operation, before → after and reason', async () => {
    tdsRateService.history.mockResolvedValue([
      {
        id: 'h2',
        kind_code: 'PROFESSIONAL_FEES',
        operation: 'RESET',
        before: { ...professionalSuggested, rate_percent: 5 },
        after: null,
        below_suggestion: false,
        reason: null,
        changed_at: '2026-12-05T10:15:00Z',
        changed_by: 'u1',
        changed_by_name: 'Asha Rao',
      },
      {
        id: 'h1',
        kind_code: 'PROFESSIONAL_FEES',
        operation: 'SET',
        before: null,
        after: { ...professionalSuggested, rate_percent: 5 },
        below_suggestion: true,
        reason: 'Agreed with the consultant',
        changed_at: '2026-12-04T09:00:00Z',
        changed_by: 'u1',
        changed_by_name: null,
      },
    ]);
    await renderLoaded();
    fireEvent.click(screen.getByTestId('history-PROFESSIONAL_FEES'));
    await waitFor(() => expect(screen.getByTestId('tds-rate-history')).toBeDefined());
    expect(tdsRateService.history).toHaveBeenCalledWith('PROFESSIONAL_FEES');
    const history = within(screen.getByTestId('tds-rate-history'));
    expect(history.getByText('Reset')).toBeDefined();
    expect(history.getByText('Set')).toBeDefined();
    expect(history.getByText('by Asha Rao')).toBeDefined();
    expect(history.getByText('by an unknown user')).toBeDefined();
    expect(history.getByText('Reason: Agreed with the consultant')).toBeDefined();
    const changes = history.getAllByTestId('history-change-rate_percent').map((n) => n.textContent);
    expect(changes).toContain('Rate: 5.00% → suggestion');
    expect(changes).toContain('Rate: suggestion → 5.00%');
  });
});
