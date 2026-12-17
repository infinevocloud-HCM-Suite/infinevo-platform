package com.infinevo.core.tenant;

import com.infinevo.core.invitation.InvitationService;
import com.infinevo.core.setup.SetupChecklistService;
import com.infinevo.core.template.TemplateApplyResponse;
import com.infinevo.core.template.TenantTemplateService;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.PlatformTenant;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link TenantService} (W-12.1).
 *
 * <p>Provisions a new tenant through the PostgreSQL {@code SECURITY DEFINER} function
 * {@code core.provision_tenant}, which atomically writes the tenant, subscription, and module records.
 *
 * <p>With an {@code admin_email} on the request, the same transaction invites that address as the new
 * tenant's {@code tenant-admin} through {@link InvitationService} (D-42), so platform staff no longer
 * act as the tenant to invite its first administrator.
 */
@Service
public class TenantServiceImpl implements TenantService {

    private static final Logger log = LoggerFactory.getLogger(TenantServiceImpl.class);

    private static final String DEFAULT_COUNTRY_CODE = "IN";
    private static final String DEFAULT_TIMEZONE = "Asia/Kolkata";
    private static final short DEFAULT_LEAVE_YEAR_START_MONTH = 4;

    /** The system role {@code core.seed_system_roles} gives every tenant its administrators through. */
    static final String TENANT_ADMIN_ROLE = TenantScope.TENANT_ADMIN_ROLE;

    private final JdbcTemplate jdbcTemplate;
    private final TenantScope scope;
    private final SetupChecklistService setupChecklistService;
    private final Supplier<InvitationService> invitationService;
    private final PlatformTenant platformTenant;
    private final Supplier<TenantTemplateService> templateService;

    public TenantServiceImpl(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, (SetupChecklistService) null);
    }

    // The constructor Spring uses. With more than one constructor Spring needs one marked,
    // or it falls back to a no-arg constructor that does not exist. ObjectProvider keeps
    // contexts that do not scan SetupChecklistService or InvitationService (the guard test
    // slices) starting; the invitation service is looked up only when an admin is invited.
    public TenantServiceImpl(
            JdbcTemplate jdbcTemplate,
            ObjectProvider<SetupChecklistService> setupChecklistServiceProvider,
            ObjectProvider<InvitationService> invitationServiceProvider,
            ObjectProvider<PlatformTenant> platformTenantProvider) {
        this(jdbcTemplate, setupChecklistServiceProvider, invitationServiceProvider, platformTenantProvider, null);
    }

    // W-73.9: the country template service, looked up when a tenant is provisioned, like the invitations.
    @Autowired
    public TenantServiceImpl(
            JdbcTemplate jdbcTemplate,
            ObjectProvider<SetupChecklistService> setupChecklistServiceProvider,
            ObjectProvider<InvitationService> invitationServiceProvider,
            ObjectProvider<PlatformTenant> platformTenantProvider,
            ObjectProvider<TenantTemplateService> templateServiceProvider) {
        this.templateService = templateServiceProvider != null ? templateServiceProvider::getIfAvailable : () -> null;
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.scope = new TenantScope(this.jdbcTemplate);
        this.setupChecklistService =
                setupChecklistServiceProvider != null ? setupChecklistServiceProvider.getIfAvailable() : null;
        this.invitationService =
                invitationServiceProvider != null ? invitationServiceProvider::getIfAvailable : () -> null;
        PlatformTenant configured = platformTenantProvider != null ? platformTenantProvider.getIfAvailable() : null;
        this.platformTenant = configured != null ? configured : new PlatformTenant();
    }

    public TenantServiceImpl(JdbcTemplate jdbcTemplate, SetupChecklistService setupChecklistService) {
        this(jdbcTemplate, setupChecklistService, null);
    }

    public TenantServiceImpl(
            JdbcTemplate jdbcTemplate,
            SetupChecklistService setupChecklistService,
            InvitationService invitationService) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.scope = new TenantScope(this.jdbcTemplate);
        this.setupChecklistService = setupChecklistService;
        this.invitationService = () -> invitationService;
        this.platformTenant = new PlatformTenant();
        this.templateService = () -> null;
    }

    // Declared here, not as an interface default, so a call through the Spring proxy opens the
    // transaction: a default method would reach the two-argument one by self-invocation, untransacted.
    @Override
    @Transactional
    public TenantResponse provisionTenant(TenantRequest request) {
        return provisionTenant(request, null);
    }

    @Override
    @Transactional
    public TenantResponse provisionTenant(TenantRequest request, UUID actorUserId) {
        Objects.requireNonNull(request, "request must not be null");

        // 1. Validate name
        if (request.name() == null || request.name().isBlank()) {
            throw new IllegalArgumentException("name is required and must not be blank");
        }
        String name = request.name().trim();

        // 2. Validate country_code
        String rawCountry = request.countryCode();
        String countryCode = DEFAULT_COUNTRY_CODE;
        if (rawCountry != null && !rawCountry.isBlank()) {
            String trimmed = rawCountry.trim();
            if (trimmed.length() != 2) {
                throw new IllegalArgumentException("country_code must be a 2-character ISO 3166-1 alpha-2 code");
            }
            countryCode = trimmed.toUpperCase();
        }

        // 3. Validate timezone
        String rawTimezone = request.timeZone();
        String timezone = DEFAULT_TIMEZONE;
        if (rawTimezone != null && !rawTimezone.isBlank()) {
            String trimmed = rawTimezone.trim();
            try {
                ZoneId.of(trimmed);
                timezone = trimmed;
            } catch (DateTimeException e) {
                throw new IllegalArgumentException("Invalid timezone: " + trimmed, e);
            }
        }

        // 4. Validate leave_year_start_month
        Short rawMonth = request.leaveYearStartMonth();
        short leaveYearStartMonth = DEFAULT_LEAVE_YEAR_START_MONTH;
        if (rawMonth != null) {
            if (rawMonth < 1 || rawMonth > 12) {
                throw new IllegalArgumentException("leave_year_start_month must be between 1 and 12");
            }
            leaveYearStartMonth = rawMonth;
        }

        // 5. Modules
        Set<PlatformModule> modules = request.modules() != null ? request.modules() : Set.of();
        String[] moduleNames = modules.stream().map(Enum::name).toArray(String[]::new);

        // 6. Administrator email (D-42). Checked before anything is written, so a bad address or a
        //    missing inviter provisions nothing.
        final String adminEmail = request.validatedAdminEmail();
        final InvitationService invitations;
        if (adminEmail != null) {
            if (actorUserId == null) {
                throw new IllegalStateException(
                        "No authenticated user could be resolved to record as the inviter of the tenant administrator");
            }
            invitations = invitationService.get();
            if (invitations == null) {
                throw new IllegalStateException(
                        "User invitations are not available to invite the tenant administrator");
            }
            if (!invitations.canSendInvitationEmail()) {
                throw new IllegalArgumentException(
                        "admin_email cannot be used: invitation emails are not configured on this server"
                                + " (INVITATION_LINK_BASE_URL)");
            }
        } else {
            invitations = null;
        }

        final String finalCountryCode = countryCode;
        final String finalTimezone = timezone;
        final short finalMonth = leaveYearStartMonth;

        UUID tenantId = jdbcTemplate.execute((Connection conn) -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT core.provision_tenant(?, ?, ?, ?, ?)")) {
                ps.setString(1, name);
                ps.setString(2, finalCountryCode);
                ps.setString(3, finalTimezone);
                ps.setShort(4, finalMonth);
                Array array = conn.createArrayOf("text", moduleNames);
                ps.setArray(5, array);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return rs.getObject(1, UUID.class);
                    }
                    throw new IllegalStateException("provision_tenant function did not return a tenant id");
                }
            }
        });

        log.info("Provisioned tenant {} ({}) with modules {}", tenantId, name, modules);

        UUID adminInvitationId = null;
        TenantTemplateService templates = templateService.get();
        if (setupChecklistService != null || adminEmail != null || templates != null) {
            adminInvitationId = scope.runAsTenant(tenantId, () -> {
                // W-73.9: the country's defaults, before the checklist reads them and the admin is invited.
                if (templates != null) {
                    templates.apply(tenantId, finalCountryCode);
                }
                if (setupChecklistService != null) {
                    setupChecklistService.assemble(tenantId);
                }
                return adminEmail != null
                        ? scope.inviteAdministrator(invitations, tenantId, adminEmail, actorUserId)
                        : null;
            });
        }

        return new TenantResponse(
                tenantId, tenantId, name, finalCountryCode, finalTimezone, finalMonth, modules, adminInvitationId);
    }

    @Override
    @Transactional
    public void resendAdminInvitation(UUID tenantId, UUID actorUserId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        platformTenant.requirePlatformTenant();
        if (actorUserId == null) {
            throw new IllegalStateException(
                    "No authenticated user could be resolved to record as the inviter of the tenant administrator");
        }
        InvitationService invitations = invitationService.get();
        if (invitations == null) {
            throw new IllegalStateException("User invitations are not available to invite the tenant administrator");
        }

        // Both reads cross row-level security through SECURITY DEFINER functions (V159, V168), before the
        // transaction is rebound to the target tenant.
        Integer found = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM core.get_tenant_overview(?)", Integer.class, tenantId);
        if (found == null || found == 0) {
            throw new TenantNotFoundException(tenantId);
        }
        List<WaitingAdminInvitation> waiting = platformTenant.isPlatformTenant(tenantId)
                ? List.of()
                : jdbcTemplate.query(
                        WaitingAdminInvitation.SELECT_FOR_TENANT, WaitingAdminInvitation.ROW_MAPPER, tenantId);
        if (waiting.isEmpty()) {
            throw new AdminInvitationNotWaitingException(tenantId);
        }
        if (!invitations.canSendInvitationEmail()) {
            throw new IllegalArgumentException("The invitation cannot be resent: invitation emails are not configured"
                    + " on this server (INVITATION_LINK_BASE_URL)");
        }

        WaitingAdminInvitation invitation = waiting.get(0);
        UUID sent = scope.runAsTenant(tenantId, () -> {
            if (WaitingAdminInvitation.PENDING.equals(invitation.status())) {
                // The W-24.2 resend: a new token and expiry, the old row revoked and superseded.
                return invitations
                        .resendUserInvitation(invitation.invitationId(), actorUserId)
                        .id();
            }
            // The resend refuses an expired invitation (InvitationServiceImpl#resendUserInvitation), so an
            // expired one is replaced by a fresh tenant-admin invitation to the same address.
            return scope.inviteAdministrator(invitations, tenantId, invitation.email(), actorUserId);
        });
        log.info(
                "Resent the administrator invitation of tenant {} ({} invitation {} -> {})",
                tenantId,
                invitation.status(),
                invitation.invitationId(),
                sent);
    }

    @Override
    @Transactional
    public TemplateApplyResponse applyCountryTemplate(UUID tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        platformTenant.requirePlatformTenant();
        if (platformTenant.isPlatformTenant(tenantId)) {
            throw new IllegalArgumentException("The platform tenant takes no country template");
        }
        TenantTemplateService templates = templateService.get();
        if (templates == null) {
            throw new IllegalStateException("Country templates are not available on this server");
        }
        // Read across row-level security through the SECURITY DEFINER overview (V159), before rebinding.
        List<String> country = jdbcTemplate.query(
                "SELECT country_code FROM core.get_tenant_overview(?)",
                (rs, rowNum) -> rs.getString("country_code"),
                tenantId);
        if (country.isEmpty()) {
            throw new TenantNotFoundException(tenantId);
        }
        String countryCode = country.get(0) == null ? null : country.get(0).trim();
        return scope.runAsTenant(tenantId, () -> templates.apply(tenantId, countryCode));
    }
}
