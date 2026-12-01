/**
 * Semantic chart colour mapping from the active Ant Design theme tokens (W-121 §3).
 *
 * No hex literals: every colour comes from `theme.useToken()` so charts stay aligned with
 * `StatusDot` and `STATUS_TAGS` across Payroll (`W-121`), HRMS (`W-122`) and the portal (`W-123`).
 *
 * @param {object} token Ant Design design token object from `theme.useToken()`
 * @returns {{ positive: string, warning: string, danger: string, primary: string, muted: string }}
 */
export function chartColors(token) {
  return {
    positive: token.colorSuccess,
    warning: token.colorWarning,
    danger: token.colorError,
    primary: token.colorPrimary,
    muted: token.colorTextSecondary,
  };
}
