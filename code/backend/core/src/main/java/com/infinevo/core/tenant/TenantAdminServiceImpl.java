package com.infinevo.core.tenant;

import com.infinevo.core.authz.RoleService;
import com.infinevo.core.authz.RoleService.TenantAdminGrant;
import com.infinevo.core.invitation.InvitationService;
import com.infinevo.shared.audit.AuditWriter;
import com.infinevo.shared.audit.AuditWriter.AuditChange;
import com.infinevo.shared.tenant.PlatformTenant;
import com.infinevo.shared.tenant.TenantContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Implementation of {@link TenantAdminService} (W-128).
 *
 * <p>The pattern of {@link TenantServiceImpl#resendAdminInvitation}: platform tenant only, the target's existence
 * read across row-level security through {@code core.get_tenant_overview} (V159), then the work inside
 * {@link TenantScope#runAsTenant}, all in one transaction.
 *
 * <p><strong>Why a {@link TransactionTemplate} and not {@code @Transactional}.</strong> {@code core.user_role} is
 * not {@code @Audited}, so the grant and the removal each write an {@link AuditChange}. {@link AuditWriter} builds
 * the row with the target tenant while {@code runAsTenant} has it bound, but inserts it after the commit, binding
 * the new connection from the thread's tenant at that moment. With {@code @Transactional} the commit runs after
 * {@code runAsTenant} has restored the platform tenant, and row-level security on {@code core.audit_log} would
 * refuse the target tenant's row. So the target stays bound on the thread until the transaction has committed,
 * and the caller's binding is restored afterwards.
 *
 * <p>Collaborators are looked up when used, as in {@link TenantServiceImpl}, so test contexts that scan this
 * package without roles, invitations or the audit writer still start.
 */
@Service
public class TenantAdminServiceImpl implements TenantAdminService {

    private static final Logger log = LoggerFactory.getLogger(TenantAdminServiceImpl.class);

    static final String AUDIT_SCHEMA = "core";
    static final String AUDIT_TABLE = "user_role";

    static final String LIST_USERS_SQL =
            """
            SELECT ua.id, ua.email, ua.first_name, ua.last_name, ua.status,
                   EXISTS (SELECT 1
                             FROM core.user_role ur
                             JOIN core.role r ON r.tenant_id = ur.tenant_id AND r.id = ur.role_id
                            WHERE ur.tenant_id = ua.tenant_id
                              AND ur.user_account_id = ua.id
                              AND r.code = ?
                              AND r.is_system) AS tenant_admin
              FROM core.user_account ua
             WHERE ua.tenant_id = ?
             ORDER BY lower(ua.email), ua.id
            """;

    private static final RowMapper<TenantUserResponse> USER_ROW = (rs, rowNum) -> new TenantUserResponse(
            rs.getObject("id", UUID.class),
            rs.getString("email"),
            rs.getString("first_name"),
            rs.getString("last_name"),
            rs.getString("status"),
            rs.getBoolean("tenant_admin"));

    private final JdbcTemplate jdbcTemplate;
    private final TenantScope scope;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;
    private final PlatformTenant platformTenant;
    private final Supplier<RoleService> roleService;
    private final Supplier<InvitationService> invitationService;
    private final Supplier<AuditWriter> auditWriter;

    public TenantAdminServiceImpl(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            ObjectProvider<PlatformTenant> platformTenantProvider,
            ObjectProvider<RoleService> roleServiceProvider,
            ObjectProvider<InvitationService> invitationServiceProvider,
            ObjectProvider<AuditWriter> auditWriterProvider) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.scope = new TenantScope(jdbcTemplate);
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.writeTx = new TransactionTemplate(transactionManager);
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        PlatformTenant configured = platformTenantProvider != null ? platformTenantProvider.getIfAvailable() : null;
        this.platformTenant = configured != null ? configured : new PlatformTenant();
        this.roleService = roleServiceProvider != null ? roleServiceProvider::getIfAvailable : () -> null;
        this.invitationService =
                invitationServiceProvider != null ? invitationServiceProvider::getIfAvailable : () -> null;
        this.auditWriter = auditWriterProvider != null ? auditWriterProvider::getIfAvailable : () -> null;
    }

    @Override
    public List<TenantUserResponse> listUsers(UUID tenantId) {
        requireCustomerTenant(tenantId);
        return inTargetTenant(readTx, tenantId, () -> readUsers(tenantId));
    }

    @Override
    public List<TenantUserResponse> changeAdmin(UUID tenantId, TenantAdminChangeRequest request, UUID actorUserId) {
        if (request == null) {
            throw new IllegalArgumentException("Request body must not be null");
        }
        String email = request.validate();
        requireCustomerTenant(tenantId);

        if (request.invitesEmail()) {
            if (actorUserId == null) {
                throw new IllegalStateException(
                        "No authenticated user could be resolved to record as the inviter of the tenant administrator");
            }
            InvitationService invitations = invitationService.get();
            if (invitations == null) {
                throw new IllegalStateException(
                        "User invitations are not available to invite the tenant administrator");
            }
            if (!invitations.canSendInvitationEmail()) {
                throw new IllegalArgumentException("The administrator cannot be invited: invitation emails are not"
                        + " configured on this server (INVITATION_LINK_BASE_URL)");
            }
            return inTargetTenant(writeTx, tenantId, () -> {
                requireNotAUser(tenantId, email);
                // Way B leaves the current admin in place until the new one accepts; the invitation is the record.
                scope.inviteAdministrator(invitations, tenantId, email, actorUserId);
                return readUsers(tenantId);
            });
        }

        RoleService roles = roleService.get();
        AuditWriter audit = auditWriter.get();
        if (roles == null || audit == null) {
            throw new IllegalStateException("Roles and the audit log must be available to change a tenant admin");
        }
        return inTargetTenant(writeTx, tenantId, () -> {
            TenantAdminGrant grant = roles.grantTenantAdmin(request.userAccountId(), request.removeUserAccountId());
            // Written while the company is bound, so the rows land in its audit log, with the platform user as actor.
            audit.write(new AuditChange(
                    "INSERT",
                    AUDIT_SCHEMA,
                    AUDIT_TABLE,
                    grant.grantedUserRoleId().toString(),
                    List.of("user_account_id", "role_id"),
                    null,
                    grantValues(grant.grantedUserAccountId(), grant.roleId())));
            if (grant.removedUserRoleId() != null) {
                audit.write(new AuditChange(
                        "DELETE",
                        AUDIT_SCHEMA,
                        AUDIT_TABLE,
                        grant.removedUserRoleId().toString(),
                        List.of("user_account_id", "role_id"),
                        grantValues(grant.removedUserAccountId(), grant.roleId()),
                        null));
            }
            log.info(
                    "Platform changed the tenant admin of tenant {} (granted user_role {}, removed user_role {})",
                    tenantId,
                    grant.grantedUserRoleId(),
                    grant.removedUserRoleId());
            return readUsers(tenantId);
        });
    }

    /** Platform tenant bound, and the target is a customer tenant - the rules of {@code applyCountryTemplate}. */
    private void requireCustomerTenant(UUID tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        platformTenant.requirePlatformTenant();
        if (platformTenant.isPlatformTenant(tenantId)) {
            throw new IllegalArgumentException("The platform tenant's administrators are not changed here");
        }
    }

    /**
     * Runs {@code work} with {@code tenantId} bound, in one transaction that first checks the tenant exists.
     *
     * <p>The existence check runs under the caller's (platform) binding, crossing row-level security through the
     * SECURITY DEFINER overview (V159). {@link TenantScope#runAsTenant} then rebinds the thread and the connection
     * to the target; it restores the thread on its way out, so the target is bound again for the commit (see the
     * class comment). The caller's binding is restored once the transaction is over.
     */
    private <T> T inTargetTenant(TransactionTemplate tx, UUID tenantId, Supplier<T> work) {
        UUID previous = TenantContext.current().orElse(null);
        try {
            return tx.execute(status -> {
                Integer found = jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM core.get_tenant_overview(?)", Integer.class, tenantId);
                if (found == null || found == 0) {
                    throw new TenantNotFoundException(tenantId);
                }
                T result = scope.runAsTenant(tenantId, work);
                TenantContext.set(tenantId);
                return result;
            });
        } finally {
            if (previous != null) {
                TenantContext.set(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    /** The company's users, read with it bound. */
    private List<TenantUserResponse> readUsers(UUID tenantId) {
        return jdbcTemplate.query(LIST_USERS_SQL, USER_ROW, TenantScope.TENANT_ADMIN_ROLE, tenantId);
    }

    /** Way B is for someone new: an address that is already a user of the company uses way A. */
    private void requireNotAUser(UUID tenantId, String email) {
        Integer users = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM core.user_account WHERE tenant_id = ? AND lower(email) = ?",
                Integer.class,
                tenantId,
                email);
        if (users != null && users > 0) {
            throw new IllegalStateException(
                    email + " is already a user of this company. Use an existing user to make them tenant admin.");
        }
    }

    private static Map<String, String> grantValues(UUID userAccountId, UUID roleId) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("user_account_id", userAccountId.toString());
        values.put("role_id", roleId.toString());
        values.put("role_code", TenantScope.TENANT_ADMIN_ROLE);
        return values;
    }
}
