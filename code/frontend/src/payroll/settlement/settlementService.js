import { apiClient } from '@shared/api/client.js';

const BASE = '/v1/payroll/settlements';
const OWN = '/v1/me/settlement';
const SETTING = '/v1/payroll/settlement-setting';
const GRATUITY_SETTING = '/v1/payroll/gratuity/setting';

const one = (id) => `${BASE}/${encodeURIComponent(id)}`;
const line = (id, lineId) => `${one(id)}/lines/${encodeURIComponent(lineId)}`;

/**
 * Full and final settlement API (W-90 §9), one method per endpoint of `SettlementController`,
 * `FnfSettingController` and the gratuity setting of `GratuityController`.
 *
 * These endpoints answer the record itself in camelCase (`SettlementResponse`), not the
 * `{ status, message, data }` envelope of the pay run endpoints, so the payload is `res.data`.
 * Every change answers the whole settlement again, which the screens show as it is.
 */
export const settlementService = {
  /** `body`: `{ employeeId, lastWorkingDay, noticeGivenOn, reason, requiredNoticeDays, salaryHeld }`. Nothing is saved. */
  async preview(body) {
    const res = await apiClient.post(`${BASE}/preview`, body);
    return res.data;
  },

  /**
   * W-103.4: the leaver's confirmed exit (`ExitSummary`) the start form fills its empty fields from, or `null` when
   * there is none (the server's 204).
   */
  async exitFacts(employeeId) {
    const res = await apiClient.get(`${BASE}/exit-facts`, { params: { employeeId } });
    return res.status === 204 || !res.data ? null : res.data;
  },

  async start(body) {
    const res = await apiClient.post(BASE, body);
    return res.data;
  },

  /** `status`: DRAFT, APPROVED, PAID or CANCELLED; left out for all. Answers a plain array. */
  async list(status) {
    const res = await apiClient.get(BASE, { params: status ? { status } : {} });
    return Array.isArray(res.data) ? res.data : [];
  },

  async get(id) {
    const res = await apiClient.get(one(id));
    return res.data;
  },

  /** The start fields again; the employee cannot change. */
  async updateHeader(id, body) {
    const res = await apiClient.put(one(id), body);
    return res.data;
  },

  /** `body`: `{ included, amount, reason }`. */
  async updateLine(id, lineId, body) {
    const res = await apiClient.put(line(id, lineId), body);
    return res.data;
  },

  /** `body`: `{ code, label, amount, taxable, deductionType, reason }`; code OTHER_EARNING or DEDUCTION_RECOVERY. */
  async addLine(id, body) {
    const res = await apiClient.post(`${one(id)}/lines`, body);
    return res.data;
  },

  async deleteLine(id, lineId) {
    const res = await apiClient.delete(line(id, lineId));
    return res.data;
  },

  async recalculate(id) {
    const res = await apiClient.post(`${one(id)}/recalculate`);
    return res.data;
  },

  async cancel(id, reason) {
    const res = await apiClient.post(`${one(id)}/cancel`, { reason });
    return res.data;
  },

  async approve(id) {
    const res = await apiClient.post(`${one(id)}/approve`);
    return res.data;
  },

  /** The signed-in leaver's own settlement, or `null` when there is none to show (the server's 404). */
  async own() {
    try {
      const res = await apiClient.get(OWN);
      return res.data || null;
    } catch (err) {
      if ((err?.status ?? err?.response?.status) === 404) return null;
      throw err;
    }
  },

  /** `{ leaveDayRate, noticeDayRate }`. */
  async getSetting() {
    const res = await apiClient.get(SETTING);
    return res.data;
  },

  async saveSetting(body) {
    const res = await apiClient.put(SETTING, body);
    return res.data;
  },

  /** `{ wageBase }` (W-91). */
  async getGratuitySetting() {
    const res = await apiClient.get(GRATUITY_SETTING);
    return res.data;
  },

  async saveGratuitySetting(body) {
    const res = await apiClient.put(GRATUITY_SETTING, body);
    return res.data;
  },
};
