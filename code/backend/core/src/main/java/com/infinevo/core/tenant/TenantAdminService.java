package com.infinevo.core.tenant;

import java.util.List;
import java.util.UUID;

/**
 * Platform staff change who administers a company (W-128). Platform tenant only; the platform tenant itself is
 * refused. Every read and write runs with the target company bound, under its row-level security.
 */
public interface TenantAdminService {

    /**
     * The company's users, ordered by email, each marked whether they hold {@code tenant-admin}.
     *
     * @throws TenantNotFoundException for an unknown tenant
     */
    List<TenantUserResponse> listUsers(UUID tenantId);

    /**
     * Makes an existing user the company's tenant admin (optionally removing one current admin), or invites a new
     * email as its tenant admin. Returns the company's users after the change.
     *
     * @param actorUserId the platform user, recorded as the inviter on the invite way
     * @throws TenantNotFoundException for an unknown tenant
     * @throws IllegalArgumentException for a bad body or the platform tenant
     * @throws IllegalStateException when the email already belongs to a user of the company, or a pending
     *     invitation to it exists
     */
    List<TenantUserResponse> changeAdmin(UUID tenantId, TenantAdminChangeRequest request, UUID actorUserId);
}
