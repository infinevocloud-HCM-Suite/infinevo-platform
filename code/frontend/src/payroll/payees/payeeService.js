import { apiClient } from '@shared/api/client.js';
import { tdsRateService } from '../settings/tdsRateService.js';

const BASE = '/v1/payroll/payees';
const enc = encodeURIComponent;
const data = (res) => res.data?.data ?? res.data;

/**
 * The five payment kinds (W-125.5), used when the rates list cannot be read: HR holds `payroll.payee.manage`
 * but may lack the TDS rates read.
 */
export const FALLBACK_KINDS = [
  { kind_code: 'PROFESSIONAL_FEES', name: 'Professional fees' },
  { kind_code: 'TECHNICAL_FEES', name: 'Technical services' },
  { kind_code: 'CONTRACTOR_INDIVIDUAL', name: 'Contractor – individual or HUF' },
  { kind_code: 'CONTRACTOR_OTHER', name: 'Contractor – firm, company or other' },
  { kind_code: 'DIRECTOR_FEES', name: 'Director sitting fees' },
];

/** Drops blank filters so the query carries only what was chosen. */
function cleanParams(filters) {
  const params = {};
  Object.entries(filters || {}).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '' && v !== 'ALL') params[k] = typeof v === 'string' ? v.trim() : v;
  });
  return params;
}

/**
 * W-125.6: payees (consultants, contractors and directors paid outside the pay run) and their lower-deduction
 * certificates. Filters: `type`, `kind`, `status`, `pan_status`, `q`.
 */
export const payeeService = {
  async list(filters) {
    const params = cleanParams(filters);
    const res = await apiClient.get(BASE, Object.keys(params).length ? { params } : undefined);
    return data(res) ?? [];
  },

  async get(id) {
    return data(await apiClient.get(`${BASE}/${enc(id)}`));
  },

  async create(body) {
    return data(await apiClient.post(BASE, body));
  },

  async update(id, body) {
    return data(await apiClient.put(`${BASE}/${enc(id)}`, body));
  },

  /** `closedOn` is `YYYY-MM-DD`; it may be in the future. */
  async close(id, closedOn) {
    return data(await apiClient.post(`${BASE}/${enc(id)}/close`, { closed_on: closedOn }));
  },

  async reopen(id) {
    return data(await apiClient.post(`${BASE}/${enc(id)}/reopen`));
  },

  async certificates(id) {
    return data(await apiClient.get(`${BASE}/${enc(id)}/certificates`)) ?? [];
  },

  async addCertificate(id, body) {
    return data(await apiClient.post(`${BASE}/${enc(id)}/certificates`, body));
  },

  async updateCertificate(id, certId, body) {
    return data(await apiClient.put(`${BASE}/${enc(id)}/certificates/${enc(certId)}`, body));
  },

  async retireCertificate(id, certId) {
    return data(await apiClient.post(`${BASE}/${enc(id)}/certificates/${enc(certId)}/retire`));
  },

  /** `[{ kind_code, name, suggested_rate_percent }]` from the TDS rates list; the static five when that read is refused or fails. */
  async kinds() {
    try {
      const rows = await tdsRateService.list();
      const kinds = (Array.isArray(rows) ? rows : [])
        .filter((r) => r?.kind_code)
        .map((r) => ({
          kind_code: r.kind_code,
          name: r.name || r.kind_code,
          suggested_rate_percent: r.suggested?.rate_percent ?? null,
        }));
      return kinds.length ? kinds : FALLBACK_KINDS;
    } catch {
      return FALLBACK_KINDS;
    }
  },
};
