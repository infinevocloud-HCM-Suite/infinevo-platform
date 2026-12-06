import { apiClient } from '@shared/api/client';
import { fyForApi } from '../tax/financialYear';

const BASE = '/v1/payroll/compliance/131';

/**
 * Form 131 TDS statements per payee per quarter (W-125.11 §5). Rendered on each request; nothing is stored.
 * The year goes to the server in the long form ('2026-2027'); the quarter is 'Q1'..'Q4'.
 */
export const form131Service = {
  /** The payees with TDS in the quarter, with the quarter's filed status, token and due date. */
  async payees(fy, quarter) {
    const res = await apiClient.get(
      `${BASE}/${encodeURIComponent(fyForApi(fy))}/${encodeURIComponent(quarter)}`,
    );
    return res.data?.data;
  },

  /** One payee's Form 131 statement for the quarter. */
  async statement(fy, quarter, payeeId) {
    const res = await apiClient.get(
      `${BASE}/${encodeURIComponent(fyForApi(fy))}/${encodeURIComponent(quarter)}/payees/${encodeURIComponent(payeeId)}`,
    );
    return res.data?.data;
  },
};
