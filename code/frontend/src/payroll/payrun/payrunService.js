import { apiClient } from '@shared/api/client.js';

const BASE_PATH = '/v1/payroll/payruns';

// Every payroll pay run endpoint answers `{ status, message, data }` (PayRunApiResponse,
// CONVENTIONS.md §3); apiClient hands back the axios response, so the payload is two levels in.
function unwrap(res) {
  return res.data.data;
}

/**
 * Pay run API service (W-47.2 §5, W-29.1, W-29.2, W-29.4, W-30.2, W-36.2).
 * Every endpoint mapped 1-to-1 with backend controller contracts.
 */
export const payrunService = {
  /**
   * Paged list of pay runs filtered by status and runType.
   */
  async list(params = {}) {
    const { status, runType, page = 0, size = 20 } = params;
    const query = { page, size };
    if (status) query.status = status;
    if (runType && runType !== 'ALL') query.runType = runType;

    const res = await apiClient.get(BASE_PATH, { params: query });
    return unwrap(res);
  },

  /**
   * Get single pay run by ID with compute and progress stats.
   */
  async get(id) {
    const res = await apiClient.get(`${BASE_PATH}/${id}`);
    return unwrap(res);
  },

  /**
   * Create regular pay run for a period (e.g. { period: '2026-10' }).
   */
  async create(body) {
    const res = await apiClient.post(BASE_PATH, body);
    return unwrap(res);
  },

  /**
   * Create off-cycle pay run ({ payDate, employeeIds, notes }).
   */
  async createOffCycle(body) {
    const payload = {
      payDate: body.payDate || body.pay_date,
      employeeIds: body.employeeIds || body.employee_ids,
      notes: body.notes || '',
    };
    const res = await apiClient.post(`${BASE_PATH}/off-cycle`, payload);
    return unwrap(res);
  },

  /**
   * Export pay run employee lines as an XLSX file (R-04).
   * @param {string} id Payrun ID
   * @returns {Promise<Blob>}
   */
  async export(id) {
    const res = await apiClient.get(`${BASE_PATH}/${id}/export`, {
      responseType: 'blob',
    });
    return res.data;
  },

  /**
   * Download ESI monthly return (W-95).
   * @param {string} id Payrun ID
   * @param {string} [format='XLSX'] 'XLSX' | 'CSV'
   * @returns {Promise<Blob>}
   */
  async downloadEsiReturn(id, format = 'XLSX') {
    const res = await apiClient.get(`${BASE_PATH}/${id}/reports/esi`, {
      params: { format },
      responseType: 'blob',
    });
    return res.data;
  },

  /**
   * Download state-wise Professional Tax return (W-95).
   * @param {string} id Payrun ID
   * @param {string} [format='XLSX'] 'XLSX' | 'CSV'
   * @param {string} [state] Optional state code filter (e.g. 'KA')
   * @returns {Promise<Blob>}
   */
  async downloadPtReturn(id, format = 'XLSX', state) {
    const params = { format };
    if (state) params.state = state;
    const res = await apiClient.get(`${BASE_PATH}/${id}/reports/pt`, {
      params,
      responseType: 'blob',
    });
    return res.data;
  },

  /**
   * List employees considered in this run, paged with optional inclusion filter.
   */
  async employees(id, params = {}) {
    const { inclusion, page = 0, size = 50 } = params;
    const query = { page, size };
    if (inclusion && inclusion !== 'ALL') query.inclusion = inclusion;

    const res = await apiClient.get(`${BASE_PATH}/${id}/employees`, { params: query });
    return unwrap(res);
  },

  /**
   * Lines for a single employee in a run.
   */
  async lines(id, employeeId) {
    const res = await apiClient.get(`${BASE_PATH}/${id}/employees/${employeeId}/lines`);
    return unwrap(res);
  },

  /**
   * Trigger async compute on worker (returns 202 { job_id }).
   */
  async compute(id) {
    const res = await apiClient.post(`${BASE_PATH}/${id}/compute`);
    return unwrap(res);
  },

  /**
   * Write the scheduled earnings due in the run's month onto the ledger (W-73.6 follow-up): for a
   * schedule added after the run was created, or dated into a month whose run already existed.
   * Regular runs before APPROVED only; idempotent. Returns { written }.
   */
  async refreshScheduledEarnings(id) {
    const res = await apiClient.post(`${BASE_PATH}/${id}/refresh-scheduled-earnings`);
    return unwrap(res);
  },

  /**
   * Lock a draft run.
   */
  async lock(id) {
    const res = await apiClient.post(`${BASE_PATH}/${id}/lock`);
    return unwrap(res);
  },

  /**
   * Cancel a draft, locked or approved run. A paid run is never cancelled (W-36.2 §13 decision 9).
   */
  async cancel(id) {
    const res = await apiClient.post(`${BASE_PATH}/${id}/cancel`);
    return unwrap(res);
  },

  /**
   * Approve a computed run (W-36.2): `COMPUTED → APPROVED`.
   */
  async approve(id) {
    const res = await apiClient.post(`${BASE_PATH}/${id}/approve`);
    return unwrap(res);
  },

  /**
   * Pay an approved run and release its payslips (W-36.2): `APPROVED → PAID`.
   * @param {string} id Payrun ID
   * @param {string} paidOn `YYYY-MM-DD`, not in the future and not before the period start
   */
  async pay(id, paidOn) {
    const res = await apiClient.post(`${BASE_PATH}/${id}/pay`, { paid_on: paidOn });
    return unwrap(res);
  },

  /**
   * Save inputs for an off-cycle run.
   * @param {string} id Payrun ID
   * @param {Array<{employeeId: string, kind: string, amount: number|string, sourceRef: string}>} rows
   */
  async addInputs(id, rows) {
    const payload = (rows || []).map((r) => ({
      employeeId: r.employeeId || r.employee_id,
      kind: r.kind,
      amount: r.amount,
      sourceRef: r.sourceRef || r.source_ref,
    }));
    const res = await apiClient.post(`${BASE_PATH}/${id}/inputs`, payload);
    return unwrap(res);
  },

  /**
   * Names for the employees of a run page, as `Map<employeeId, "First Last">` (W-47.2 §14 decision 3).
   * The run's rows carry the employee number only, and `q` matches one prefix, so this reads the
   * tenant's employees a page of 100 at a time - one call for a company of up to 100 - and stops as
   * soon as every id asked for is named. Leavers are included: a past run still names them.
   */
  async employeeNames(employeeIds) {
    const wanted = new Set((employeeIds || []).filter(Boolean));
    const names = new Map();
    for (let page = 0; wanted.size > 0; page++) {
      const res = await apiClient.get('/v1/employees', {
        params: { page, size: 100, includeDeleted: true },
      });
      const data = res?.data || {};
      (data.content || []).forEach((emp) => {
        if (wanted.has(emp.id)) {
          names.set(emp.id, [emp.firstName, emp.lastName].filter(Boolean).join(' '));
          wanted.delete(emp.id);
        }
      });
      if (data.last !== false || (data.content || []).length === 0) break;
    }
    return names;
  },

  /**
   * Compare pay run lines against PREVIOUS_COMPUTE or LAST_PAID (W-114.36).
   */
  async comparison(id, withTarget = 'PREVIOUS_COMPUTE') {
    const res = await apiClient.get(`${BASE_PATH}/${id}/comparison`, {
      params: { with: withTarget },
    });
    return unwrap(res);
  },

  /**
   * List pre-compute and post-compute checks for a pay run (W-114.35).
   */
  async checks(id) {
    const res = await apiClient.get(`${BASE_PATH}/${id}/checks`);
    return unwrap(res);
  },

  /**
   * List what changed since the run was computed (or inclusion changes if never computed) (W-114.34).
   */
  async changes(id) {
    const res = await apiClient.get(`${BASE_PATH}/${id}/changes`);
    return unwrap(res);
  },

  /**
   * Re-decide inclusion and queue compute without cancelling (W-114.34).
   */
  async refresh(id) {
    const res = await apiClient.post(`${BASE_PATH}/${id}/refresh`);
    return unwrap(res);
  },

  /**
   * Search employees by query for off-cycle employee select.
   * Note: Module boundary rule forbids importing from @core, so this calls core API path directly.
   */
  async searchEmployees(q = '') {
    const res = await apiClient.get('/v1/employees', { params: { q } });
    const data = res?.data !== undefined ? res.data : res;
    return data?.content || (Array.isArray(data) ? data : []);
  },

  /**
   * Download bank salary payment file for an approved or paid pay run as Blob (W-88).
   * @param {string} id Payrun ID
   * @returns {Promise<Blob>}
   */
  async exportBankFile(id) {
    const res = await apiClient.get(`${BASE_PATH}/${id}/bank-file`, {
      responseType: 'blob',
    });
    const blob = res.data;
    if (blob && typeof blob === 'object') {
      const getHeader = (name) => res.headers?.[name.toLowerCase()] ?? res.headers?.[name];
      blob.totalEmployees = Number(getHeader('X-BankFile-Total-Employees') || 0);
      blob.exportedEmployees = Number(getHeader('X-BankFile-Exported-Employees') || 0);
      blob.omittedEmployees = Number(getHeader('X-BankFile-Omitted-Employees') || 0);
      blob.fileTotal = getHeader('X-BankFile-File-Total') ?? null;
      blob.runNetPay = getHeader('X-BankFile-Run-Net-Pay') ?? null;
      const omittedNumbers = getHeader('X-BankFile-Omitted-Employee-Numbers');
      blob.omittedEmployeeNumbers = omittedNumbers ? String(omittedNumbers).split(',').filter(Boolean) : [];
    }
    return blob;
  },
};
