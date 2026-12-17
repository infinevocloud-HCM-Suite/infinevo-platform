package com.infinevo.core.tenant;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * {@code POST /api/v1/tenants/{id}/admins} (W-128). Exactly one of the two ways:
 *
 * <ul>
 *   <li>{@code user_account_id}: make this existing user of the company its tenant admin, and optionally take
 *       {@code tenant-admin} from {@code remove_user_account_id};
 *   <li>{@code email}: invite this address as the company's tenant admin.
 * </ul>
 */
public record TenantAdminChangeRequest(
        @JsonProperty("user_account_id") UUID userAccountId,
        @JsonProperty("remove_user_account_id") UUID removeUserAccountId,
        @JsonProperty("email") String email) {

    /** The shape {@link TenantRequest} checks {@code admin_email} with. */
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    /** {@code core.user_invitation.email} is {@code VARCHAR(255)}. */
    private static final int EMAIL_MAX_LENGTH = 255;

    /** Whether this is the invite-a-new-email way; call {@link #validate()} first. */
    public boolean invitesEmail() {
        return userAccountId == null;
    }

    /**
     * Checks the body names exactly one way, and returns the email trimmed and lower-cased for the invite way.
     *
     * @return the normalised email, or {@code null} for the existing-user way
     * @throws IllegalArgumentException naming what is wrong
     */
    public String validate() {
        boolean hasEmail = email != null && !email.isBlank();
        if (userAccountId == null && !hasEmail) {
            throw new IllegalArgumentException("Send either user_account_id or email");
        }
        if (userAccountId != null && hasEmail) {
            throw new IllegalArgumentException("Send either user_account_id or email, not both");
        }
        if (hasEmail && removeUserAccountId != null) {
            throw new IllegalArgumentException("remove_user_account_id can only be sent with user_account_id");
        }
        if (!hasEmail) {
            return null;
        }
        String normalised = email.trim().toLowerCase(Locale.ROOT);
        if (normalised.length() > EMAIL_MAX_LENGTH || !EMAIL.matcher(normalised).matches()) {
            throw new IllegalArgumentException("email must be a valid email address");
        }
        return normalised;
    }
}
