import { apiClient } from '@shared/api/client.js';

const BASE = '/v1/payroll/settings/tds-rates';
const enc = encodeURIComponent;
const data = (res) => res.data?.data ?? res.data;

/**
 * W-125.5: the company's TDS rates and thresholds for consultant and contractor payments, one row per payment kind,
 * with the legal suggestion beside them and a history of every save and reset.
 */
export const tdsRateService = {
  async list() {
    return data(await apiClient.get(BASE)) ?? [];
  },

  /** Saves the company's values for a kind; `reason` is required when a rate is below or a threshold above the suggestion. */
  async save(kindCode, body) {
    return data(await apiClient.put(`${BASE}/${enc(kindCode)}`, body));
  },

  /** Removes the company's values, so the kind goes back to the suggestion. */
  async reset(kindCode, reason) {
    const trimmed = typeof reason === 'string' ? reason.trim() : '';
    await apiClient.delete(`${BASE}/${enc(kindCode)}/override`, trimmed ? { params: { reason: trimmed } } : undefined);
  },

  async history(kindCode) {
    return data(await apiClient.get(`${BASE}/${enc(kindCode)}/history`)) ?? [];
  },
};
