import { apiClient } from '@shared/api/client.js';

/**
 * Public API client for previewing and confirming single-use email approval links.
 */
export const emailActionService = {
  async preview(token) {
    const res = await apiClient.get('/v1/approvals/email-action/preview', {
      params: { token },
    });
    return res?.data ?? res;
  },

  async confirm(token, comment) {
    const res = await apiClient.post('/v1/approvals/email-action/confirm', {
      token,
      comment,
    });
    return res?.data ?? res;
  },
};
