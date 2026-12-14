package com.infinevo.core.invitation;

import com.infinevo.core.authz.Role;
import com.infinevo.core.authz.RoleRepository;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.authz.UserRole;
import com.infinevo.core.authz.UserRoleRepository;
import com.infinevo.core.authz.UserRolesRequest;
import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.shared.identity.UserAccount;
import com.infinevo.shared.identity.UserAccountRepository;
import com.infinevo.shared.identity.UserProfileSyncService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Implementation of {@link InvitationService} (W-24.2).
 */
@Service
@Transactional
public class InvitationServiceImpl implements InvitationService {

    private static final Logger log = LoggerFactory.getLogger(InvitationServiceImpl.class);

    /** The seeded role every accepted employee invitation grants (W-24.2 §6). */
    private static final String EMPLOYEE_ROLE = "employee";

    /** Never granted from inside a tenant (W-73.3 §4). */
    private static final String PLATFORM_ADMIN_ROLE = "platform-admin";

    private final UserInvitationRepository userInvitationRepository;
    private final UserInvitationRoleRepository userInvitationRoleRepository;
    private final EmployeeInvitationRepository employeeInvitationRepository;
    private final RoleRepository roleRepository;
    private final RoleService roleService;
    private final UserRoleRepository userRoleRepository;
    private final EmployeeRepository employeeRepository;
    private final UserAccountRepository userAccountRepository;
    private final UserProfileSyncService userProfileSyncService;
    private final KeycloakProvisioningService keycloakProvisioningService;
    private final JdbcTemplate jdbcTemplate;

    /**
     * The frontend page the invitation email links to, absolute, e.g.
     * {@code https://app.example.com/invitations/accept}. The token is appended as {@code ?token=}. Set by
     * {@code INVITATION_LINK_BASE_URL}; with none, no invitation email is composed.
     */
    private final String linkBaseUrl;

    @Autowired(required = false)
    private NotificationService notificationService;

    public InvitationServiceImpl(
            UserInvitationRepository userInvitationRepository,
            UserInvitationRoleRepository userInvitationRoleRepository,
            EmployeeInvitationRepository employeeInvitationRepository,
            RoleRepository roleRepository,
            RoleService roleService,
            UserRoleRepository userRoleRepository,
            EmployeeRepository employeeRepository,
            UserAccountRepository userAccountRepository,
            UserProfileSyncService userProfileSyncService,
            KeycloakProvisioningService keycloakProvisioningService,
            JdbcTemplate jdbcTemplate,
            @Value("${invitation.link.base-url:}") String linkBaseUrl) {
        this.userInvitationRepository = userInvitationRepository;
        this.userInvitationRoleRepository = userInvitationRoleRepository;
        this.employeeInvitationRepository = employeeInvitationRepository;
        this.roleRepository = roleRepository;
        this.roleService = roleService;
        this.userRoleRepository = userRoleRepository;
        this.employeeRepository = employeeRepository;
        this.userAccountRepository = userAccountRepository;
        this.userProfileSyncService = userProfileSyncService;
        this.keycloakProvisioningService = keycloakProvisioningService;
        this.jdbcTemplate = jdbcTemplate;
        this.linkBaseUrl = linkBaseUrl == null ? "" : linkBaseUrl.trim();
    }

    @Override
    public UserInvitationResponse createUserInvitation(UserInvitationRequest request, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(request, "request");
        if (request.email() == null || request.email().isBlank()) {
            throw new IllegalArgumentException("email is required");
        }
        String email = request.email().trim().toLowerCase();

        Set<UUID> roleIds = request.roleIds() != null ? request.roleIds() : Set.of();
        // Validate roles exist in tenant; platform-admin is never granted from one (W-73.4, as W-73.3)
        for (UUID roleId : roleIds) {
            Role role = roleRepository
                    .findByIdAndTenantId(roleId, tenantId)
                    .orElseThrow(() -> new IllegalArgumentException("Role not found in tenant: " + roleId));
            if (PLATFORM_ADMIN_ROLE.equals(role.getCode())) {
                throw new IllegalArgumentException("Role platform-admin cannot be granted from inside a tenant");
            }
            if (role.isArchived()) {
                throw new IllegalArgumentException("Archived role cannot be granted: " + role.getCode());
            }
        }

        // Active check: reject if there is already a live PENDING invitation for this email in this tenant
        userInvitationRepository
                .findActivePendingByEmail(tenantId, email, Instant.now())
                .ifPresent(inv -> {
                    throw new IllegalStateException("An active pending invitation already exists for " + email);
                });

        String rawToken = InvitationTokenUtils.generateToken();
        String tokenHash = InvitationTokenUtils.hashToken(rawToken);
        Instant expiresAt = Instant.now().plus(7, ChronoUnit.DAYS);

        UserInvitation invitation =
                new UserInvitation(tenantId, email, tokenHash, expiresAt, actorUserId, actorUserId.toString());

        UserInvitation saved = userInvitationRepository.save(invitation);

        for (UUID roleId : roleIds) {
            UserInvitationRole roleJoin =
                    new UserInvitationRole(tenantId, saved.getId(), roleId, actorUserId.toString());
            userInvitationRoleRepository.save(roleJoin);
        }

        sendUserInvitationNotification(email, tenantId, rawToken);

        return UserInvitationResponse.from(saved, new ArrayList<>(roleIds));
    }

    @Override
    public List<UserInvitationResponse> listUserInvitations(InvitationStatus status) {
        UUID tenantId = requireCurrentTenant();
        List<UserInvitation> invitations = (status != null)
                ? userInvitationRepository.findByTenantIdAndStatus(tenantId, status)
                : userInvitationRepository.findByTenantId(tenantId);

        List<UserInvitationResponse> responses = new ArrayList<>();
        for (UserInvitation inv : invitations) {
            List<UUID> roles =
                    userInvitationRoleRepository.findByTenantIdAndInvitationId(tenantId, inv.getId()).stream()
                            .map(UserInvitationRole::getRoleId)
                            .toList();
            responses.add(UserInvitationResponse.from(inv, roles));
        }
        return responses;
    }

    @Override
    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public UserInvitationResponse resendUserInvitation(UUID invitationId, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(invitationId, "invitationId");

        UserInvitation existing = userInvitationRepository
                .findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Invitation not found: " + invitationId));

        if (existing.getStatus() != InvitationStatus.PENDING) {
            throw new IllegalStateException("Only pending invitations can be resent");
        }
        if (existing.isExpired()) {
            markExpired(existing);
            userInvitationRepository.saveAndFlush(existing);
            throw new InvitationExpiredException();
        }

        List<UUID> roles =
                userInvitationRoleRepository.findByTenantIdAndInvitationId(tenantId, existing.getId()).stream()
                        .map(UserInvitationRole::getRoleId)
                        .toList();

        String newToken = InvitationTokenUtils.generateToken();
        String newTokenHash = InvitationTokenUtils.hashToken(newToken);
        Instant newExpiry = Instant.now().plus(7, ChronoUnit.DAYS);

        UserInvitation newInv = new UserInvitation(
                tenantId, existing.getEmail(), newTokenHash, newExpiry, actorUserId, actorUserId.toString());

        UserInvitation savedNew = userInvitationRepository.save(newInv);

        for (UUID roleId : roles) {
            userInvitationRoleRepository.save(
                    new UserInvitationRole(tenantId, savedNew.getId(), roleId, actorUserId.toString()));
        }

        // Revoke the old invitation and link superseded_by
        existing.setStatus(InvitationStatus.REVOKED);
        existing.setRevokedAt(Instant.now());
        existing.setSupersededById(savedNew.getId());
        existing.setUpdatedAt(Instant.now());
        existing.setUpdatedBy(actorUserId.toString());
        userInvitationRepository.save(existing);

        sendUserInvitationNotification(savedNew.getEmail(), tenantId, newToken);

        return UserInvitationResponse.from(savedNew, roles);
    }

    @Override
    public void revokeUserInvitation(UUID invitationId, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(invitationId, "invitationId");

        UserInvitation existing = userInvitationRepository
                .findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Invitation not found: " + invitationId));

        if (existing.getStatus() != InvitationStatus.PENDING) {
            throw new IllegalStateException("Only pending invitations can be revoked");
        }

        existing.setStatus(InvitationStatus.REVOKED);
        existing.setRevokedAt(Instant.now());
        existing.setUpdatedAt(Instant.now());
        existing.setUpdatedBy(actorUserId.toString());
        userInvitationRepository.save(existing);
    }

    @Override
    public void deleteUserInvitation(UUID invitationId, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(invitationId, "invitationId");

        UserInvitation existing = userInvitationRepository
                .findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Invitation not found: " + invitationId));
        requireDeletable(existing.getStatus(), existing.getExpiresAt());

        // A resend links the old row to this one (superseded_by_id); unlink before the row goes.
        for (UserInvitation older : userInvitationRepository.findByTenantIdAndSupersededById(tenantId, invitationId)) {
            older.setSupersededById(null);
            userInvitationRepository.save(older);
        }
        userInvitationRoleRepository.deleteByTenantIdAndInvitationId(tenantId, invitationId);
        userInvitationRepository.delete(existing);
    }

    /**
     * D-22: only a finished invitation may be deleted — the two live states keep their row. A {@code PENDING} row
     * whose expiry has passed counts as finished: the status flips to {@code EXPIRED} only when its link is opened
     * ({@code markExpired}), so a never-opened one would otherwise need a revoke first.
     */
    private static void requireDeletable(InvitationStatus status, Instant expiresAt) {
        if (status == InvitationStatus.PENDING && (expiresAt == null || expiresAt.isAfter(Instant.now()))) {
            throw new IllegalStateException("Revoke a pending invitation before deleting it");
        }
        if (status == InvitationStatus.ACCEPTED) {
            throw new IllegalStateException(
                    "An accepted invitation is the record of the account and cannot be deleted");
        }
    }

    @Override
    public EmployeeInvitationResponse createEmployeeInvitation(EmployeeInvitationRequest request, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(request, "request");
        if (request.employeeId() == null) {
            throw new IllegalArgumentException("employeeId is required");
        }

        Employee employee = employeeRepository
                .findByIdAndTenantIdAndDeletedFalse(request.employeeId(), tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + request.employeeId()));

        // W-73.3: the extra roles must exist in this tenant, and platform-admin is never granted from one
        Set<UUID> roleIds = request.roleIds() != null ? request.roleIds() : Set.of();
        for (UUID roleId : roleIds) {
            Role role = roleRepository
                    .findByIdAndTenantId(roleId, tenantId)
                    .orElseThrow(() -> new IllegalArgumentException("Role not found in tenant: " + roleId));
            if (PLATFORM_ADMIN_ROLE.equals(role.getCode())) {
                throw new IllegalArgumentException("Role platform-admin cannot be granted from inside a tenant");
            }
            if (role.isArchived()) {
                throw new IllegalArgumentException("Archived role cannot be granted: " + role.getCode());
            }
        }

        String email = employee.getWorkEmail();
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Employee has no work email address configured");
        }
        email = email.trim().toLowerCase();

        // Active check: reject if there is already a live PENDING invitation for this employee
        employeeInvitationRepository
                .findActivePendingByEmployeeId(tenantId, employee.getId(), Instant.now())
                .ifPresent(inv -> {
                    throw new IllegalStateException("An active pending invitation already exists for this employee");
                });

        String rawToken = InvitationTokenUtils.generateToken();
        String tokenHash = InvitationTokenUtils.hashToken(rawToken);
        Instant expiresAt = Instant.now().plus(7, ChronoUnit.DAYS);

        EmployeeInvitation invitation = new EmployeeInvitation(
                tenantId, employee.getId(), email, tokenHash, expiresAt, actorUserId, actorUserId.toString(), roleIds);

        EmployeeInvitation saved = employeeInvitationRepository.save(invitation);

        String employeeName =
                (employee.getFirstName() + (employee.getLastName() != null ? " " + employee.getLastName() : "")).trim();
        if (employeeName.isBlank()) {
            employeeName = email;
        }
        sendEmployeeInvitationNotification(email, tenantId, rawToken, employeeName);

        return EmployeeInvitationResponse.from(saved);
    }

    @Override
    public List<EmployeeInvitationResponse> listEmployeeInvitations(InvitationStatus status, UUID employeeId) {
        UUID tenantId = requireCurrentTenant();
        List<EmployeeInvitation> invitations;

        if (status != null && employeeId != null) {
            invitations =
                    employeeInvitationRepository.findByTenantIdAndStatusAndEmployeeId(tenantId, status, employeeId);
        } else if (status != null) {
            invitations = employeeInvitationRepository.findByTenantIdAndStatus(tenantId, status);
        } else if (employeeId != null) {
            invitations = employeeInvitationRepository.findByTenantIdAndEmployeeId(tenantId, employeeId);
        } else {
            invitations = employeeInvitationRepository.findByTenantId(tenantId);
        }

        return invitations.stream().map(EmployeeInvitationResponse::from).toList();
    }

    @Override
    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public EmployeeInvitationResponse resendEmployeeInvitation(UUID invitationId, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(invitationId, "invitationId");

        EmployeeInvitation existing = employeeInvitationRepository
                .findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Invitation not found: " + invitationId));

        if (existing.getStatus() != InvitationStatus.PENDING) {
            throw new IllegalStateException("Only pending invitations can be resent");
        }
        if (existing.isExpired()) {
            markExpired(existing);
            employeeInvitationRepository.saveAndFlush(existing);
            throw new InvitationExpiredException();
        }

        Employee employee = employeeRepository
                .findByIdAndTenantIdAndDeletedFalse(existing.getEmployeeId(), tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + existing.getEmployeeId()));

        String newToken = InvitationTokenUtils.generateToken();
        String newTokenHash = InvitationTokenUtils.hashToken(newToken);
        Instant newExpiry = Instant.now().plus(7, ChronoUnit.DAYS);

        EmployeeInvitation newInv = new EmployeeInvitation(
                tenantId,
                existing.getEmployeeId(),
                employee.getWorkEmail().trim().toLowerCase(),
                newTokenHash,
                newExpiry,
                actorUserId,
                actorUserId.toString(),
                survivingRoleIds(tenantId, existing.getRoleIds(), existing.getId()));

        EmployeeInvitation savedNew = employeeInvitationRepository.save(newInv);

        // Revoke the old invitation and link superseded_by
        existing.setStatus(InvitationStatus.REVOKED);
        existing.setRevokedAt(Instant.now());
        existing.setSupersededById(savedNew.getId());
        existing.setUpdatedAt(Instant.now());
        existing.setUpdatedBy(actorUserId.toString());
        employeeInvitationRepository.save(existing);

        String employeeName =
                (employee.getFirstName() + (employee.getLastName() != null ? " " + employee.getLastName() : "")).trim();
        if (employeeName.isBlank()) {
            employeeName = savedNew.getEmail();
        }
        sendEmployeeInvitationNotification(savedNew.getEmail(), tenantId, newToken, employeeName);

        return EmployeeInvitationResponse.from(savedNew);
    }

    @Override
    public void revokeEmployeeInvitation(UUID invitationId, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(invitationId, "invitationId");

        EmployeeInvitation existing = employeeInvitationRepository
                .findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Invitation not found: " + invitationId));

        if (existing.getStatus() != InvitationStatus.PENDING) {
            throw new IllegalStateException("Only pending invitations can be revoked");
        }

        existing.setStatus(InvitationStatus.REVOKED);
        existing.setRevokedAt(Instant.now());
        existing.setUpdatedAt(Instant.now());
        existing.setUpdatedBy(actorUserId.toString());
        employeeInvitationRepository.save(existing);
    }

    @Override
    public void deleteEmployeeInvitation(UUID invitationId, UUID actorUserId) {
        requireActor(actorUserId);
        UUID tenantId = requireCurrentTenant();
        Objects.requireNonNull(invitationId, "invitationId");

        EmployeeInvitation existing = employeeInvitationRepository
                .findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Invitation not found: " + invitationId));
        requireDeletable(existing.getStatus(), existing.getExpiresAt());

        for (EmployeeInvitation older :
                employeeInvitationRepository.findByTenantIdAndSupersededById(tenantId, invitationId)) {
            older.setSupersededById(null);
            employeeInvitationRepository.save(older);
        }
        employeeInvitationRepository.delete(existing);
    }

    @Override
    @Transactional(readOnly = true)
    public EmployeeAccessResponse employeeAccess(UUID employeeId) {
        UUID tenantId = requireCurrentTenant();
        Employee employee = employeeRepository
                .findByIdAndTenantIdAndDeletedFalse(employeeId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + employeeId));

        UUID accountId = employee.getUserAccountId();
        if (accountId != null) {
            List<UUID> held = userRoleRepository.findByTenantIdAndUserAccountId(tenantId, accountId).stream()
                    .map(UserRole::getRoleId)
                    .toList();
            return new EmployeeAccessResponse(
                    EmployeeAccessResponse.State.ACTIVE, null, null, roleRefs(tenantId, held));
        }

        Optional<EmployeeInvitation> pending =
                employeeInvitationRepository.findActivePendingByEmployeeId(tenantId, employee.getId(), Instant.now());
        if (pending.isPresent()) {
            EmployeeInvitation inv = pending.get();
            Set<UUID> granted = new LinkedHashSet<>();
            roleRepository.findByTenantIdAndCode(tenantId, EMPLOYEE_ROLE).ifPresent(role -> granted.add(role.getId()));
            granted.addAll(inv.getRoleIds());
            return new EmployeeAccessResponse(
                    EmployeeAccessResponse.State.INVITED, inv.getId(), inv.getExpiresAt(), roleRefs(tenantId, granted));
        }

        return new EmployeeAccessResponse(EmployeeAccessResponse.State.NONE, null, null, List.of());
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> employeesWithoutAccess() {
        return employeeInvitationRepository.findEmployeeIdsWithoutAccess(requireCurrentTenant(), Instant.now());
    }

    /** The tenant's roles among {@code roleIds}, sorted by code; ids not in the tenant are dropped. */
    private List<EmployeeAccessResponse.RoleRef> roleRefs(UUID tenantId, Collection<UUID> roleIds) {
        if (roleIds.isEmpty()) {
            return List.of();
        }
        return roleRepository.findByTenantIdAndIdIn(tenantId, roleIds).stream()
                .map(role -> new EmployeeAccessResponse.RoleRef(role.getId(), role.getCode(), role.getName()))
                .sorted(Comparator.comparing(EmployeeAccessResponse.RoleRef::code))
                .toList();
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@code noRollbackFor}: an expired token is marked {@code EXPIRED} inside this transaction — the one
     * holding the row lock — and that change must commit even though the request fails.
     */
    @Override
    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public AcceptOutcome acceptInvitation(String token, String password) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Invitation token must not be blank");
        }
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("Password must not be blank");
        }

        String tokenHash = InvitationTokenUtils.hashToken(token);

        // Try user invitation first (security definer bypasses RLS)
        Optional<UserInvitation> userInvOpt = userInvitationRepository.findByTokenHashSecurityDefiner(tokenHash);
        if (userInvOpt.isPresent()) {
            return acceptUserInvitation(userInvOpt.get(), password);
        }

        // Try employee invitation (security definer bypasses RLS)
        Optional<EmployeeInvitation> empInvOpt = employeeInvitationRepository.findByTokenHashSecurityDefiner(tokenHash);
        if (empInvOpt.isPresent()) {
            return acceptEmployeeInvitation(empInvOpt.get(), password);
        }

        throw new IllegalArgumentException("Invalid invitation token");
    }

    private AcceptOutcome acceptUserInvitation(UserInvitation rawInv, String password) {
        UUID tenantId = rawInv.getTenantId();
        boolean unbindAtCommit = bindTenantUntilTransactionEnds(tenantId);
        try {
            UserInvitation inv = userInvitationRepository
                    .findByIdForUpdate(rawInv.getId(), tenantId)
                    .orElse(rawInv);

            refuseUnlessPending(inv.getStatus());
            if (inv.isExpired()) {
                markExpired(inv);
                userInvitationRepository.saveAndFlush(inv);
                throw new InvitationExpiredException();
            }

            // 1. Provision or reuse Keycloak user (W-24.2 §13 decision 2) and set the chosen password (D-88).
            //    A refused password throws before anything below is written; the invitation stays PENDING.
            KeycloakProvisioningService.ProvisioningResult provisioning =
                    keycloakProvisioningService.getOrCreateKeycloakUser(inv.getEmail(), null, null, password);
            UUID keycloakUserId = provisioning.keycloakUserId();

            try {
                // 2. Provision or sync core.user_account
                userProfileSyncService.sync(tenantId, keycloakUserId, inv.getEmail(), null, null);
                UserAccount account = userAccountRepository
                        .findByTenantIdAndKeycloakUserId(tenantId, keycloakUserId)
                        .orElseThrow(() -> new IllegalStateException(
                                "Failed to find or create user account for " + keycloakUserId));

                // 3. Provision core.user_tenant mapping
                jdbcTemplate.update(
                        "INSERT INTO core.user_tenant (tenant_id, user_id, created_by, updated_by) VALUES (?, ?, 'invitation-accept', 'invitation-accept') ON CONFLICT (user_id, tenant_id) DO NOTHING",
                        tenantId,
                        keycloakUserId);

                // 4. Add the invitation's roles to whatever the account already holds
                List<UUID> roles =
                        userInvitationRoleRepository.findByTenantIdAndInvitationId(tenantId, inv.getId()).stream()
                                .map(UserInvitationRole::getRoleId)
                                .toList();
                grantRoles(tenantId, account.getId(), roles);

                // 5. Mark invitation accepted
                inv.setStatus(InvitationStatus.ACCEPTED);
                inv.setAcceptedAt(Instant.now());
                inv.setUpdatedAt(Instant.now());
                inv.setUpdatedBy("invitation-accept");
                userInvitationRepository.save(inv);
                return provisioning.outcome();
            } catch (RuntimeException e) {
                compensate(provisioning);
                throw e;
            }
        } finally {
            if (!unbindAtCommit) {
                TenantContext.clear();
            }
        }
    }

    private AcceptOutcome acceptEmployeeInvitation(EmployeeInvitation rawInv, String password) {
        UUID tenantId = rawInv.getTenantId();
        boolean unbindAtCommit = bindTenantUntilTransactionEnds(tenantId);
        try {
            EmployeeInvitation inv = employeeInvitationRepository
                    .findByIdForUpdate(rawInv.getId(), tenantId)
                    .orElse(rawInv);

            refuseUnlessPending(inv.getStatus());
            if (inv.isExpired()) {
                markExpired(inv);
                employeeInvitationRepository.saveAndFlush(inv);
                throw new InvitationExpiredException();
            }

            Employee employee = employeeRepository
                    .findByIdAndTenantIdAndDeletedFalse(inv.getEmployeeId(), tenantId)
                    .orElseThrow(() ->
                            new IllegalStateException("Employee not found for invitation: " + inv.getEmployeeId()));

            // 1. Provision Keycloak user and set the chosen password (D-88); a refused password throws here
            KeycloakProvisioningService.ProvisioningResult provisioning =
                    keycloakProvisioningService.getOrCreateKeycloakUser(
                            inv.getEmail(), employee.getFirstName(), employee.getLastName(), password);
            UUID keycloakUserId = provisioning.keycloakUserId();

            try {
                // 2. Provision core.user_account
                userProfileSyncService.sync(
                        tenantId, keycloakUserId, inv.getEmail(), employee.getFirstName(), employee.getLastName());
                UserAccount account = userAccountRepository
                        .findByTenantIdAndKeycloakUserId(tenantId, keycloakUserId)
                        .orElseThrow(() -> new IllegalStateException(
                                "Failed to find or create user account for " + keycloakUserId));

                // 3. Provision core.user_tenant mapping
                jdbcTemplate.update(
                        "INSERT INTO core.user_tenant (tenant_id, user_id, created_by, updated_by) VALUES (?, ?, 'invitation-accept', 'invitation-accept') ON CONFLICT (user_id, tenant_id) DO NOTHING",
                        tenantId,
                        keycloakUserId);

                // 4. Add the seeded 'employee' role (W-24.2 §6) and the invitation's roles (W-73.3) to whatever
                //    the account already holds
                Role employeeRole = roleRepository
                        .findByTenantIdAndCode(tenantId, EMPLOYEE_ROLE)
                        .orElseThrow(() ->
                                new IllegalStateException("Seeded 'employee' role not found in tenant " + tenantId));
                Set<UUID> granted = new LinkedHashSet<>();
                granted.add(employeeRole.getId());
                granted.addAll(survivingRoleIds(tenantId, inv.getRoleIds(), inv.getId()));
                grantRoles(tenantId, account.getId(), granted);

                // 5. Link the employee to the account
                employee.setUserAccountId(account.getId());
                employeeRepository.save(employee);

                // 6. Mark invitation accepted
                inv.setStatus(InvitationStatus.ACCEPTED);
                inv.setAcceptedAt(Instant.now());
                inv.setUpdatedAt(Instant.now());
                inv.setUpdatedBy("invitation-accept");
                employeeInvitationRepository.save(inv);
                return provisioning.outcome();
            } catch (RuntimeException e) {
                compensate(provisioning);
                throw e;
            }
        } finally {
            if (!unbindAtCommit) {
                TenantContext.clear();
            }
        }
    }

    /**
     * The invitation's role ids that still name a role in this tenant other than {@code platform-admin}.
     * {@code role_ids} carries no foreign key, so a custom role deleted while the invitation was pending
     * leaves a stale id behind; it is dropped here rather than failing the acceptance or the resend.
     */
    private List<UUID> survivingRoleIds(UUID tenantId, Collection<UUID> roleIds, UUID invitationId) {
        List<UUID> surviving = new ArrayList<>();
        for (UUID roleId : roleIds) {
            boolean grantable = roleRepository
                    .findByIdAndTenantId(roleId, tenantId)
                    .filter(role -> !PLATFORM_ADMIN_ROLE.equals(role.getCode()) && !role.isArchived())
                    .isPresent();
            if (grantable) {
                surviving.add(roleId);
            } else {
                log.info(
                        "Invitation {} role {} no longer exists in tenant {} and is dropped",
                        invitationId,
                        roleId,
                        tenantId);
            }
        }
        return surviving;
    }

    /**
     * Adds {@code roleIds} to the account's current roles — never replaces them. An account reused from
     * another invitation (§13 decision 2) keeps what it already holds in this tenant.
     */
    private void grantRoles(UUID tenantId, UUID userAccountId, Collection<UUID> roleIds) {
        if (roleIds.isEmpty()) {
            return;
        }
        Set<UUID> union = new LinkedHashSet<>();
        for (UserRole held : userRoleRepository.findByTenantIdAndUserAccountId(tenantId, userAccountId)) {
            union.add(held.getRoleId());
        }
        if (union.containsAll(roleIds)) {
            return;
        }
        union.addAll(roleIds);
        roleService.replaceUserRoles(userAccountId, new UserRolesRequest(new ArrayList<>(union)));
    }

    /** Deletes a Keycloak user this acceptance created, so a failed acceptance leaves no orphan. */
    private void compensate(KeycloakProvisioningService.ProvisioningResult provisioning) {
        if (!provisioning.newlyCreated()) {
            return;
        }
        try {
            keycloakProvisioningService.deleteKeycloakUser(provisioning.keycloakUserId());
        } catch (RuntimeException cleanupEx) {
            log.warn(
                    "Failed compensating deletion of Keycloak user {}: {}",
                    provisioning.keycloakUserId(),
                    cleanupEx.getMessage());
        }
    }

    /** Accepted, revoked, declined and expired are all final; the caller learns only that it is refused. */
    private static void refuseUnlessPending(InvitationStatus status) {
        switch (status) {
            case PENDING -> {}
            case ACCEPTED -> throw new IllegalStateException("Invitation has already been accepted");
            case REVOKED -> throw new IllegalStateException("Invitation has been revoked");
            case DECLINED -> throw new IllegalStateException("Invitation has been declined");
            case EXPIRED -> throw new InvitationExpiredException();
        }
    }

    private static void markExpired(UserInvitation inv) {
        inv.setStatus(InvitationStatus.EXPIRED);
        inv.setUpdatedAt(Instant.now());
        inv.setUpdatedBy("system");
    }

    private static void markExpired(EmployeeInvitation inv) {
        inv.setStatus(InvitationStatus.EXPIRED);
        inv.setUpdatedAt(Instant.now());
        inv.setUpdatedBy("system");
    }

    /** {@code noRollbackFor} for the reason {@link #acceptInvitation(String, String)} gives. */
    @Override
    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public void declineInvitation(String token, String reason) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Invitation token must not be blank");
        }
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("Decline reason must not be blank");
        }
        if (reason.length() > 500) {
            throw new IllegalArgumentException("Decline reason cannot exceed 500 characters");
        }

        String tokenHash = InvitationTokenUtils.hashToken(token);

        Optional<UserInvitation> userInvOpt = userInvitationRepository.findByTokenHashSecurityDefiner(tokenHash);
        if (userInvOpt.isPresent()) {
            UserInvitation rawInv = userInvOpt.get();
            boolean unbindAtCommit = bindTenantUntilTransactionEnds(rawInv.getTenantId());
            try {
                UserInvitation inv = userInvitationRepository
                        .findByIdForUpdate(rawInv.getId(), rawInv.getTenantId())
                        .orElse(rawInv);
                refuseUnlessPending(inv.getStatus());
                if (inv.isExpired()) {
                    markExpired(inv);
                    userInvitationRepository.saveAndFlush(inv);
                    throw new InvitationExpiredException();
                }
                inv.setStatus(InvitationStatus.DECLINED);
                inv.setDeclinedAt(Instant.now());
                inv.setDeclineReason(reason.trim());
                inv.setUpdatedAt(Instant.now());
                inv.setUpdatedBy("invitation-decline");
                userInvitationRepository.save(inv);
                return;
            } finally {
                if (!unbindAtCommit) {
                    TenantContext.clear();
                }
            }
        }

        Optional<EmployeeInvitation> empInvOpt = employeeInvitationRepository.findByTokenHashSecurityDefiner(tokenHash);
        if (empInvOpt.isPresent()) {
            EmployeeInvitation rawInv = empInvOpt.get();
            boolean unbindAtCommit = bindTenantUntilTransactionEnds(rawInv.getTenantId());
            try {
                EmployeeInvitation inv = employeeInvitationRepository
                        .findByIdForUpdate(rawInv.getId(), rawInv.getTenantId())
                        .orElse(rawInv);
                refuseUnlessPending(inv.getStatus());
                if (inv.isExpired()) {
                    markExpired(inv);
                    employeeInvitationRepository.saveAndFlush(inv);
                    throw new InvitationExpiredException();
                }
                inv.setStatus(InvitationStatus.DECLINED);
                inv.setDeclinedAt(Instant.now());
                inv.setDeclineReason(reason.trim());
                inv.setUpdatedAt(Instant.now());
                inv.setUpdatedBy("invitation-decline");
                employeeInvitationRepository.save(inv);
                return;
            } finally {
                if (!unbindAtCommit) {
                    TenantContext.clear();
                }
            }
        }

        throw new IllegalArgumentException("Invalid invitation token");
    }

    /**
     * Binds {@code tenantId} for the rest of the current transaction and unbinds it only once that
     * transaction has completed. Returns {@code true} when the unbind is deferred that way, {@code false}
     * when no transaction is active and the caller must clear the context itself.
     *
     * <p>Clearing in a {@code finally} block, as before, unbound the tenant before the commit. The flush
     * at commit then fired the audit listener on the employee update ({@code Employee} is
     * {@code @Audited}, and acceptance links it to its account), which needs the tenant for the row
     * and for the RLS-bound insert after commit. It threw "No tenant bound to this thread", the commit
     * failed, and the acceptance answered {@code 500} after the Keycloak user already existed —
     * outside the compensation block, so that user survived and every retry failed the same way.
     */
    private static boolean bindTenantUntilTransactionEnds(UUID tenantId) {
        TenantContext.set(tenantId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return false;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                TenantContext.clear();
            }
        });
        return true;
    }

    private UUID requireCurrentTenant() {
        return TenantContext.require();
    }

    /**
     * The audit column {@code invited_by_user_id} is {@code NOT NULL} and must name a real person. With no
     * authenticated actor the request is refused rather than stamped with an invented id.
     */
    private static void requireActor(UUID actorUserId) {
        if (actorUserId == null) {
            throw new IllegalStateException("No authenticated user could be resolved to record as the inviter");
        }
    }

    private String getTenantName(UUID tenantId) {
        try {
            List<String> names = jdbcTemplate.query(
                    "SELECT name FROM core.tenant WHERE tenant_id = ?", (rs, rowNum) -> rs.getString("name"), tenantId);
            return names.isEmpty() ? "Infinevo" : names.get(0);
        } catch (Exception e) {
            return "Infinevo";
        }
    }

    /**
     * The absolute link the invitee opens: the frontend accept page, never the POST API path. Null when
     * {@code invitation.link.base-url} is not configured.
     */
    String invitationLink(String token) {
        if (linkBaseUrl.isEmpty()) {
            return null;
        }
        return linkBaseUrl + (linkBaseUrl.contains("?") ? "&" : "?") + "token=" + token;
    }

    @Override
    public boolean canSendInvitationEmail() {
        return notificationService != null && !linkBaseUrl.isEmpty();
    }

    private void sendUserInvitationNotification(String email, UUID tenantId, String token) {
        if (notificationService == null) {
            return;
        }
        String link = invitationLink(token);
        if (link == null) {
            log.error(
                    "User invitation email not composed: invitation.link.base-url (INVITATION_LINK_BASE_URL) is not set");
            return;
        }
        try {
            Map<String, Object> data = Map.of(
                    NotificationService.RECIPIENT_EMAIL, email, "tenant_name", getTenantName(tenantId), "link", link);
            notificationService.compose(NotificationEvent.USER_INVITATION, null, data);
        } catch (Exception e) {
            // The exception class only: a message could quote the rendered link, and with it the token.
            log.warn(
                    "Could not compose user invitation notification: {}",
                    e.getClass().getSimpleName());
        }
    }

    private void sendEmployeeInvitationNotification(String email, UUID tenantId, String token, String employeeName) {
        if (notificationService == null) {
            return;
        }
        String link = invitationLink(token);
        if (link == null) {
            log.error(
                    "Employee invitation email not composed: invitation.link.base-url (INVITATION_LINK_BASE_URL) is not set");
            return;
        }
        try {
            Map<String, Object> data = Map.of(
                    NotificationService.RECIPIENT_EMAIL,
                    email,
                    "employee_name",
                    employeeName != null && !employeeName.isBlank() ? employeeName : email,
                    "tenant_name",
                    getTenantName(tenantId),
                    "link",
                    link);
            notificationService.compose(NotificationEvent.EMPLOYEE_INVITATION, null, data);
        } catch (Exception e) {
            log.warn(
                    "Could not compose employee invitation notification: {}",
                    e.getClass().getSimpleName());
        }
    }
}
