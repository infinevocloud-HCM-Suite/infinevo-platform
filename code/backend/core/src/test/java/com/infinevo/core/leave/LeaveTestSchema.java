package com.infinevo.core.leave;

import com.infinevo.shared.test.PostgresTestContainerInitializer;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/**
 * Schema management and raw JDBC helpers for leave integration tests (W-16.1).
 */
public final class LeaveTestSchema {

    public static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    public static final UUID TENANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private LeaveTestSchema() {}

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

    public static void apply() throws Exception {
        try (Connection conn = migrationConnection()) {
            if (!tableExists(conn, "tenant")) {
                executeResource(conn, "db/migration/core/V001__tenant.sql");
            }
            if (!columnExists(conn, "tenant", "country_code")) {
                executeResource(conn, "db/migration/core/V033__tenant_locale_columns.sql");
            }
            if (!tableExists(conn, "audit_log")) {
                executeResource(conn, "db/migration/core/V008__audit_log.sql");
            }
            if (!tableExists(conn, "employee")) {
                executeResource(conn, "db/migration/core/V010__employee.sql");
                executeResource(
                        conn,
                        "db/migration/core/V173__employee_termination_reason.sql"); // BUG-D4-20 columns the Employee
                // entity maps
            }
            if (!tableExists(conn, "department")) {
                executeResource(conn, "db/migration/core/V011__department.sql");
            }
            if (!tableExists(conn, "designation")) {
                executeResource(conn, "db/migration/core/V012__designation.sql");
            }
            if (!tableExists(conn, "work_location")) {
                executeResource(conn, "db/migration/core/V013__work_location.sql");
            }
            if (!tableExists(conn, "user_account")) {
                executeResource(conn, "db/migration/core/V009__user_account.sql");
            }
            if (!columnExists(conn, "employee", "department_id")) {
                executeResource(conn, "db/migration/core/V014__employee_org_columns.sql");
            }
            if (!columnExists(conn, "employee", "user_account_id")) {
                executeResource(conn, "db/migration/core/V026__employee_user_account.sql");
            }
            if (!tableExists(conn, "reference", "action")) {
                executeResource(conn, "db/migration/reference/V020__action.sql");
            }
            if (!tableExists(conn, "role")) {
                executeResource(conn, "db/migration/core/V021__role.sql");
            }
            if (!tableExists(conn, "role_action")) {
                executeResource(conn, "db/migration/core/V022__role_action.sql");
            }
            if (!actionExists(conn, "core.document.read_own")) {
                executeResource(conn, "db/migration/core/V025__catalogue_correction.sql");
            }
            if (!tableExists(conn, "document")) {
                executeResource(conn, "db/migration/core/V037__document.sql");
                executeResource(conn, "db/migration/core/V166__document_label.sql");
            }
            if (!tableExists(conn, "approval_definition")) {
                executeResource(conn, "db/migration/core/V089__approval_definition.sql");
            }
            if (!tableExists(conn, "approval_instance")) {
                executeResource(conn, "db/migration/core/V090__approval_instance.sql");
            }
            if (!tableExists(conn, "approval_step")) {
                executeResource(conn, "db/migration/core/V091__approval_step.sql");
            }
            if (!tableExists(conn, "approval_delegation")) {
                executeResource(conn, "db/migration/core/V092__approval_delegation.sql");
            }
            if (!columnExists(conn, "approval_step", "escalation_warning_sent_at")) {
                executeResource(conn, "db/migration/core/V309__approval_escalation_warning_and_email_tokens.sql");
            }
            if (!columnExists(conn, "approval_step", "assignee_role_id")) {
                executeResource(conn, "db/migration/core/V315__approval_step_role_queue.sql");
            }
            if (!tableExists(conn, "leave_type")) {
                executeResource(conn, "db/migration/core/V126__leave_type.sql");
            }
            if (!columnExists(conn, "leave_type", "is_encashable")) {
                executeResource(conn, "db/migration/core/V281__leave_type_encashable.sql"); // W-90.1
            }
            if (!tableExists(conn, "leave_policy")) {
                executeResource(conn, "db/migration/core/V127__leave_policy.sql");
            }
            if (!columnExists(conn, "leave_policy", "document_required_after_days")) {
                executeResource(conn, "db/migration/core/V312__leave_policy_document_threshold.sql"); // D-166
            }
            if (!columnExists(conn, "leave_policy", "min_days_worked_for_accrual")) {
                executeResource(conn, "db/migration/core/V319__leave_policy_worked_days_accrual.sql"); // W-130
            }
            if (!tableExists(conn, "leave_policy_eligibility")) {
                executeResource(conn, "db/migration/core/V128__leave_policy_eligibility.sql");
                executeResource(conn, "db/migration/core/V187__leave_policy_eligibility_employee.sql"); // W-79.1
            }
            if (!tableExists(conn, "leave_allocation")) {
                executeResource(conn, "db/migration/core/V129__leave_allocation.sql");
            }
            if (!tableExists(conn, "leave_request")) {
                executeResource(conn, "db/migration/core/V130__leave_request.sql");
            }
            if (!tableExists(conn, "leave_request_document")) {
                executeResource(conn, "db/migration/core/V131__leave_request_document.sql");
            }
            if (!tableExists(conn, "pay_input")) {
                executeResource(conn, "db/migration/core/V031__pay_input.sql");
            }
            if (!tableExists(conn, "pay_input_period_lock")) {
                executeResource(conn, "db/migration/core/V032__pay_input_period_lock.sql");
            }
            if (!columnExists(conn, "pay_input_period_lock", "run_ref")) {
                executeResource(conn, "db/migration/core/V060__pay_input_run_ref.sql");
            }
            if (!columnExists(conn, "pay_input", "note")) {
                executeResource(conn, "db/migration/core/V191__pay_input_note.sql");
            }
            if (!columnExists(conn, "pay_input_period_lock", "stage")) {
                executeResource(conn, "db/migration/core/V220__pay_input_lock_stage.sql"); // D-144
            }
            if (!tableExists(conn, "leave_consumption")) {
                executeResource(conn, "db/migration/core/V132__leave_consumption.sql");
            }
            if (!columnExists(conn, "leave_consumption", "source_ref")) {
                executeResource(conn, "db/migration/core/V286__leave_consumption_source_ref.sql"); // W-90
            }
            if (!tableExists(conn, "leave_monthly_lop")) {
                executeResource(conn, "db/migration/core/V133__leave_monthly_lop.sql");
            }
            if (!tableExists(conn, "leave_import_log")) {
                executeResource(conn, "db/migration/core/V134__leave_import_log.sql");
            }
        }
    }

    public static void seedTenants() throws SQLException {
        try (Connection conn = migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.tenant (tenant_id, name, leave_year_start_month) VALUES (?, ?, 1) "
                                + "ON CONFLICT (tenant_id) DO UPDATE SET leave_year_start_month = 1")) {
            ps.setObject(1, TENANT_A);
            ps.setString(2, "Acme Manufacturing");
            ps.executeUpdate();
            ps.setObject(1, TENANT_B);
            ps.setString(2, "Globex Corporation");
            ps.executeUpdate();
        }
    }

    public static UUID insertEmployee(UUID tenantId, String employeeNumber, String firstName, String email)
            throws SQLException {
        UUID empId = UUID.randomUUID();
        try (Connection conn = migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.employee (id, tenant_id, employee_number, first_name, date_of_joining, status, work_email) "
                                + "VALUES (?, ?, ?, ?, '2024-01-01', 'ACTIVE', ?)")) {
            ps.setObject(1, empId);
            ps.setObject(2, tenantId);
            ps.setString(3, employeeNumber);
            ps.setString(4, firstName);
            ps.setString(5, email);
            ps.executeUpdate();
        }
        return empId;
    }

    public static UUID insertDocumentRow(UUID tenantId, UUID documentId) throws SQLException {
        try (Connection conn = migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        INSERT INTO core.document (id, tenant_id, employee_id, kind, file_name, content_type,
                                                   size_bytes, blob_container, blob_path, checksum_sha256)
                        VALUES (?, ?, NULL, 'EXPORT', 'file.csv', 'text/csv', 100, 'documents', ?, '0000000000000000000000000000000000000000000000000000000000000000')
                        ON CONFLICT (id) DO NOTHING
                        """)) {
            ps.setObject(1, documentId);
            ps.setObject(2, tenantId);
            ps.setString(3, "test/path/" + documentId);
            ps.executeUpdate();
        }
        return documentId;
    }

    public static void clearAll() throws SQLException {
        try (Connection conn = migrationConnection();
                Statement stmt = conn.createStatement()) {
            if (tableExists(conn, "leave_monthly_lop")) {
                stmt.execute("DELETE FROM core.leave_monthly_lop");
            }
            if (tableExists(conn, "leave_consumption")) {
                stmt.execute("DELETE FROM core.leave_consumption");
            }
            if (tableExists(conn, "pay_input_period_lock")) {
                stmt.execute("DELETE FROM core.pay_input_period_lock");
            }
            if (tableExists(conn, "pay_input")) {
                stmt.execute("DELETE FROM core.pay_input");
            }
            if (tableExists(conn, "leave_request_document")) {
                stmt.execute("DELETE FROM core.leave_request_document");
            }
            if (tableExists(conn, "leave_request")) {
                stmt.execute("DELETE FROM core.leave_request");
            }
            if (tableExists(conn, "approval_email_action_token")) {
                stmt.execute("DELETE FROM core.approval_email_action_token");
            }
            if (tableExists(conn, "approval_step")) {
                stmt.execute("DELETE FROM core.approval_step");
            }
            if (tableExists(conn, "approval_instance")) {
                stmt.execute("DELETE FROM core.approval_instance");
            }
            if (tableExists(conn, "approval_delegation")) {
                stmt.execute("DELETE FROM core.approval_delegation");
            }
            if (tableExists(conn, "approval_definition")) {
                stmt.execute("DELETE FROM core.approval_definition");
            }
            if (tableExists(conn, "leave_allocation")) {
                stmt.execute("DELETE FROM core.leave_allocation");
            }
            if (tableExists(conn, "leave_policy_eligibility")) {
                stmt.execute("DELETE FROM core.leave_policy_eligibility");
            }
            if (tableExists(conn, "leave_policy")) {
                stmt.execute("DELETE FROM core.leave_policy");
            }
            if (tableExists(conn, "leave_type")) {
                stmt.execute("DELETE FROM core.leave_type");
            }
            if (tableExists(conn, "leave_import_log")) {
                stmt.execute("DELETE FROM core.leave_import_log");
            }
            if (tableExists(conn, "document")) {
                stmt.execute("DELETE FROM core.document");
            }
            if (tableExists(conn, "wfh_consumption")) {
                stmt.execute("DELETE FROM core.wfh_consumption");
            }
            if (tableExists(conn, "wfh_request")) {
                stmt.execute("DELETE FROM core.wfh_request");
            }
            if (tableExists(conn, "wfh_allocation")) {
                stmt.execute("DELETE FROM core.wfh_allocation");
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
            if (tableExists(conn, "employee_invitation")) {
                stmt.execute("DELETE FROM core.employee_invitation");
            }
            // W-125.1: every employee created through the service has an Employment row.
            if (tableExists(conn, "employee_employment")) {
                stmt.execute("DELETE FROM core.employee_employment");
            }
            if (tableExists(conn, "employee")) {
                stmt.execute("DELETE FROM core.employee");
            }
            if (tableExists(conn, "audit_log")) {
                stmt.execute("DELETE FROM core.audit_log");
            }
        }
    }

    public static int visibleLeaveAllocationCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_allocation")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static int visibleLeaveTypeCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_type")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static int visibleLeavePolicyCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_policy")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static int visibleLeaveRequestCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_request")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static int visibleLeaveRequestDocumentCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_request_document")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static int visibleLeaveConsumptionCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_consumption")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static int visibleLeaveMonthlyLopCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_monthly_lop")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static int visibleLeaveImportLogCount(UUID tenantId) throws SQLException {
        try (Connection conn = appConnection()) {
            conn.setAutoCommit(false);
            try {
                bindTenant(conn, tenantId);
                try (Statement stmt = conn.createStatement();
                        ResultSet rs = stmt.executeQuery("SELECT count(*) FROM core.leave_import_log")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        }
    }

    public static void bindTenant(Connection conn, UUID tenantId) throws SQLException {
        try (PreparedStatement bind = conn.prepareStatement("SELECT set_config('app.current_tenant_id', ?, true)")) {
            bind.setString(1, tenantId.toString());
            bind.execute();
        }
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

    private static boolean tableExists(Connection conn, String table) throws SQLException {
        return tableExists(conn, "core", table);
    }

    private static boolean columnExists(Connection conn, String table, String column) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM information_schema.columns WHERE table_schema = 'core' AND table_name = ? AND column_name = ?")) {
            ps.setString(1, table);
            ps.setString(2, column);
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

    private static void executeResource(Connection conn, String resourcePath) throws Exception {
        try (InputStream is = LeaveTestSchema.class.getClassLoader().getResourceAsStream(resourcePath)) {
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
