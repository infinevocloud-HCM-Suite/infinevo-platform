package com.infinevo.shared.security;

import java.util.List;

/**
 * The application endpoints reachable with no bearer token — the reviewed exception list of
 * {@code D-22} ({@code docs/target-state/05-azure-architecture.md} section 7a).
 *
 * <p><strong>One list, read by every place that decides.</strong> Three do: {@link ResourceServerConfig}
 * lets the request through security, {@code TenantContextFilter} lets it through without a tenant,
 * and {@code TenantBindingAutoConfiguration}'s fallback chain does the first job in a context with no
 * resource server. W-10 found two such lists drifting apart twice — a liveness probe permitted by one
 * and refused {@code 401} by the other — so this is the only place a path is added.
 *
 * <p><strong>Exact paths, never prefixes.</strong> A prefix grant publishes every controller later
 * mapped beneath it. That is how the frozen system came to serve payslips to anyone:
 * {@code /api/public/**} is open in its security config
 * ({@code legacy/Payroll-Bend-SBoot/.../config/SecurityConfig.java:26}), and a test controller mapped
 * under it mints a valid payslip link for any ids it is given
 * ({@code legacy/Payroll-Bend-SBoot/.../controller/payruns/PublicPayslipController.java:69-77}).
 *
 * <p>Health probes are not here: they are infrastructure, not application endpoints, and keep their
 * own constants in {@link ResourceServerConfig}. An endpoint here must authorise every request some
 * other way — a signed, expiring token — and must not log that token.
 */
public final class PublicEndpoints {

    /**
     * {@code GET} — serves a stored document to whoever holds a signed, unexpired link (W-21). The link
     * names the tenant, the document and the expiry, all inside an HMAC; the controller binds the
     * tenant from it. Emailed links are opened with no session, which is why it cannot require one.
     */
    public static final String DOCUMENT_DOWNLOAD = "/api/v1/documents/download";

    /**
     * {@code POST} only — public acceptance of a user or employee invitation (W-24.2). The single-use token in
     * the body is the credential; the emailed link opens the frontend page, which makes this call.
     */
    public static final String INVITATION_ACCEPT = "/api/v1/invitations/accept";

    /** {@code POST} only — public decline of a user or employee invitation (W-24.2), token in the body. */
    public static final String INVITATION_DECLINE = "/api/v1/invitations/decline";

    /**
     * {@code GET} — serves a payslip to whoever holds a signed, unexpired link (W-36.2). The link
     * names the tenant, the employee payrun id and the expiry, all inside an HMAC; the controller binds the
     * tenant from it. Emailed links are opened with no session, which is why it cannot require one.
     */
    public static final String PAYSLIP_OPEN = "/api/v1/payroll/payslips/open";

    /**
     * {@code GET} — verifies a signed, single-use email approval link and returns summary details for the
     * confirmation page without mutating state (safe against email scanner link pre-fetches).
     */
    public static final String APPROVAL_EMAIL_PREVIEW = "/api/v1/approvals/email-action/preview";

    /**
     * {@code POST} — executes an approve or reject decision from a signed, single-use email action link.
     */
    public static final String APPROVAL_EMAIL_CONFIRM = "/api/v1/approvals/email-action/confirm";

    /** Every exact path a request may reach with no bearer token. Grows only on purpose. */
    public static final List<String> PATHS = List.of(
            DOCUMENT_DOWNLOAD,
            INVITATION_ACCEPT,
            INVITATION_DECLINE,
            PAYSLIP_OPEN,
            APPROVAL_EMAIL_PREVIEW,
            APPROVAL_EMAIL_CONFIRM);

    static {
        for (String path : PATHS) {
            if (path.contains("*") || path.contains("{") || !path.startsWith("/api/v1/")) {
                throw new IllegalStateException(
                        "PublicEndpoints holds exact /api/v1 paths only, never a pattern: " + path + " — see D-22");
            }
        }
    }

    private PublicEndpoints() {}

    /** The list as an array, the shape Spring Security's {@code requestMatchers} takes. */
    public static String[] paths() {
        return PATHS.toArray(String[]::new);
    }
}
