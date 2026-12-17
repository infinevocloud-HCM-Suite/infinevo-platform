package com.infinevo.core.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.shared.authz.PermissionCache;
import com.infinevo.shared.identity.UserAccount;
import com.infinevo.shared.identity.UserAccountRepository;
import com.infinevo.shared.tenant.PlatformTenant;
import com.infinevo.shared.tenant.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * W-128 spec section 7: {@link RoleServiceImpl#grantTenantAdmin} adds before it removes, the last-active-admin
 * guard still runs on the removal, and the refusals of section 2. No Spring context.
 */
class RoleServiceImplGrantTenantAdminTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_TENANT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private RoleRepository roleRepository;
    private UserRoleRepository userRoleRepository;
    private UserAccountRepository userAccountRepository;
    private PermissionCache permissionCache;
    private RoleService service;
    private Role tenantAdmin;
    private final List<UserRole> grants = new ArrayList<>();

    @BeforeEach
    void setUp() {
        roleRepository = mock(RoleRepository.class);
        userRoleRepository = mock(UserRoleRepository.class);
        userAccountRepository = mock(UserAccountRepository.class);
        permissionCache = mock(PermissionCache.class);
        service = new RoleServiceImpl(
                roleRepository,
                mock(RoleActionRepository.class),
                userRoleRepository,
                mock(ActionRepository.class),
                userAccountRepository,
                permissionCache,
                new PlatformTenant());

        tenantAdmin = new Role(TENANT, "tenant-admin", "Tenant administrator", "t");
        ReflectionTestUtils.setField(tenantAdmin, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(tenantAdmin, "system", true);
        when(roleRepository.findByTenantIdAndCode(TENANT, "tenant-admin")).thenReturn(Optional.of(tenantAdmin));
        when(userRoleRepository.findByTenantIdAndUserAccountId(any(), any())).thenAnswer(inv -> grants.stream()
                .filter(ur -> ur.getUserAccountId().equals(inv.getArgument(1)))
                .toList());
        when(userRoleRepository.saveAndFlush(any(UserRole.class))).thenAnswer(inv -> {
            UserRole saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            return saved;
        });
        when(userRoleRepository.countActiveHolders(TENANT, tenantAdmin.getId())).thenReturn(2L);

        TenantContext.set(TENANT);
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("grants tenant-admin to an active user, flushed, and keeps their other roles")
    void grantsWithoutRemoval() {
        UUID user = account(TENANT, UserAccount.STATUS_ACTIVE, "new@acme.test");
        UserRole hr = held(user, UUID.randomUUID());

        RoleService.TenantAdminGrant grant = service.grantTenantAdmin(user, null);

        assertThat(grant.grantedUserRoleId()).isNotNull();
        assertThat(grant.grantedUserAccountId()).isEqualTo(user);
        assertThat(grant.roleId()).isEqualTo(tenantAdmin.getId());
        assertThat(grant.removedUserRoleId()).isNull();
        verify(userRoleRepository).saveAndFlush(any(UserRole.class));
        verify(userRoleRepository, never()).delete(hr);
        verify(userRoleRepository, never()).delete(any(UserRole.class));
        verify(userRoleRepository, never()).deleteAll(any());
        verify(permissionCache).bumpVersion(TENANT);
    }

    @Test
    @DisplayName("with a removal: the grant is saved and flushed before the guard counts and the old grant goes")
    void addsBeforeItRemoves() {
        UUID user = account(TENANT, UserAccount.STATUS_ACTIVE, "new@acme.test");
        UUID old = account(TENANT, UserAccount.STATUS_ACTIVE, "old@acme.test");
        UserRole oldAdmin = held(old, tenantAdmin.getId());
        held(old, UUID.randomUUID()); // another role the old admin keeps

        RoleService.TenantAdminGrant grant = service.grantTenantAdmin(user, old);

        InOrder order = inOrder(userRoleRepository);
        order.verify(userRoleRepository).saveAndFlush(any(UserRole.class));
        order.verify(userRoleRepository).lockTenantAdminGuard(TENANT);
        order.verify(userRoleRepository).countActiveHolders(TENANT, tenantAdmin.getId());
        order.verify(userRoleRepository).delete(oldAdmin);
        verify(userRoleRepository, never()).deleteAll(any());
        assertThat(grant.removedUserRoleId()).isEqualTo(oldAdmin.getId());
        assertThat(grant.removedUserAccountId()).isEqualTo(old);
    }

    @Test
    @DisplayName("the last-active-admin guard still runs: a count of one refuses the removal")
    void guardStillRuns() {
        UUID user = account(TENANT, UserAccount.STATUS_ACTIVE, "new@acme.test");
        UUID old = account(TENANT, UserAccount.STATUS_ACTIVE, "old@acme.test");
        held(old, tenantAdmin.getId());
        when(userRoleRepository.countActiveHolders(TENANT, tenantAdmin.getId())).thenReturn(1L);

        assertThatThrownBy(() -> service.grantTenantAdmin(user, old))
                .isInstanceOf(RoleService.AdminGuardException.class)
                .hasMessageContaining("last active tenant administrator");
        verify(userRoleRepository, never()).delete(any(UserRole.class));
        verify(permissionCache, never()).bumpVersion(any());
    }

    @Test
    @DisplayName("refuses a user who is not active")
    void refusesNotActive() {
        UUID user = account(TENANT, "DISABLED", "off@acme.test");

        assertThatThrownBy(() -> service.grantTenantAdmin(user, null))
                .isInstanceOf(RoleService.AdminGuardException.class)
                .hasMessageContaining("not an active user");
        verify(userRoleRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("refuses a user who already holds tenant-admin")
    void refusesExistingAdmin() {
        UUID user = account(TENANT, UserAccount.STATUS_ACTIVE, "admin@acme.test");
        held(user, tenantAdmin.getId());

        assertThatThrownBy(() -> service.grantTenantAdmin(user, null))
                .isInstanceOf(RoleService.AdminGuardException.class)
                .hasMessageContaining("already a tenant administrator");
        verify(userRoleRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("refuses removing the new admin themselves")
    void refusesRemovingTheNewAdmin() {
        UUID user = account(TENANT, UserAccount.STATUS_ACTIVE, "new@acme.test");

        assertThatThrownBy(() -> service.grantTenantAdmin(user, user))
                .isInstanceOf(RoleService.AdminGuardException.class)
                .hasMessageContaining("cannot be the new administrator");
        verify(userRoleRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("refuses removing someone who does not hold tenant-admin")
    void refusesRemovingANonAdmin() {
        UUID user = account(TENANT, UserAccount.STATUS_ACTIVE, "new@acme.test");
        UUID other = account(TENANT, UserAccount.STATUS_ACTIVE, "other@acme.test");
        held(other, UUID.randomUUID());

        assertThatThrownBy(() -> service.grantTenantAdmin(user, other))
                .isInstanceOf(RoleService.AdminGuardException.class)
                .hasMessageContaining("not a tenant administrator");
        verify(userRoleRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("a user of another company is not found")
    void refusesAnotherCompanysUser() {
        UUID foreign = account(OTHER_TENANT, UserAccount.STATUS_ACTIVE, "x@other.test");

        assertThatThrownBy(() -> service.grantTenantAdmin(foreign, null))
                .isInstanceOf(RoleService.NotFoundException.class);
        UUID user = account(TENANT, UserAccount.STATUS_ACTIVE, "new@acme.test");
        assertThatThrownBy(() -> service.grantTenantAdmin(user, foreign))
                .isInstanceOf(RoleService.NotFoundException.class);
        verify(userRoleRepository, never()).saveAndFlush(any());
    }

    private UUID account(UUID tenantId, String status, String email) {
        UUID id = UUID.randomUUID();
        UserAccount account = mock(UserAccount.class);
        when(account.getId()).thenReturn(id);
        when(account.getTenantId()).thenReturn(tenantId);
        when(account.getStatus()).thenReturn(status);
        when(account.getEmail()).thenReturn(email);
        when(userAccountRepository.findById(id)).thenReturn(Optional.of(account));
        return id;
    }

    private UserRole held(UUID userAccountId, UUID roleId) {
        UserRole grant = new UserRole(TENANT, userAccountId, roleId, "t");
        ReflectionTestUtils.setField(grant, "id", UUID.randomUUID());
        grants.add(grant);
        return grant;
    }
}
