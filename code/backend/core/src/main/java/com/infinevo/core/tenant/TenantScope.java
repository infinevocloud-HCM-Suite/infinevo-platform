package com.infinevo.core.tenant;

import com.infinevo.core.invitation.InvitationService;
import com.infinevo.core.invitation.UserInvitationRequest;
import com.infinevo.core.invitation.UserInvitationResponse;
import com.infinevo.shared.tenant.TenantContext;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The two steps platform staff take inside another tenant: run work with that tenant bound, and invite its
 * administrator. Shared by {@link TenantServiceImpl} (provisioning, resend) and {@link TenantAdminServiceImpl}
 * (W-128), extracted from {@code TenantServiceImpl} unchanged.
 */
final class TenantScope {

    private static final Logger log = LoggerFactory.getLogger(TenantScope.class);

    /** The system role {@code core.seed_system_roles} gives every tenant its administrators through. */
    static final String TENANT_ADMIN_ROLE = "tenant-admin";

    private final JdbcTemplate jdbcTemplate;

    TenantScope(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    // The work's rows belong to the target tenant, but the open transaction's connection is bound to the
    // caller's tenant by its first statement, and row-level security on core.tenant_setup_step,
    // core.user_invitation, core.user_invitation_role, core.notification, core.user_account and core.user_role
    // refuses a row for any other tenant. Rebind the thread and the transaction to the target tenant. The
    // thread binding is restored on the way out; the connection binding is not, and must not be: JPA writes
    // its inserts at flush, which may be the commit, and they must reach the database under the target tenant.
    // Nothing else runs in this transaction afterwards. Must be called inside a transaction: the binding is
    // transaction-local (TenantContext#setForConnection refuses an auto-commit connection).
    <T> T runAsTenant(UUID tenantId, Supplier<T> work) {
        UUID previousTenant = TenantContext.current().orElse(null);
        try {
            TenantContext.set(tenantId);
            jdbcTemplate.execute((ConnectionCallback<Void>) conn -> {
                TenantContext.setForConnection(conn);
                return null;
            });
            return work.get();
        } finally {
            if (previousTenant != null) {
                TenantContext.set(previousTenant);
            } else {
                TenantContext.clear();
            }
        }
    }

    /**
     * Invites {@code email} as the administrator of {@code tenantId}, with the tenant's {@code tenant-admin}
     * role, through the same service and email as {@code POST /api/v1/user-invitations} (W-24.2). Runs with
     * the target tenant bound.
     *
     * @return the invitation's id
     */
    UUID inviteAdministrator(InvitationService invitations, UUID tenantId, String email, UUID actorUserId) {
        // The role is seeded by the core.tenant insert trigger (V022 tenant_seed_system_roles).
        List<UUID> roleIds = jdbcTemplate.query(
                "SELECT id FROM core.role WHERE tenant_id = ? AND code = ?",
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                tenantId,
                TENANT_ADMIN_ROLE);
        if (roleIds.isEmpty()) {
            throw new IllegalStateException("Tenant " + tenantId + " has no " + TENANT_ADMIN_ROLE + " role");
        }
        UserInvitationResponse invitation =
                invitations.createUserInvitation(new UserInvitationRequest(email, Set.of(roleIds.get(0))), actorUserId);
        // The id only: the address is personal data.
        log.info("Invited the administrator of tenant {} (user invitation {})", tenantId, invitation.id());
        return invitation.id();
    }
}
