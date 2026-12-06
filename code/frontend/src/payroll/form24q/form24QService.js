import { apiClient } from '@shared/api/client';
import { fyForApi } from '../tax/financialYear';

const CHALLANS = '/v1/payroll/compliance/challans';
const RETURN = '/v1/payroll/compliance/24q';
const DEDUCTOR = '/v1/payroll/settings/tax-deductor';
const FORM_140 = '/v1/payroll/compliance/140';

const data = (res) => res.data?.data;
const enc = encodeURIComponent;

/**
 * W-125.10: the form goes to the server only when it is Form 140, so Form 138 calls stay exactly as before (the server
 * reads no form as 138).
 */
const withForm = (params, form) => (form && String(form) !== '138' ? { ...params, form: String(form) } : params);
const formParams = (form) => (form && String(form) !== '138' ? { params: { form: String(form) } } : undefined);

/**
 * W-89: the quarterly TDS return on salary — challans, their allocation to employees' TDS, the quarter's
 * statement (Annexure I), the year's salary statement (Annexure II) and the Form 138 portal file.
 * Financial years go to the API as 'YYYY-YYYY'. W-125.10 adds Form 140 (consultants and contractors): challans,
 * filed quarters and allocations per form, and the Form 140 statement.
 */
export const form24QService = {
  async listChallans(fy, quarter, form) {
    const params = { financialYear: fyForApi(fy) };
    if (quarter) params.quarter = quarter;
    return data(await apiClient.get(CHALLANS, { params: withForm(params, form) })) ?? [];
  },

  async createChallan(payload) {
    return data(await apiClient.post(CHALLANS, { ...payload, financialYear: fyForApi(payload.financialYear) }));
  },

  async updateChallan(id, payload) {
    return data(
      await apiClient.put(`${CHALLANS}/${enc(id)}`, { ...payload, financialYear: fyForApi(payload.financialYear) }),
    );
  },

  async deleteChallan(id) {
    await apiClient.delete(`${CHALLANS}/${enc(id)}`);
  },

  /** Employees with TDS on the challan's quarter's runs, with what is covered here, elsewhere and still open. */
  async candidates(challanId) {
    return data(await apiClient.get(`${CHALLANS}/${enc(challanId)}/allocation-candidates`)) ?? [];
  },

  /** Sets this challan's amount for each employee of one run; 0 removes it. */
  async allocate(challanId, payRunId, items) {
    return data(
      await apiClient.post(`${CHALLANS}/${enc(challanId)}/allocate`, {
        payRunId,
        employeeAllocations: items.map((i) => ({
          employeeId: i.employeeId,
          taxAmount: i.amount,
          surchargeAmount: 0,
          cessAmount: 0,
        })),
      }),
    );
  },

  /** W-125.10: a Form 140 challan's open payee TDS deductions of its quarter, with what is covered here and elsewhere. */
  async deductionCandidates(challanId) {
    return data(await apiClient.get(`${CHALLANS}/${enc(challanId)}/deduction-candidates`)) ?? [];
  },

  /** W-125.10: sets this Form 140 challan's amount for each deduction, as tax; 0 removes it. */
  async allocateDeductions(challanId, items) {
    return data(
      await apiClient.post(`${CHALLANS}/${enc(challanId)}/allocate-deductions`, {
        deductionAllocations: items.map((i) => ({
          deductionId: i.deductionId,
          taxAmount: i.amount,
          surchargeAmount: 0,
          cessAmount: 0,
        })),
      }),
    );
  },

  async deductionAllocations(challanId) {
    return data(await apiClient.get(`${CHALLANS}/${enc(challanId)}/deduction-allocations`)) ?? [];
  },

  async returns(fy, form) {
    return (
      data(
        await apiClient.get(`${CHALLANS}/returns`, { params: withForm({ financialYear: fyForApi(fy) }, form) }),
      ) ?? []
    );
  },

  async markFiled(fy, quarter, tokenNumber, filedOn, form) {
    const url = `${CHALLANS}/returns/${enc(fyForApi(fy))}/${enc(quarter)}`;
    const config = formParams(form);
    return data(
      config
        ? await apiClient.post(url, { tokenNumber, filedOn }, config)
        : await apiClient.post(url, { tokenNumber, filedOn }),
    );
  },

  async reopen(fy, quarter, form) {
    const url = `${CHALLANS}/returns/${enc(fyForApi(fy))}/${enc(quarter)}`;
    const config = formParams(form);
    if (config) await apiClient.delete(url, config);
    else await apiClient.delete(url);
  },

  /** W-125.10: the Form 140 statement of a quarter — rows, totals, problems. Tax year 2026-27 on. */
  async getForm140Preview(fy, quarter) {
    return data(await apiClient.get(`${FORM_140}/${enc(fyForApi(fy))}/${enc(quarter)}`));
  },

  /** W-125.10: the Form 140 statement as CSV. The portal file ('TXT') is refused until Protean publishes the layout. */
  async exportForm140(fy, quarter, format = 'CSV') {
    const res = await apiClient.get(`${FORM_140}/${enc(fyForApi(fy))}/${enc(quarter)}/export`, {
      params: { format },
      responseType: 'blob',
    });
    return res.data;
  },

  async getAnnexure1Preview(fy, quarter) {
    return data(await apiClient.get(`${RETURN}/${enc(fyForApi(fy))}/${enc(quarter)}/annexure-1`));
  },

  /** 'CSV' for the statement, 'TXT' for the Form 138 portal file. */
  async exportAnnexure1(fy, quarter, format = 'CSV') {
    const res = await apiClient.get(`${RETURN}/${enc(fyForApi(fy))}/${enc(quarter)}/annexure-1/export`, {
      params: { format },
      responseType: 'blob',
    });
    return res.data;
  },

  async getAnnexure2Preview(fy) {
    return data(await apiClient.get(`${RETURN}/${enc(fyForApi(fy))}/annexure-2`));
  },

  async exportAnnexure2(fy) {
    const res = await apiClient.get(`${RETURN}/${enc(fyForApi(fy))}/annexure-2/export`, {
      params: { format: 'CSV' },
      responseType: 'blob',
    });
    return res.data;
  },

  /** The deductor's details, or null when none are saved yet. */
  async getDeductor() {
    try {
      return data(await apiClient.get(DEDUCTOR));
    } catch (err) {
      if (err?.status === 404) return null;
      throw err;
    }
  },

  async saveDeductor(body) {
    return data(await apiClient.put(DEDUCTOR, body));
  },
};

/** Saves a downloaded file. */
export function saveFile(blob, fileName) {
  const url = window.URL.createObjectURL(blob instanceof Blob ? blob : new Blob([blob]));
  const link = document.createElement('a');
  link.href = url;
  link.setAttribute('download', fileName);
  document.body.appendChild(link);
  link.click();
  link.remove();
  window.URL.revokeObjectURL(url);
}
