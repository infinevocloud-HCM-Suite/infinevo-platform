import { apiClient } from '@shared/api/client.js';

function unwrapList(res) {
  return Array.isArray(res?.data) ? res.data : Array.isArray(res) ? res : [];
}

function unwrapItem(res) {
  return res?.data ?? res;
}

/**
 * Roles & actions service (D-73, W-126.1, W-126.2).
 * Reads require `core.role.read`; create, update, clone, archive and menu preview require `core.role.manage`.
 */
export const rolesService = {
  /** `GET /v1/roles` - `[RoleResponse]`: id, tenantId, code, name, system, protected, actionCodes, archivedAt, userCount. */
  async list({ includeArchived = false } = {}) {
    const res = await apiClient.get(
      '/v1/roles',
      includeArchived ? { params: { includeArchived: true } } : undefined,
    );
    return unwrapList(res);
  },

  /** `GET /v1/actions` - the catalogue, `[ActionResponse]`: code, name, module, description. */
  async actions() {
    const res = await apiClient.get('/v1/actions');
    return unwrapList(res);
  },

  /** Alias for `actions()` matching the W-126.2 spec naming. */
  async listActions() {
    return this.actions();
  },

  /** `POST /v1/roles` - creates a new configurable role. */
  async create(payload) {
    const res = await apiClient.post('/v1/roles', payload);
    return unwrapItem(res);
  },

  /** `PUT /v1/roles/{id}` - updates name and actionCodes of a configurable role. */
  async update(id, payload) {
    const res = await apiClient.put(`/v1/roles/${id}`, payload);
    return unwrapItem(res);
  },

  /** `POST /v1/roles/{id}/clone` - clones any role into a new configurable role. */
  async clone(id, payload) {
    const res = await apiClient.post(`/v1/roles/${id}/clone`, payload);
    return unwrapItem(res);
  },

  /** `DELETE /v1/roles/{id}` - deletes an unused configurable role or archives one held by users. */
  async remove(id) {
    await apiClient.delete(`/v1/roles/${id}`);
  },

  /** `GET /v1/navigation/preview?actions=...` - `[{ label, path }]` screens unlocked by the given actions. */
  async previewMenu(actionCodes) {
    const list = Array.isArray(actionCodes) ? actionCodes.filter(Boolean) : [];
    if (list.length === 0) {
      return [];
    }
    const res = await apiClient.get('/v1/navigation/preview', {
      params: { actions: list.join(',') },
    });
    return unwrapList(res);
  },
};
