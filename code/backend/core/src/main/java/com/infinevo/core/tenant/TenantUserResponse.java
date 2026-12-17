package com.infinevo.core.tenant;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/**
 * One user of a company as the platform admin's Administrators card lists them (W-128): who they are, whether
 * they can sign in, and whether they hold the company's {@code tenant-admin} role.
 */
public record TenantUserResponse(
        @JsonProperty("user_account_id") UUID userAccountId,
        @JsonProperty("email") String email,
        @JsonProperty("first_name") String firstName,
        @JsonProperty("last_name") String lastName,
        @JsonProperty("status") String status,
        @JsonProperty("tenant_admin") boolean tenantAdmin) {}
