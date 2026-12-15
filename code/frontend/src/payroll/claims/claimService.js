import { apiClient } from '@shared/api/client';

const ME = '/v1/me/reimbursement-claims';
const OFFICER = '/v1/payroll/reimbursement-claims';

/** Receipt upload constraints matching core document store (PDF, PNG, JPG up to 10 MB). */
export const MAX_RECEIPT_BYTES = 10 * 1024 * 1024;
export const ACCEPTED_RECEIPT_TYPES = '.pdf,.png,.jpg,.jpeg';

/**
 * Reimbursement claims (W-47.4 §5, W-35.1 §4).
 *
 * Every payroll reply is `{ status, message, data }` and apiClient hands back the axios response,
 * so the payload is `res.data.data` (the pattern of `tax/taxSettingsService.js:18-19`). Not
 * `createService`: it returns the envelope. A paged reply is Spring's `Page` - rows in
 * `content`, the count in `totalElements`.
 */
export const claimService = {
  /** The components the signed-in employee may claim against: `[{id, code, name, max_limit}]`. */
  async components() {
    const res = await apiClient.get(`${ME}/components`);
    return res.data.data;
  },

  /** `body`: `{ reimbursement_id, requested_amount (string, 2 decimals), bill_date, description, document_id }`. */
  async submit(body) {
    const res = await apiClient.post(ME, body);
    return res.data.data;
  },

  async listOwn() {
    const res = await apiClient.get(ME);
    return res.data.data;
  },

  async getOwn(id) {
    const res = await apiClient.get(`${ME}/${encodeURIComponent(id)}`);
    return res.data.data;
  },

  async updateOwn(id, body) {
    const res = await apiClient.put(`${ME}/${encodeURIComponent(id)}`, body);
    return res.data.data;
  },

  async deleteOwn(id) {
    const res = await apiClient.delete(`${ME}/${encodeURIComponent(id)}`);
    return res.data.data;
  },

  /** Officer list. Empty filters are left off the query. */
  async list(params = {}) {
    const { employeeId, status, from, to, page = 0, size = 25 } = params;
    const query = { page, size };
    if (employeeId) query.employeeId = employeeId;
    if (status) query.status = status;
    if (from) query.from = from;
    if (to) query.to = to;
    const res = await apiClient.get(OFFICER, { params: query });
    return res.data.data;
  },

  async get(id) {
    const res = await apiClient.get(`${OFFICER}/${encodeURIComponent(id)}`);
    return res.data.data;
  },

  /**
   * Employees matching `q`, for the employee pickers. Core's `GET /v1/employees` answers a bare
   * `Page` with no envelope (`core/.../EmployeeController.java:71-79`), so this reads `res.data`.
   * Payroll reaches core over HTTP only, never by import.
   */
  async searchEmployees(q = '', { employmentNature } = {}) {
    const params = { size: 20 };
    if (q) params.q = q;
    if (employmentNature) params.employmentNature = employmentNature;
    const res = await apiClient.get('/v1/employees', { params });
    return res.data?.content ?? [];
  },

  /** One employee by id (core's `GET /v1/employees/{id}`), to name a value the search did not return. */
  async getEmployee(id) {
    const res = await apiClient.get(`/v1/employees/${encodeURIComponent(id)}`);
    return res.data;
  },

  /** Upload a payment receipt (core's `POST /v1/documents?kind=REIMBURSEMENT_RECEIPT`, no envelope). */
  async uploadReceipt(file) {
    const formData = new FormData();
    formData.append('file', file);
    const res = await apiClient.post('/v1/documents?kind=REIMBURSEMENT_RECEIPT', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
    });
    return res.data;
  },

  /** Fetch receipt metadata (core's `GET /v1/documents/{id}`, no envelope). */
  async getDocument(id) {
    const res = await apiClient.get(`/v1/documents/${encodeURIComponent(id)}`);
    return res.data;
  },

  /** Fetch a short-lived signed download URL for a receipt (core's `GET /v1/documents/{id}/link`, no envelope). */
  async receiptLink(id) {
    const res = await apiClient.get(`/v1/documents/${encodeURIComponent(id)}/link`);
    return res.data;
  },

  /** Fetch approval trail for a claim's approval instance (core's `GET /v1/approvals/{id}/history`, no envelope). */
  async approvalHistory(instanceId) {
    const res = await apiClient.get(`/v1/approvals/${encodeURIComponent(instanceId)}/history`);
    return res.data;
  },

  /** Fetch receipt bytes as a Blob + metadata so the UI can preview inline without auto-downloading. */
  async fetchReceiptBlob(id) {
    const [link, doc] = await Promise.all([
      this.receiptLink(id),
      this.getDocument(id).catch(() => null),
    ]);
    if (!link?.url) {
      throw new Error('Receipt link is unavailable');
    }
    const response = await fetch(link.url);
    if (!response.ok) {
      throw new Error(`Could not load the receipt (${response.status})`);
    }
    const blob = await response.blob();
    const filename = doc?.originalFilename || doc?.fileName || doc?.filename || 'receipt';
    const contentType = blob.type || doc?.contentType || 'application/octet-stream';
    return { blob, filename, contentType };
  },
};
