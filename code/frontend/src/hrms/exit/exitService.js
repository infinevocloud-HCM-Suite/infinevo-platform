import { apiClient } from '@shared/api/client';

const BASE = '/v1/hrms/exits';
const ME = '/v1/me/exit';
const SETTINGS = '/v1/hrms/exit-settings';

const one = (id) => `${BASE}/${encodeURIComponent(id)}`;

/**
 * Exit process API (W-103 §9), one method per endpoint of `ExitController`, `MyExitController` and
 * `ExitSettingController`. These endpoints answer the record bare, in camelCase, with no envelope, so every call
 * returns `res.data`. Errors reject with the client's error object: `message`, `status`, `fieldErrors`.
 */
export const exitService = {
  /** `filter`: `open`, `due` or `all`. A manager gets only their direct reports. */
  async list(filter = 'open') {
    const params = filter === 'due' ? { due: true } : filter === 'open' ? { open: true } : {};
    const res = await apiClient.get(BASE, { params });
    return Array.isArray(res.data) ? res.data : [];
  },

  async get(id) {
    const res = await apiClient.get(one(id));
    return res.data;
  },

  /** `body`: `{ employeeId, reason, noticeDate, lastWorkingDay, requiredNoticeDays, note }`. Saved confirmed. */
  async record(body) {
    const res = await apiClient.post(BASE, body);
    return res.data;
  },

  /** `body`: `{ reason, noticeDate, lastWorkingDay, requiredNoticeDays, note }`; a field left out keeps its value. */
  async update(id, body) {
    const res = await apiClient.put(one(id), body);
    return res.data;
  },

  /** The leaver's manager agrees; `body`: `{ lastWorkingDay, note }`, both optional. */
  async agree(id, body = {}) {
    const res = await apiClient.post(`${one(id)}/agree`, body);
    return res.data;
  },

  /** HR confirms; `body`: `{ lastWorkingDay, requiredNoticeDays, note }`, all optional. */
  async confirm(id, body = {}) {
    const res = await apiClient.post(`${one(id)}/confirm`, body);
    return res.data;
  },

  async cancel(id, reason) {
    const res = await apiClient.post(`${one(id)}/cancel`, { reason });
    return res.data;
  },

  async markLeft(id) {
    const res = await apiClient.post(`${one(id)}/mark-left`);
    return res.data;
  },

  /** `status`: DONE, WAIVED (with the reason as `note`) or PENDING to reopen. */
  async updateClearance(id, itemId, status, note) {
    const res = await apiClient.put(`${one(id)}/clearance/${encodeURIComponent(itemId)}`, { status, note });
    return res.data;
  },

  /** `kind`: `experience` or `relieving`. A 409 says why it is not ready yet. */
  async letter(id, kind) {
    const res = await apiClient.get(`${one(id)}/letters/${encodeURIComponent(kind)}`);
    return res.data;
  },

  // ── The employee's own

  /** `{ exit, suggestedLastWorkingDay, noticePeriodDays, canResign }`. */
  async mine() {
    const res = await apiClient.get(ME);
    return res.data;
  },

  /** `body`: `{ lastWorkingDay, note }`. */
  async resign(body) {
    const res = await apiClient.post(ME, body);
    return res.data;
  },

  async withdraw() {
    const res = await apiClient.post(`${ME}/withdraw`);
    return res.data;
  },

  async ownLetter(kind) {
    const res = await apiClient.get(`${ME}/letters/${encodeURIComponent(kind)}`);
    return res.data;
  },

  // ── Exit settings

  async settings() {
    const res = await apiClient.get(SETTINGS);
    return res.data;
  },

  /** `body`: `{ signatoryName, signatoryTitle }`. */
  async saveSettings(body) {
    const res = await apiClient.put(SETTINGS, body);
    return res.data;
  },

  async items() {
    const res = await apiClient.get(`${SETTINGS}/items`);
    return Array.isArray(res.data) ? res.data : [];
  },

  /** `body`: `{ title, description, managerMayTick, active, sortOrder }`. */
  async createItem(body) {
    const res = await apiClient.post(`${SETTINGS}/items`, body);
    return res.data;
  },

  async updateItem(itemId, body) {
    const res = await apiClient.put(`${SETTINGS}/items/${encodeURIComponent(itemId)}`, body);
    return res.data;
  },
};
