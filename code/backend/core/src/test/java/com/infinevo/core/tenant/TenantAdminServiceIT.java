package com.infinevo.core.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.authz.RoleService;
import com.infinevo.shared.audit.AuditWriter;
import com.infinevo.shared.authz.PermissionDeniedException;
import com.infinevo.shared.identity.UserProfileSyncService;
import com.infinevo.shared.tenant.PlatformTenant;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ContextConfiguration;

/**
 * W-128 spec section 7: a platform admin changes a company's tenant admin.
 *
 * <p>Runs as {@code app_user} against real Postgres, bound to the platform tenant with a platform user's token, as
 * the request is. So row-level security on {@code core.user_account}, {@code core.user_role},
 * {@code core.user_invitation} and {@code core.audit_log} is what the service has to satisfy in the target
 * company. Rows are then read as the schema owner, past RLS.
 */
@SpringBootTest(
        classes = TenantAdminServiceIT.App.class,
        properties = "invitation.link.base-url=" + TenantAdminServiceIT.LINK_BASE)
@ContextConfiguration(initializers = {PostgresTestContainerInitializer.class, AuthzTestSchema.Initializer.class})
class TenantAdminServiceIT extends AbstractIntegrationTest {

    static final String LINK_BASE = "https://app.infinevo.test/invitations/accept";

    @Autowired
    private TenantAdminService tenantAdminService;

    @Autowired
    private PlatformTenant platformTenant;

    private UUID platformUser;
    private UUID company;
    private UUID admin;
    private UUID hrUser;

    /** The authz test database has no notification tables; add the shipped scripts once. */
    @BeforeAll
    static void notificationTables() throws Exception {
        try (Connection conn = AuthzTestSchema.migrationConnection()) {
            if (!exists(conn, "core.notification")) {
                for (String script : new String[] {
                    "core/V038__notification_template.sql",
                    "core/V039__notification.sql",
                    "core/V093__reminder_rule.sql",
                    "core/V096__scheduled_report_notification.sql"
                }) {
                    try (InputStream is = TenantAdminServiceIT.class
                                    .getClassLoader()
                                    .getResourceAsStream("db/migration/" + script);
                            Statement st = conn.createStatement()) {
                        st.execute(new String(is.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
            }
        }
    }

    @BeforeEach
    void setUp() throws SQLException {
        company = AuthzTestSchema.insertTenant("Admin Change Corp " + UUID.randomUUID());
        admin = AuthzTestSchema.insertUserAccount(company, "admin-" + UUID.randomUUID() + "@acme.test");
        AuthzTestSchema.grant(company, admin, AuthzTestSchema.roleId(company, "tenant-admin"));
        hrUser = AuthzTestSchema.insertUserAccount(company, "hr-" + UUID.randomUUID() + "@acme.test");
        AuthzTestSchema.grant(company, hrUser, AuthzTestSchema.roleId(company, "hr"));

        platformUser = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "none")
                .subject(platformUser.toString())
                .claim("email", "staff@infinevo.test")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        TenantContext.set(platformTenant.tenantId());
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("lists the company's users, marking its tenant admin")
    void listsUsers() {
        List<TenantUserResponse> users = tenantAdminService.listUsers(company);

        assertThat(users).extracting(TenantUserResponse::userAccountId).containsExactlyInAnyOrder(admin, hrUser);
        assertThat(users)
                .filteredOn(TenantUserResponse::tenantAdmin)
                .extracting(TenantUserResponse::userAccountId)
                .containsExactly(admin);
        assertThat(TenantContext.current()).as("binding restored").contains(platformTenant.tenantId());
    }

    @Test
    @DisplayName("way A: the user becomes tenant admin, keeps hr, and the audit row is in the company's log")
    void wayA_grantsKeepsOtherRolesAndAudits() throws Exception {
        List<TenantUserResponse> users =
                tenantAdminService.changeAdmin(company, new TenantAdminChangeRequest(hrUser, null, null), platformUser);

        assertThat(TenantContext.current()).as("binding restored").contains(platformTenant.tenantId());
        assertThat(users)
                .filteredOn(TenantUserResponse::tenantAdmin)
                .extracting(TenantUserResponse::userAccountId)
                .containsExactlyInAnyOrder(admin, hrUser);
        assertThat(rolesOf(hrUser)).containsExactlyInAnyOrder("hr", "tenant-admin");
        assertThat(rolesOf(admin)).containsExactly("tenant-admin");

        String grantId = ownerStrings(
                        "SELECT ur.id::text FROM core.user_role ur JOIN core.role r"
                                + " ON r.tenant_id = ur.tenant_id AND r.id = ur.role_id"
                                + " WHERE ur.user_account_id = ? AND r.code = 'tenant-admin'",
                        hrUser)
                .get(0);
        assertThat(ownerStrings(
                        "SELECT concat_ws('|', tenant_id, operation, coalesce(actor_user_id::text, '-'),"
                                + " coalesce(new_values ->> 'user_account_id', new_values::text, '-'))"
                                + " FROM core.audit_log WHERE entity_table = 'user_role' AND entity_id = ?",
                        grantId))
                .containsExactly(company + "|INSERT|" + platformUser + "|" + hrUser);
    }

    @Test
    @DisplayName("way A with removal: the old admin loses only tenant-admin, and the removal is audited")
    void wayA_withRemoval_oldAdminLosesOnlyTenantAdmin() throws Exception {
        AuthzTestSchema.grant(company, admin, AuthzTestSchema.roleId(company, "hr"));
        String oldGrant = ownerStrings(
                        "SELECT ur.id::text FROM core.user_role ur JOIN core.role r"
                                + " ON r.tenant_id = ur.tenant_id AND r.id = ur.role_id"
                                + " WHERE ur.user_account_id = ? AND r.code = 'tenant-admin'",
                        admin)
                .get(0);

        List<TenantUserResponse> users = tenantAdminService.changeAdmin(
                company, new TenantAdminChangeRequest(hrUser, admin, null), platformUser);

        assertThat(users)
                .filteredOn(TenantUserResponse::tenantAdmin)
                .extracting(TenantUserResponse::userAccountId)
                .containsExactly(hrUser);
        assertThat(rolesOf(admin)).containsExactly("hr");
        assertThat(rolesOf(hrUser)).containsExactlyInAnyOrder("hr", "tenant-admin");
        assertThat(ownerStrings(
                        "SELECT tenant_id::text || '|' || operation FROM core.audit_log"
                                + " WHERE entity_table = 'user_role' AND entity_id = ?",
                        oldGrant))
                .containsExactly(company + "|DELETE");
    }

    @Test
    @DisplayName("way A refuses a non-active user, an existing admin, another company's user and removing yourself")
    void wayA_refusals() throws Exception {
        UUID disabled = AuthzTestSchema.insertUserAccount(company, "off-" + UUID.randomUUID() + "@acme.test");
        ownerUpdate("UPDATE core.user_account SET status = 'DISABLED' WHERE id = ?", disabled);
        assertThatThrownBy(() -> tenantAdminService.changeAdmin(
                        company, new TenantAdminChangeRequest(disabled, null, null), platformUser))
                .isInstanceOf(RoleService.AdminGuardException.class);

        assertThatThrownBy(() -> tenantAdminService.changeAdmin(
                        company, new TenantAdminChangeRequest(admin, null, null), platformUser))
                .isInstanceOf(RoleService.AdminGuardException.class);

        UUID elsewhere = AuthzTestSchema.insertTenant("Other Corp " + UUID.randomUUID());
        UUID foreign = AuthzTestSchema.insertUserAccount(elsewhere, "x-" + UUID.randomUUID() + "@other.test");
        assertThatThrownBy(() -> tenantAdminService.changeAdmin(
                        company, new TenantAdminChangeRequest(foreign, null, null), platformUser))
                .isInstanceOf(RoleService.NotFoundException.class);

        assertThatThrownBy(() -> tenantAdminService.changeAdmin(
                        company, new TenantAdminChangeRequest(hrUser, hrUser, null), platformUser))
                .isInstanceOf(RoleService.AdminGuardException.class);

        assertThat(rolesOf(hrUser)).containsExactly("hr");
        assertThat(rolesOf(admin)).containsExactly("tenant-admin");
        assertThat(TenantContext.current()).as("binding restored").contains(platformTenant.tenantId());
    }

    @Test
    @DisplayName("way B: a tenant-admin invitation is written in the company; the old admin stays")
    void wayB_invitesTenantAdmin() throws Exception {
        String email = "new-admin-" + UUID.randomUUID() + "@acme.test";

        tenantAdminService.changeAdmin(company, new TenantAdminChangeRequest(null, null, email), platformUser);

        assertThat(ownerStrings(
                        """
                        SELECT ui.email || '|' || ui.status || '|' || r.code || '|' || ui.invited_by_user_id::text
                          FROM core.user_invitation ui
                          JOIN core.user_invitation_role uir ON uir.invitation_id = ui.id
                          JOIN core.role r ON r.tenant_id = uir.tenant_id AND r.id = uir.role_id
                         WHERE ui.tenant_id = ?
                        """,
                        company))
                .containsExactly(email + "|PENDING|tenant-admin|" + platformUser);
        assertThat(rolesOf(admin)).containsExactly("tenant-admin");
    }

    @Test
    @DisplayName("way B refuses an email that is already a user of the company, whatever its case")
    void wayB_refusesExistingUser() throws Exception {
        String hrEmail = ownerStrings("SELECT email FROM core.user_account WHERE id = ?", hrUser)
                .get(0);

        assertThatThrownBy(() -> tenantAdminService.changeAdmin(
                        company, new TenantAdminChangeRequest(null, null, hrEmail.toUpperCase()), platformUser))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Use an existing user");
        assertThat(ownerStrings("SELECT id::text FROM core.user_invitation WHERE tenant_id = ?", company))
                .isEmpty();
    }

    @Test
    @DisplayName("the platform tenant is refused, an unknown tenant is not found, a customer tenant caller is denied")
    void platformTenantAndUnknownAndCustomerCaller() {
        assertThatThrownBy(() -> tenantAdminService.changeAdmin(
                        platformTenant.tenantId(), new TenantAdminChangeRequest(hrUser, null, null), platformUser))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tenantAdminService.listUsers(platformTenant.tenantId()))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> tenantAdminService.listUsers(UUID.randomUUID()))
                .isInstanceOf(TenantNotFoundException.class);

        TenantContext.set(company);
        assertThatThrownBy(() -> tenantAdminService.changeAdmin(
                        company, new TenantAdminChangeRequest(hrUser, null, null), platformUser))
                .isInstanceOf(PermissionDeniedException.class);
    }

    private List<String> rolesOf(UUID userAccountId) throws SQLException {
        return ownerStrings(
                "SELECT r.code FROM core.user_role ur JOIN core.role r ON r.tenant_id = ur.tenant_id"
                        + " AND r.id = ur.role_id WHERE ur.user_account_id = ? ORDER BY r.code",
                userAccountId);
    }

    private static List<String> ownerStrings(String sql, Object param) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            List<String> values = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    values.add(rs.getString(1));
                }
            }
            return values;
        }
    }

    private static void ownerUpdate(String sql, UUID param) throws SQLException {
        try (Connection conn = AuthzTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            ps.executeUpdate();
        }
    }

    private static boolean exists(Connection conn, String relation) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT to_regclass(?) IS NOT NULL")) {
            ps.setString(1, relation);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    /** {@code TenantAdminInvitationIT}'s context plus the audit writer. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @ComponentScan(
            basePackages = {
                "com.infinevo.core.invitation",
                "com.infinevo.core.notification",
                "com.infinevo.core.authz",
                "com.infinevo.core.employee",
                "com.infinevo.core.org",
                "com.infinevo.core.tenant",
                "com.infinevo.shared.authz"
            },
            excludeFilters = {
                @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
                @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = SpringBootConfiguration.class)
            })
    @EntityScan(
            basePackages = {
                "com.infinevo.core.invitation",
                "com.infinevo.core.notification",
                "com.infinevo.core.authz",
                "com.infinevo.core.employee",
                "com.infinevo.core.org",
                "com.infinevo.core.tenant",
                "com.infinevo.shared.audit",
                "com.infinevo.shared.identity"
            })
    @EnableJpaRepositories(
            basePackages = {
                "com.infinevo.core.invitation",
                "com.infinevo.core.notification",
                "com.infinevo.core.authz",
                "com.infinevo.core.employee",
                "com.infinevo.core.org",
                "com.infinevo.core.tenant",
                "com.infinevo.shared.audit",
                "com.infinevo.shared.identity"
            })
    @Import({UserProfileSyncService.class, AuditWriter.class})
    static class App {}
}
