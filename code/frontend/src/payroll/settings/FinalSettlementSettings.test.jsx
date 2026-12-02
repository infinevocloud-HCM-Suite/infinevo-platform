import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import * as useCanModule from '@shell/screens';
import { FinalSettlementSettings } from './FinalSettlementSettings.jsx';
import { settlementService } from '../settlement/settlementService.js';

vi.mock('../settlement/settlementService.js', () => ({
  settlementService: {
    getSetting: vi.fn(),
    saveSetting: vi.fn(),
    getGratuitySetting: vi.fn(),
    saveGratuitySetting: vi.fn(),
  },
}));

const saveButton = () => document.getElementById('btn-save-fnf-settings');

/** The words shown in a select, read from its selected item. */
function shown(id) {
  return document.getElementById(id).closest('.ant-select').querySelector('.ant-select-selection-item').textContent;
}

async function choose(id, text) {
  fireEvent.mouseDown(document.getElementById(id));
  const option = await waitFor(() => {
    const found = [...document.querySelectorAll('.ant-select-item-option')].find((o) => o.textContent === text);
    expect(found).toBeTruthy();
    return found;
  });
  fireEvent.click(option);
}

describe('FinalSettlementSettings (W-90.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(useCanModule, 'useCan').mockImplementation((action) => action === 'payroll.settings.manage');
    settlementService.getSetting.mockResolvedValue({ leaveDayRate: 'BASIC_DA_26', noticeDayRate: 'GROSS_30' });
    settlementService.getGratuitySetting.mockResolvedValue({ wageBase: 'BASIC_DA_MIN_HALF_GROSS' });
  });

  it('loads both settings and shows them in plain words with help text', async () => {
    render(<FinalSettlementSettings />);

    await waitFor(() => expect(saveButton()).toBeTruthy());
    expect(settlementService.getSetting).toHaveBeenCalledTimes(1);
    expect(settlementService.getGratuitySetting).toHaveBeenCalledTimes(1);
    expect(shown('select-leave-day-rate')).toBe('(Basic + DA) ÷ 26');
    expect(shown('select-notice-day-rate')).toBe('Gross ÷ 30');
    expect(shown('select-gratuity-wage')).toBe('Basic + DA, at least half of monthly gross');
    expect(screen.getByText('One day of unused leave is paid at this rate.')).toBeDefined();
    expect(screen.getByText('One day of notice not served is paid or recovered at this rate.')).toBeDefined();
    expect(screen.getByText('The monthly pay that gratuity is worked out on.')).toBeDefined();
    // Nothing changed yet, so there is nothing to save.
    expect(saveButton().disabled).toBe(true);
  });

  it('offers each choice in words', async () => {
    render(<FinalSettlementSettings />);
    await waitFor(() => expect(saveButton()).toBeTruthy());

    fireEvent.mouseDown(document.getElementById('select-leave-day-rate'));
    await waitFor(() => expect(document.querySelectorAll('.ant-select-item-option').length).toBe(3));
    expect([...document.querySelectorAll('.ant-select-item-option')].map((o) => o.textContent)).toEqual([
      '(Basic + DA) ÷ 30',
      '(Basic + DA) ÷ 26',
      'Gross ÷ 30',
    ]);
  });

  it('saves only the gratuity setting when only that changed', async () => {
    settlementService.saveGratuitySetting.mockResolvedValue({ wageBase: 'BASIC_DA' });
    render(<FinalSettlementSettings />);
    await waitFor(() => expect(saveButton()).toBeTruthy());

    await choose('select-gratuity-wage', 'Basic + DA only');
    fireEvent.click(saveButton());

    await waitFor(() => expect(settlementService.saveGratuitySetting).toHaveBeenCalledWith({ wageBase: 'BASIC_DA' }));
    expect(settlementService.saveSetting).not.toHaveBeenCalled();
    await waitFor(() => expect(saveButton().disabled).toBe(true));
  });

  it('saves only the day rates when only they changed', async () => {
    settlementService.saveSetting.mockResolvedValue({ leaveDayRate: 'BASIC_DA_26', noticeDayRate: 'BASIC_30' });
    render(<FinalSettlementSettings />);
    await waitFor(() => expect(saveButton()).toBeTruthy());

    await choose('select-notice-day-rate', 'Basic ÷ 30');
    fireEvent.click(saveButton());

    await waitFor(() =>
      expect(settlementService.saveSetting).toHaveBeenCalledWith({
        leaveDayRate: 'BASIC_DA_26',
        noticeDayRate: 'BASIC_30',
      })
    );
    expect(settlementService.saveGratuitySetting).not.toHaveBeenCalled();
  });

  it('says which part was saved and which was not when one save fails', async () => {
    settlementService.saveSetting.mockResolvedValue({ leaveDayRate: 'BASIC_DA_26', noticeDayRate: 'BASIC_30' });
    settlementService.saveGratuitySetting.mockRejectedValue({ status: 409, message: 'A settlement is in progress' });
    render(<FinalSettlementSettings />);
    await waitFor(() => expect(saveButton()).toBeTruthy());

    await choose('select-notice-day-rate', 'Basic ÷ 30');
    await choose('select-gratuity-wage', 'Basic + DA only');
    fireEvent.click(saveButton());

    const alert = await screen.findByTestId('fnf-settings-save-error');
    expect(alert.textContent).toBe(
      'The gratuity wage was not saved: A settlement is in progress The day rates were saved.'
    );
    // The unsaved choice stays on screen and can be saved again; the saved one is not sent twice.
    expect(saveButton().disabled).toBe(false);
    settlementService.saveGratuitySetting.mockResolvedValue({ wageBase: 'BASIC_DA' });
    fireEvent.click(saveButton());
    await waitFor(() => expect(settlementService.saveGratuitySetting).toHaveBeenCalledTimes(2));
    expect(settlementService.saveSetting).toHaveBeenCalledTimes(1);
  });

  it('is read-only without payroll.settings.manage', async () => {
    vi.spyOn(useCanModule, 'useCan').mockReturnValue(false);
    render(<FinalSettlementSettings />);

    await waitFor(() => expect(document.getElementById('select-leave-day-rate')).toBeTruthy());
    expect(saveButton()).toBeNull();
    expect(document.getElementById('select-leave-day-rate').disabled).toBe(true);
    expect(document.getElementById('select-notice-day-rate').disabled).toBe(true);
    expect(document.getElementById('select-gratuity-wage').disabled).toBe(true);
    expect(shown('select-leave-day-rate')).toBe('(Basic + DA) ÷ 26');
  });

  it('shows a load failure with Retry instead of the form', async () => {
    settlementService.getSetting.mockRejectedValueOnce({ status: 500, message: 'The server is busy' });
    render(<FinalSettlementSettings />);

    expect(await screen.findByText('The server is busy')).toBeDefined();
    expect(document.getElementById('select-leave-day-rate')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /retry/i }));
    await waitFor(() => expect(saveButton()).toBeTruthy());
  });
});
