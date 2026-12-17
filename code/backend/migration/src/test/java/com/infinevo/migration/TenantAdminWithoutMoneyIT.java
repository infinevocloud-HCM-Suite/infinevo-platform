package com.infinevo.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.shared.test.EnabledIfDockerAvailable;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-128.3 (V318): the seeded tenant-admin role holds no money action. A company that existed before keeps what
 * its admins had through the carry-over role; a new company's tenant-admin starts without; the guard holds the
 * rule against every later grant; a bootstrap session keeps every money action.
 */
@EnabledIfDockerAvailable
class TenantAdminWithoutMoneyIT {

    private static final String DATABASE = "infinevo_tenant_admin_without_money";
    private static final String CARRY_OVER = "admin-money-access";

    /** A company with one tenant admin, created before V318. */
    private static final UUID EXISTING = UUID.randomUUID();
    /** A company created before V318 that nobody administers yet. */
    private static final UUID EXISTING_NO_ADMIN = UUID.randomUUID();
    /** A company created after V318. */
    private static final UUID NEW_TENANT = UUID.randomUUID();

    private static UUID existingAdmin;
    private static String jdbcUrl;

    @BeforeAll
    static void migrateWithACompanyAlreadyThere() throws SQLException {
        jdbcUrl = PostgresTestContainerInitializer.provisionAdditionalDatabase(DATABASE);
        launch("--spring.flyway.target=317");
        try (Connection conn = connection()) {
            insertTenant(conn, EXISTING, "W-128 existing company");
            insertTenant(conn, EXISTING_NO_ADMIN, "W-128 existing company, no admin");
            existingAdmin = insertUser(conn, EXISTING, "admin@w128-existing.test");
            giveRole(conn, EXISTING, existingAdmin, "tenant-admin");
            assertThat(holds(conn, EXISTING, "tenant-admin", "payroll.salary.read"))
                    .as("before V318 the tenant admin holds salary read")
                    .isTrue();
        }
        launch();
        try (Connection conn = connection()) {
            insertTenant(conn, NEW_TENANT, "W-128 new company");
        }
    }

    @Test
    @DisplayName("is_money follows the rule for every action in the catalogue")
    void catalogueFollowsTheRule() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(count(conn, "SELECT count(*) FROM reference.action WHERE is_money"))
                    .isPositive();
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM reference.action WHERE is_money <> core.is_money_action_code(code)"))
                    .as("no action disagrees with core.is_money_action_code")
                    .isZero();
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM reference.action WHERE module = 'payroll' AND NOT is_money"
                                    + " AND code NOT LIKE '%\\_own' ESCAPE '\\'"
                                    + " AND code <> 'payroll.tax_declaration.submit'"))
                    .as("every payroll action that is not employee self-service is money")
                    .isZero();
            for (String money : List.of(
                    "payroll.salary.read",
                    "payroll.run.view_amounts",
                    "payroll.settings.manage",
                    "core.employee_bank.read",
                    "core.pay_input.write")) {
                assertThat(isMoney(conn, money)).as(money).isTrue();
            }
            for (String notMoney : List.of(
                    "payroll.payslip.read_own",
                    "payroll.tax_declaration.submit",
                    "payroll.reimbursement_claim.submit_own",
                    "core.org.manage",
                    "core.role.manage",
                    "core.employee.read")) {
                assertThat(isMoney(conn, notMoney)).as(notMoney).isFalse();
            }
        }
    }

    @Test
    @DisplayName("A new company's tenant admin holds no money action and keeps organisation setup")
    void newTenantAdminHasNoMoney() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(moneyActionsHeld(conn, NEW_TENANT, "tenant-admin")).isZero();
            for (String setup :
                    List.of("core.role.manage", "core.user.manage", "core.org.manage", "core.tenant.manage")) {
                assertThat(holds(conn, NEW_TENANT, "tenant-admin", setup))
                        .as(setup)
                        .isTrue();
            }
            assertThat(roleExists(conn, NEW_TENANT, CARRY_OVER))
                    .as("the carry-over role is for companies that existed before")
                    .isFalse();
            assertThat(holds(conn, NEW_TENANT, "payroll-officer", "payroll.salary.read"))
                    .as("the payroll officer is untouched")
                    .isTrue();
            assertThat(holds(conn, NEW_TENANT, "platform-admin", "payroll.salary.read"))
                    .as("platform-admin is untouched")
                    .isTrue();
        }
    }

    @Test
    @DisplayName("An existing company's admin keeps every money action through the carry-over role")
    void existingAdminKeepsAccessThroughCarryOverRole() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(moneyActionsHeld(conn, EXISTING, "tenant-admin")).isZero();
            // The probe actions another test adds were not in the catalogue when V318 ran.
            int allMoney = count(
                    conn, "SELECT count(*) FROM reference.action WHERE is_money AND code NOT LIKE 'payroll.probe.%'");
            assertThat(moneyActionsHeld(conn, EXISTING, CARRY_OVER))
                    .as("tenant-admin held every money action before, so the carry-over role holds them all")
                    .isEqualTo(allMoney);
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM core.role_action ra JOIN core.role r ON r.id = ra.role_id"
                                    + " JOIN reference.action a ON a.code = ra.action_code"
                                    + " WHERE r.tenant_id = '" + EXISTING + "' AND r.code = '" + CARRY_OVER
                                    + "' AND NOT a.is_money"))
                    .as("and nothing else")
                    .isZero();
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM core.role WHERE tenant_id = '" + EXISTING + "' AND code = '"
                                    + CARRY_OVER + "' AND NOT is_system AND archived_at IS NULL"))
                    .as("an ordinary editable role")
                    .isEqualTo(1);
            assertThat(count(
                            conn,
                            "SELECT count(*) FROM core.user_role ur JOIN core.role r ON r.id = ur.role_id"
                                    + " WHERE ur.tenant_id = '" + EXISTING + "' AND ur.user_account_id = '"
                                    + existingAdmin + "' AND r.code = '" + CARRY_OVER + "'"))
                    .as("the admin was given it")
                    .isEqualTo(1);
        }
    }

    @Test
    @DisplayName("A company nobody administers gets no carry-over role")
    void noAdminNoCarryOverRole() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(roleExists(conn, EXISTING_NO_ADMIN, CARRY_OVER)).isFalse();
            assertThat(moneyActionsHeld(conn, EXISTING_NO_ADMIN, "tenant-admin"))
                    .isZero();
        }
    }

    @Test
    @DisplayName("Guard: a money action granted to tenant-admin is dropped without an error; other roles take it")
    void guardDropsMoneyGrantToTenantAdmin() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(grant(conn, NEW_TENANT, "tenant-admin", "payroll.salary.read"))
                    .as("rows inserted")
                    .isZero();
            assertThat(holds(conn, NEW_TENANT, "tenant-admin", "payroll.salary.read"))
                    .isFalse();
            assertThat(grant(conn, NEW_TENANT, "manager", "payroll.salary.read"))
                    .as("the guard is about tenant-admin only")
                    .isEqualTo(1);
        }
    }

    @Test
    @DisplayName("A payroll action added later is money without being told, and a re-seed does not hand it over")
    void laterPayrollActionIsMoney() throws SQLException {
        try (Connection conn = connection();
                Statement st = conn.createStatement()) {
            st.executeUpdate("INSERT INTO reference.action (code, name, module) VALUES"
                    + " ('payroll.probe.read', 'W-128 probe', 'payroll'),"
                    + " ('payroll.probe.read_own', 'W-128 probe own', 'payroll'),"
                    + " ('core.probe.read', 'W-128 probe core', 'core')");
            assertThat(isMoney(conn, "payroll.probe.read")).isTrue();
            assertThat(isMoney(conn, "payroll.probe.read_own")).isFalse();
            assertThat(isMoney(conn, "core.probe.read")).isFalse();

            st.execute("SELECT core.seed_system_roles('" + NEW_TENANT + "')");
            assertThat(holds(conn, NEW_TENANT, "tenant-admin", "payroll.probe.read"))
                    .as("the seed grants every catalogue code to tenant-admin; the guard drops this one")
                    .isFalse();
            assertThat(holds(conn, NEW_TENANT, "tenant-admin", "payroll.probe.read_own"))
                    .isTrue();
            assertThat(holds(conn, NEW_TENANT, "tenant-admin", "core.probe.read"))
                    .isTrue();
            assertThat(holds(conn, NEW_TENANT, "platform-admin", "payroll.probe.read"))
                    .isTrue();
        }
    }

    @Test
    @DisplayName("A bootstrap session holds tenant-admin's actions and every money action")
    void bootstrapSessionKeepsMoney() throws SQLException {
        UUID staff = UUID.randomUUID();
        try (Connection conn = connection()) {
            UUID session;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO core.impersonation_session (tenant_id, platform_user_id, reason, expires_at)"
                            + " VALUES (?, ?, 'W-128 test', CURRENT_TIMESTAMP + INTERVAL '1 hour') RETURNING id")) {
                ps.setObject(1, NEW_TENANT);
                ps.setObject(2, staff);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    session = rs.getObject(1, UUID.class);
                }
            }
            List<String> codes;
            try (PreparedStatement ps =
                    conn.prepareStatement("SELECT action_codes FROM core.resolve_impersonation(?, ?)")) {
                ps.setObject(1, session);
                ps.setObject(2, staff);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    Array array = rs.getArray(1);
                    codes = Arrays.asList((String[]) array.getArray());
                }
            }
            assertThat(codes).contains("payroll.salary.read", "payroll.run.execute", "core.employee_bank.read");
            assertThat(codes).contains("core.role.manage", "core.org.manage");
            assertThat(codes).doesNotContain("core.tenant.provision", "core.tenant.impersonate");
            assertThat(codes).doesNotHaveDuplicates();
        }
    }

    private static boolean isMoney(Connection conn, String code) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT is_money FROM reference.action WHERE code = ?")) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("action %s exists", code).isTrue();
                return rs.getBoolean(1);
            }
        }
    }

    private static int moneyActionsHeld(Connection conn, UUID tenant, String roleCode) throws SQLException {
        String sql = "SELECT count(*) FROM core.role_action ra"
                + " JOIN core.role r ON r.tenant_id = ra.tenant_id AND r.id = ra.role_id"
                + " JOIN reference.action a ON a.code = ra.action_code AND a.is_money"
                + " WHERE r.tenant_id = ? AND r.code = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, tenant);
            ps.setString(2, roleCode);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static boolean holds(Connection conn, UUID tenant, String roleCode, String actionCode) throws SQLException {
        String sql = "SELECT count(*) FROM core.role_action ra"
                + " JOIN core.role r ON r.tenant_id = ra.tenant_id AND r.id = ra.role_id"
                + " WHERE r.tenant_id = ? AND r.code = ? AND ra.action_code = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, tenant);
            ps.setString(2, roleCode);
            ps.setString(3, actionCode);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static boolean roleExists(Connection conn, UUID tenant, String roleCode) throws SQLException {
        try (PreparedStatement ps =
                conn.prepareStatement("SELECT count(*) FROM core.role WHERE tenant_id = ? AND code = ?")) {
            ps.setObject(1, tenant);
            ps.setString(2, roleCode);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    /** Grants as a migration would, and answers how many rows went in. */
    private static int grant(Connection conn, UUID tenant, String roleCode, String actionCode) throws SQLException {
        String sql = "INSERT INTO core.role_action (tenant_id, role_id, action_code)"
                + " SELECT r.tenant_id, r.id, ? FROM core.role r WHERE r.tenant_id = ? AND r.code = ?"
                + " ON CONFLICT (tenant_id, role_id, action_code) DO NOTHING";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, actionCode);
            ps.setObject(2, tenant);
            ps.setString(3, roleCode);
            return ps.executeUpdate();
        }
    }

    private static int count(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void insertTenant(Connection conn, UUID tenantId, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO core.tenant (tenant_id, name) VALUES (?, ?)")) {
            ps.setObject(1, tenantId);
            ps.setString(2, name);
            ps.executeUpdate();
        }
    }

    private static UUID insertUser(Connection conn, UUID tenant, String email) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO core.user_account (tenant_id, keycloak_user_id, email) VALUES (?, ?, ?) RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setObject(2, UUID.randomUUID());
            ps.setString(3, email);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static void giveRole(Connection conn, UUID tenant, UUID user, String roleCode) throws SQLException {
        try (PreparedStatement ps =
                conn.prepareStatement("INSERT INTO core.user_role (tenant_id, user_account_id, role_id)"
                        + " SELECT r.tenant_id, ?, r.id FROM core.role r WHERE r.tenant_id = ? AND r.code = ?")) {
            ps.setObject(1, user);
            ps.setObject(2, tenant);
            ps.setString(3, roleCode);
            assertThat(ps.executeUpdate()).isEqualTo(1);
        }
    }

    private static void launch(String... extra) {
        String[] base = {
            "--DB_URL=" + jdbcUrl,
            "--DB_MIGRATION_USERNAME=" + PostgresTestContainerInitializer.MIGRATION_USER,
            "--DB_MIGRATION_PASSWORD=" + PostgresTestContainerInitializer.MIGRATION_USER_PASSWORD
        };
        String[] args = new String[base.length + extra.length];
        System.arraycopy(base, 0, args, 0, base.length);
        System.arraycopy(extra, 0, args, base.length, extra.length);
        MigrationApplication.launch(args);
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(
                jdbcUrl,
                PostgresTestContainerInitializer.MIGRATION_USER,
                PostgresTestContainerInitializer.MIGRATION_USER_PASSWORD);
    }
}
