package com.infinevo.core.employee;

import com.infinevo.core.subscription.SubscriptionTestSchema;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Schema, seed data and owner-level reads shared by the employee integration tests (W-13.1).
 *
 * <p>The shipped migrations are applied as written — {@code V001__tenant.sql} and
 * {@code V010__employee.sql} — so the table under test is the migrated one and not a copy that has
 * drifted from it. Both are idempotent here because the Postgres container is shared by every
 * integration test in the module.
 *
 * <p>Two connections, and the difference is the whole point of these tests.
 * {@link #migrationConnection()} is the schema owner: it bypasses row-level security and is how a
 * row gets planted and inspected. {@link #appConnection()} is {@code app_user}, the role the
 * application actually connects as, which holds no {@code BYPASSRLS} — anything read through it has
 * passed the policy at {@code V010__employee.sql:55-62}.
 *
 * <p><strong>Public since W-13.2</strong>, and nothing else changed. {@code EmployeeDetailTestSchema}
 * sits in {@code com.infinevo.core.employee.detail} and needs the same two connections, the same two
 * tenants and the same seeded employee; a second copy of them would be two answers to "which tenant
 * is Acme". The three helpers it also needs — {@link #tableExists}, {@link #executeResource} and the
 * rest — are public for the same reason.
 */
public final class EmployeeTestSchema {

    /** Acme Manufacturing — {@code infra/docker/seed/01-tenants.sql}. */
    public static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");

    /** Globex Corporation — {@code infra/docker/seed/01-tenants.sql}. */
    public static final UUID TENANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private EmployeeTestSchema() {}

    public static Connection migrationConnection() throws SQLException {
        return DriverManager.getConnection(
                PostgresTestContainerInitializer.getJdbcUrl(),
                PostgresTestContainerInitializer.MIGRATION_USER,
                PostgresTestContainerInitializer.MIGRATION_USER_PASSWORD);
    }

    public static Connection appConnection() throws SQLException {
        return DriverManager.getConnection(
                PostgresTestContainerInitializer.getJdbcUrl(),
                PostgresTestContainerInitializer.APP_USER,
                PostgresTestContainerInitializer.APP_USER_PASSWORD);
    }

    /** Applies the shipped migrations this feature needs. Idempotent — other suites share the container. */
    public static void apply() throws Exception {
        try (Connection conn = migrationConnection()) {
            if (!tableExists(conn, "tenant")) {
                executeResource(conn, "db/migration/core/V001__tenant.sql");
            }
            if (!tableExists(conn, "user_tenant")) {
                executeResource(conn, "db/migration/core/V002__user_tenant.sql");
            }
            if (!tableExists(conn, "employee")) {
                executeResource(conn, "db/migration/core/V010__employee.sql");
                executeResource(
                        conn,
                        "db/migration/core/V173__employee_termination_reason.sql"); // BUG-D4-20 columns the Employee
                // entity maps
            }
            // W-14.1. Not optional here even though these tests say nothing about an org master:
            // Employee now maps department_id, designation_id and work_location_id, so every SELECT
            // it issues names those columns. Without V011-V014 this class fails on "column
            // department_id does not exist" whenever it happens to run before the org tests.
            if (!tableExists(conn, "department")) {
                executeResource(conn, "db/migration/core/V011__department.sql");
            }
            if (!tableExists(conn, "designation")) {
                executeResource(conn, "db/migration/core/V012__designation.sql");
            }
            if (!tableExists(conn, "work_location")) {
                executeResource(conn, "db/migration/core/V013__work_location.sql");
            }
            // V014 creates no table, so the guard is on the column it adds.
            if (!columnExists(conn, "employee", "department_id")) {
                executeResource(conn, "db/migration/core/V014__employee_org_columns.sql");
            }
            if (!tableExists(conn, "user_account")) {
                executeResource(conn, "db/migration/core/V009__user_account.sql");
            }
            if (!tableExists(conn, "employee_personal")) {
                executeResource(conn, "db/migration/core/V015__employee_personal.sql");
            }
            if (!tableExists(conn, "employee_contact")) {
                executeResource(conn, "db/migration/core/V016__employee_contact.sql");
            }
            if (!columnExists(conn, "employee", "user_account_id")) {
                executeResource(conn, "db/migration/core/V026__employee_user_account.sql");
            }
            // Each table on its own: another helper (ApprovalTestSchema) may have created core.role alone, and
            // V037 below needs core.role_action. Same pattern as LeaveTestSchema.
            if (!tableExists(conn, "reference", "action")) {
                executeResource(conn, "db/migration/reference/V020__action.sql");
            }
            if (!tableExists(conn, "role")) {
                executeResource(conn, "db/migration/core/V021__role.sql");
            }
            if (!tableExists(conn, "role_action")) {
                executeResource(conn, "db/migration/core/V022__role_action.sql");
            }
            if (!tableExists(conn, "user_role")) {
                executeResource(conn, "db/migration/core/V023__user_role.sql");
            }
            if (!actionExists(conn, "core.document.read_own")) {
                executeResource(conn, "db/migration/core/V025__catalogue_correction.sql");
            }
            if (!tableExists(conn, "reporting_line")) {
                executeResource(conn, "db/migration/core/V028__reporting_line.sql");
            }
            // W-102: a created employee gets onboarding tasks; a task may point at a document.
            if (!tableExists(conn, "document")) {
                executeResource(conn, "db/migration/core/V037__document.sql");
            }
            if (!tableExists(conn, "onboarding_task_template")) {
                executeResource(conn, "db/migration/core/V201__employee_onboarding_tasks.sql");
                executeResource(conn, "db/migration/core/V206__onboarding_role_check_and_grants.sql");
            }
        }
        SubscriptionTestSchema.apply();
        try (Connection conn = migrationConnection()) {
            applyEmploymentTypes(conn);
        }
    }

    /**
     * W-125.1: every employee created through {@code EmployeeServiceImpl} now gets an Employment row holding the
     * company's default type, so a context that creates one needs {@code core.employee_employment} (V018, V154) and
     * {@code core.employment_type} (V304). Each script is guarded on what it adds. V304 also puts a trigger on
     * {@code core.tenant}, so every tenant inserted afterwards gets its eight types, as in production.
     */
    public static void applyEmploymentTypes(Connection conn) throws Exception {
        if (!tableExists(conn, "employee_employment")) {
            executeResource(conn, "db/migration/core/V018__employee_employment.sql");
        }
        if (!columnExists(conn, "employee_employment", "employment_type")) {
            executeResource(conn, "db/migration/core/V154__employee_profile_columns.sql");
        }
        if (!tableExists(conn, "employment_type")) {
            executeResource(conn, "db/migration/core/V304__employment_type_master.sql");
        }
    }

    /** Seeds the two dev tenants. Idempotent. */
    public static void seedTenants() throws SQLException {
        try (Connection conn = migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.tenant (tenant_id, name) VALUES (?, ?) ON CONFLICT DO NOTHING")) {
            ps.setObject(1, TENANT_A);
            ps.setString(2, "Acme Manufacturing");
            ps.executeUpdate();
            ps.setObject(1, TENANT_B);
            ps.setString(2, "Globex Corporation");
            ps.executeUpdate();
        }
        try (Connection conn = migrationConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT core.seed_system_roles(?)")) {
                ps.setObject(1, TENANT_A);
                ps.execute();
                ps.setObject(1, TENANT_B);
                ps.execute();
            } catch (SQLException ex) {
                if (tableExists(conn, "role")) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO core.role (tenant_id, code, name, is_system) VALUES (?, ?, ?, true) ON CONFLICT DO NOTHING")) {
                        for (UUID tenantId : new UUID[] {TENANT_A, TENANT_B}) {
                            for (String role : new String[] {"employee", "hr", "manager", "tenant-admin"}) {
                                ps.setObject(1, tenantId);
                                ps.setString(2, role);
                                ps.setString(3, role);
                                ps.executeUpdate();
                            }
                        }
                    }
                }
            }
        }
    }

    /** Binds a user to a tenant in core.user_tenant. */
    public static void seedMembership(UUID userId, UUID tenantId) throws SQLException {
        try (Connection conn = migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        INSERT INTO core.user_tenant (tenant_id, user_id, created_by, updated_by)
                        VALUES (?, ?, 'test', 'test')
                        ON CONFLICT (user_id, tenant_id) DO NOTHING
                        """)) {
            ps.setObject(1, tenantId);
            ps.setObject(2, userId);
            ps.executeUpdate();
        }
    }

    /** Grants a role by code (e.g. "employee", "hr") to a user account. */
    public static void grantRole(UUID tenantId, UUID userAccountId, String roleCode) throws SQLException {
        try (Connection conn = migrationConnection()) {
            UUID roleId;
            try (PreparedStatement ps =
                    conn.prepareStatement("SELECT id FROM core.role WHERE tenant_id = ? AND code = ?")) {
                ps.setObject(1, tenantId);
                ps.setString(2, roleCode);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("no role " + roleCode + " in tenant " + tenantId);
                    }
                    roleId = rs.getObject(1, UUID.class);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO core.user_role (tenant_id, user_account_id, role_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")) {
                ps.setObject(1, tenantId);
                ps.setObject(2, userAccountId);
                ps.setObject(3, roleId);
                ps.executeUpdate();
            }
        }
    }

    /**
     * Inserts an employee directly, as the schema owner, so row-level security can be tested against
     * a row the application under test never created.
     *
     * @return the generated id
     */
    public static UUID seedEmployee(UUID tenantId, String employeeNumber, String firstName) throws SQLException {
        try (Connection conn = migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        INSERT INTO core.employee
                            (tenant_id, employee_number, first_name, date_of_joining, status, created_by, updated_by)
                        VALUES (?, ?, ?, ?, 'ACTIVE', 'test', 'test')
                        RETURNING id
                        """)) {
            ps.setObject(1, tenantId);
            ps.setString(2, employeeNumber);
            ps.setString(3, firstName);
            ps.setObject(4, LocalDate.of(2026, 4, 1));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    /** Removes every employee row, as the schema owner. For {@code @BeforeEach} and {@code @AfterAll}. */
    public static void clearEmployees() throws SQLException {
        try (Connection conn = migrationConnection();
                Statement stmt = conn.createStatement()) {
            if (tableExists(conn, "approval_delegation")) {
                stmt.execute("DELETE FROM core.approval_delegation");
            }
            if (tableExists(conn, "approval_step")) {
                stmt.execute("DELETE FROM core.approval_step");
            }
            if (tableExists(conn, "approval_instance")) {
                stmt.execute("DELETE FROM core.approval_instance");
            }
            if (tableExists(conn, "approval_definition")) {
                stmt.execute("DELETE FROM core.approval_definition");
            }
            if (tableExists(conn, "attendance")) {
                stmt.execute("DELETE FROM core.attendance");
            }
            if (tableExists(conn, "employee_contact")) {
                stmt.execute("DELETE FROM core.employee_contact");
            }
            if (tableExists(conn, "employee_personal")) {
                stmt.execute("DELETE FROM core.employee_personal");
            }
            if (tableExists(conn, "reporting_line")) {
                stmt.execute("DELETE FROM core.reporting_line");
            }
            if (tableExists(conn, "employee_onboarding_task")) {
                stmt.execute("DELETE FROM core.employee_onboarding_task");
            }
            // W-125.1: every employee created through the service has an Employment row.
            if (tableExists(conn, "employee_employment")) {
                stmt.execute("DELETE FROM core.employee_employment");
            }
            // employee_invitation (V118) references employee without ON DELETE CASCADE — must go first
            if (tableExists(conn, "employee_invitation")) {
                stmt.execute("DELETE FROM core.employee_invitation");
            }
            stmt.execute("DELETE FROM core.employee");
        }
    }

    /** Counts employee rows for one tenant, bypassing row-level security — the control for the assertions. */
    public static int countEmployees(UUID tenantId) throws SQLException {
        try (Connection conn = migrationConnection();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT count(*) FROM core.employee WHERE tenant_id = ?")) {
            ps.setObject(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    /** One column of one employee row, read as the schema owner. */
    public static Object readColumn(UUID id, String column) throws SQLException {
        try (Connection conn = migrationConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT " + column + " FROM core.employee WHERE id = ?")) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getObject(1) : null;
            }
        }
    }

    /**
     * Whether {@code app_user} can see one specific row with {@code tenantId} bound — the hard read
     * spec section 9 asks for.
     *
     * <p>It has to be this and not a call through the service: the service filters soft-deleted rows
     * in Java, so a service-level "not found" would look identical whether the policy works or not.
     */
    public static boolean visibleToAppUser(UUID tenantId, UUID employeeId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM core.employee WHERE id = ?")) {
                    ps.setObject(1, employeeId);
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next();
                    }
                }
            } finally {
                conn.rollback();
            }
        }
    }

    /** How many rows {@code app_user} can see at all with {@code tenantId} bound. */
    public static int visibleRowCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.employee")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    private static void bindTenant(Connection conn, UUID tenantId) throws SQLException {
        try (PreparedStatement bind = conn.prepareStatement("SELECT set_config('app.current_tenant_id', ?, true)")) {
            bind.setString(1, tenantId.toString());
            bind.execute();
        }
    }

    public static boolean tableExists(Connection conn, String table) throws SQLException {
        return tableExists(conn, "core", table);
    }

    private static boolean tableExists(Connection conn, String schema, String table) throws SQLException {
        try (PreparedStatement ps =
                conn.prepareStatement("SELECT 1 FROM pg_tables WHERE schemaname = ? AND tablename = ?")) {
            ps.setString(1, schema);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean actionExists(Connection conn, String code) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM reference.action WHERE code = ?")) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public static boolean columnExists(Connection conn, String table, String column) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                """
                SELECT 1 FROM information_schema.columns
                 WHERE table_schema = 'core' AND table_name = ? AND column_name = ?
                """)) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public static void executeResource(Connection conn, String resourcePath) throws Exception {
        try (InputStream is = EmployeeTestSchema.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (is == null) {
                throw new IllegalStateException("migration not on the test classpath: " + resourcePath);
            }
            String sql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(sql);
            }
        }
    }
}
