package com.infinevo.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.shared.test.EnabledIfDockerAvailable;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-128.2 (V317): a reimbursement claim goes to finance. New companies from the seed; an existing company only
 * where its definition is the untouched seed and somebody active holds finance.
 */
@EnabledIfDockerAvailable
class ReimbursementApprovalToFinanceIT {

    private static final String DATABASE = "infinevo_reimbursement_to_finance";
    private static final String SEED_STEPS =
            "[{\"kind\": \"ROLE\", \"assignee\": \"tenant-admin\", \"escalate_after_days\": 3, \"per_item\": false}]";

    /** Seed definition, one active finance user: moves. */
    private static final UUID WITH_FINANCE = UUID.randomUUID();
    /** Seed definition, nobody holds finance: stays. */
    private static final UUID NO_FINANCE = UUID.randomUUID();
    /** Seed definition, the only finance user is disabled: stays. */
    private static final UUID DISABLED_FINANCE = UUID.randomUUID();
    /** The company changed its definition: stays as the company set it. */
    private static final UUID EDITED = UUID.randomUUID();
    /** Created after V317. */
    private static final UUID NEW_TENANT = UUID.randomUUID();

    private static UUID pendingRoleStep;
    private static UUID pendingPersonStep;
    private static UUID decidedStep;
    private static UUID namedApprover;
    private static UUID noFinancePendingStep;
    private static String jdbcUrl;

    @BeforeAll
    static void migrateWithCompaniesAlreadyThere() throws SQLException {
        jdbcUrl = PostgresTestContainerInitializer.provisionAdditionalDatabase(DATABASE);
        launch("--spring.flyway.target=316");
        try (Connection conn = connection()) {
            for (UUID tenant : new UUID[] {WITH_FINANCE, NO_FINANCE, DISABLED_FINANCE, EDITED}) {
                insertTenant(conn, tenant, "W-128.2 " + tenant);
            }
            giveRole(conn, WITH_FINANCE, insertUser(conn, WITH_FINANCE, "ACTIVE"), "finance");
            giveRole(conn, DISABLED_FINANCE, insertUser(conn, DISABLED_FINANCE, "DISABLED"), "finance");
            giveRole(conn, EDITED, insertUser(conn, EDITED, "ACTIVE"), "finance");
            update(
                    conn,
                    "UPDATE core.approval_definition SET steps = '[{\"kind\": \"ROLE\", \"assignee\": \"hr\","
                            + " \"escalate_after_days\": 5, \"per_item\": false}]'::jsonb"
                            + " WHERE tenant_id = '" + EDITED + "' AND flow_type = 'REIMBURSEMENT'");

            UUID claimant = insertEmployee(conn, WITH_FINANCE);
            namedApprover = insertEmployee(conn, WITH_FINANCE);
            UUID pending = insertInstance(conn, WITH_FINANCE, claimant, "PENDING");
            pendingRoleStep = insertStep(conn, WITH_FINANCE, pending, roleId(conn, WITH_FINANCE, "tenant-admin"), null);
            pendingPersonStep = insertStep(conn, WITH_FINANCE, pending, null, namedApprover);
            UUID approved = insertInstance(conn, WITH_FINANCE, claimant, "APPROVED");
            decidedStep = insertStep(conn, WITH_FINANCE, approved, roleId(conn, WITH_FINANCE, "tenant-admin"), null);
            update(conn, "UPDATE core.approval_step SET decision = 'APPROVED' WHERE id = '" + decidedStep + "'");

            UUID otherClaimant = insertEmployee(conn, NO_FINANCE);
            UUID otherPending = insertInstance(conn, NO_FINANCE, otherClaimant, "PENDING");
            noFinancePendingStep =
                    insertStep(conn, NO_FINANCE, otherPending, roleId(conn, NO_FINANCE, "tenant-admin"), null);
        }
        launch();
        try (Connection conn = connection()) {
            insertTenant(conn, NEW_TENANT, "W-128.2 new company");
        }
    }

    @Test
    @DisplayName("A new company's reimbursement step goes to finance")
    void newTenantSeedsFinance() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(assignee(conn, NEW_TENANT)).isEqualTo("finance");
        }
    }

    @Test
    @DisplayName("Seed definition and an active finance user: the definition and its pending role step move")
    void existingWithFinanceMoves() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(assignee(conn, WITH_FINANCE)).isEqualTo("finance");
            assertThat(stepRole(conn, pendingRoleStep)).isEqualTo(roleId(conn, WITH_FINANCE, "finance"));
        }
    }

    @Test
    @DisplayName("A step that names a person, and a step already decided, are left alone")
    void personStepAndDecidedStepUntouched() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(stepRole(conn, pendingPersonStep)).isNull();
            assertThat(stepEmployee(conn, pendingPersonStep)).isEqualTo(namedApprover);
            assertThat(stepRole(conn, decidedStep))
                    .as("history keeps who the step was with")
                    .isEqualTo(roleId(conn, WITH_FINANCE, "tenant-admin"));
        }
    }

    @Test
    @DisplayName("No active finance user: the company keeps tenant-admin, and so does its pending step")
    void noFinanceStays() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(assignee(conn, NO_FINANCE)).isEqualTo("tenant-admin");
            assertThat(assignee(conn, DISABLED_FINANCE)).isEqualTo("tenant-admin");
            assertThat(stepRole(conn, noFinancePendingStep)).isEqualTo(roleId(conn, NO_FINANCE, "tenant-admin"));
        }
    }

    @Test
    @DisplayName("A company that edited its reimbursement approval keeps what it set")
    void editedStays() throws SQLException {
        try (Connection conn = connection()) {
            assertThat(assignee(conn, EDITED)).isEqualTo("hr");
        }
    }

    private static String assignee(Connection conn, UUID tenant) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT steps -> 0 ->> 'assignee'"
                + " FROM core.approval_definition WHERE tenant_id = ? AND flow_type = 'REIMBURSEMENT'")) {
            ps.setObject(1, tenant);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                String value = rs.getString(1);
                assertThat(rs.next())
                        .as("one reimbursement definition per company")
                        .isFalse();
                return value;
            }
        }
    }

    private static UUID stepRole(Connection conn, UUID step) throws SQLException {
        return uuid(conn, "SELECT assignee_role_id FROM core.approval_step WHERE id = '" + step + "'");
    }

    private static UUID stepEmployee(Connection conn, UUID step) throws SQLException {
        return uuid(conn, "SELECT assignee_employee_id FROM core.approval_step WHERE id = '" + step + "'");
    }

    private static UUID roleId(Connection conn, UUID tenant, String code) throws SQLException {
        return uuid(conn, "SELECT id FROM core.role WHERE tenant_id = '" + tenant + "' AND code = '" + code + "'");
    }

    private static UUID insertInstance(Connection conn, UUID tenant, UUID claimant, String status) throws SQLException {
        return uuid(
                conn,
                "INSERT INTO core.approval_instance (tenant_id, flow_type, definition_id, subject_table, subject_id,"
                        + " subject_employee_id, status)"
                        + " SELECT d.tenant_id, 'REIMBURSEMENT', d.id, 'reimbursement_claim', gen_random_uuid(), '"
                        + claimant + "', '" + status + "' FROM core.approval_definition d"
                        + " WHERE d.tenant_id = '" + tenant + "' AND d.flow_type = 'REIMBURSEMENT' RETURNING id");
    }

    private static UUID insertStep(Connection conn, UUID tenant, UUID instance, UUID role, UUID employee)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO core.approval_step (tenant_id, instance_id, step_index, approver_kind,"
                        + " assignee_role_id, assignee_employee_id) VALUES (?, ?, 0, 'ROLE', ?, ?) RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setObject(2, instance);
            ps.setObject(3, role);
            ps.setObject(4, employee);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static UUID insertEmployee(Connection conn, UUID tenant) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO core.employee (id, tenant_id, employee_number, first_name, work_email,"
                        + " date_of_joining, status) VALUES (?, ?, ?, 'Test', ?, DATE '2026-04-01', 'ACTIVE')")) {
            ps.setObject(1, id);
            ps.setObject(2, tenant);
            ps.setString(3, "EMP-" + id.toString().substring(0, 8));
            ps.setString(4, "emp-" + id.toString().substring(0, 8) + "@test.com");
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID insertUser(Connection conn, UUID tenant, String status) throws SQLException {
        try (PreparedStatement ps =
                conn.prepareStatement("INSERT INTO core.user_account (tenant_id, keycloak_user_id, email, status)"
                        + " VALUES (?, ?, ?, ?) RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setObject(2, UUID.randomUUID());
            ps.setString(3, "finance-" + tenant.toString().substring(0, 8) + "@test.com");
            ps.setString(4, status);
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

    private static void insertTenant(Connection conn, UUID tenantId, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO core.tenant (tenant_id, name) VALUES (?, ?)")) {
            ps.setObject(1, tenantId);
            ps.setString(2, name);
            ps.executeUpdate();
        }
    }

    private static void update(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            assertThat(ps.executeUpdate()).isEqualTo(1);
        }
    }

    private static UUID uuid(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            assertThat(rs.next()).isTrue();
            return rs.getObject(1, UUID.class);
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
