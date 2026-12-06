import { apiClient } from '@shared/api/client.js';

const BASE = '/v1/payroll/payee-bills';
const enc = encodeURIComponent;
const data = (res) => res.data?.data ?? res.data;

/** Drops blank filters so the query carries only what was chosen. */
function cleanParams(filters) {
  const params = {};
  Object.entries(filters || {}).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '' && v !== 'ALL') params[k] = typeof v === 'string' ? v.trim() : v;
  });
  return params;
}

/**
 * W-125.7: payee bills with TDS (`PayeeBillController`). Reads take `payroll.payee.read`; writes take
 * `payroll.payee_bill.manage`; approve takes `payroll.payee_bill.approve`. List filters: `payee_id`, `kind`,
 * `status`, `financial_year` ("2026-2027"), `quarter` (Q1..Q4).
 */
export const payeeBillService = {
  async list(filters) {
    const params = cleanParams(filters);
    const res = await apiClient.get(BASE, Object.keys(params).length ? { params } : undefined);
    return data(res) ?? [];
  },

  async get(id) {
    return data(await apiClient.get(`${BASE}/${enc(id)}`));
  },

  /** The TDS a saved draft would get if approved now. */
  async previewSaved(id) {
    return data(await apiClient.get(`${BASE}/${enc(id)}/preview`));
  },

  /** The TDS an unsaved bill request would get; nothing is saved. */
  async preview(body) {
    return data(await apiClient.post(`${BASE}/preview`, body));
  },

  async create(body) {
    return data(await apiClient.post(BASE, body));
  },

  async update(id, body) {
    return data(await apiClient.put(`${BASE}/${enc(id)}`, body));
  },

  /** `{ payee_id, kind_code?, credit_date, amount, tds_amount, certificate_id?, description? }`. */
  async opening(body) {
    return data(await apiClient.post(`${BASE}/opening`, body));
  },

  async approve(id) {
    return data(await apiClient.post(`${BASE}/${enc(id)}/approve`));
  },

  /** `{ paid_on, payment_mode, payment_reference }`; the reference may be left out for cash. */
  async markPaid(id, body) {
    return data(await apiClient.post(`${BASE}/${enc(id)}/paid`, body));
  },

  async cancel(id, reason) {
    return data(await apiClient.post(`${BASE}/${enc(id)}/cancel`, { reason: reason || null }));
  },

  /**
   * W-125.9: approved timesheet hours of a linked payee in `[from, to]` (`YYYY-MM-DD`; both left out → last calendar
   * month) and what a bill would come to. 409 "Timesheets are not available" when the build has no HRMS.
   */
  async timesheetHours(payeeId, from, to) {
    const params = cleanParams({ from, to });
    const res = await apiClient.get(
      `/v1/payroll/payees/${enc(payeeId)}/timesheet-hours`,
      Object.keys(params).length ? { params } : undefined
    );
    return data(res);
  },

  /** The TDS a bill from timesheet hours would get; nothing is saved. Body as `createFromTimesheet`. */
  async previewFromTimesheet(body) {
    return data(await apiClient.post(`${BASE}/from-timesheet/preview`, body));
  },

  /** `{ payee_id, from, to, credit_date?, invoice_number?, gst_amount?, gst_shown_separately?, description? }` → the draft bill. */
  async createFromTimesheet(body) {
    return data(await apiClient.post(`${BASE}/from-timesheet`, body));
  },

  /** Ledger rows of a quarter, or of the whole year when `quarter` is blank. */
  async deductions(financialYear, quarter) {
    const params = cleanParams({ financial_year: financialYear, quarter });
    return data(await apiClient.get(`${BASE}/deductions`, { params })) ?? [];
  },
};
