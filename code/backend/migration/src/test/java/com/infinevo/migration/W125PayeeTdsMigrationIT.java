package com.infinevo.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.shared.test.EnabledIfDockerAvailable;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

/**
 * W-125.5, .6, .7 and .10 - the four consultant and contractor TDS migrations: {@code reference/V305} and
 * {@code payroll/V305.1} (payment kinds, company rates, history), {@code payroll/V306} (payees, certificates),
 * {@code payroll/V307} (bills, lines, deduction ledger) and {@code payroll/V308} (Form 140 on challans and
 * returns, challan allocation to the ledger).
 *
 * <p>Migrates to {@code V304}, seeds a company with a salary challan and a filed return, applies the rest, and
 * reads what the scripts left - the {@code EmploymentTypeMigrationIT} pattern. A company inserted afterwards
 * proves the grant triggers.
 */
@EnabledIfDockerAvailable
class W125PayeeTdsMigrationIT {

    private static final String DATABASE = "infinevo_w125_payee_tds";
    private static final UUID PLATFORM_TENANT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    private static final String TDS_RATE_MANAGE = "payroll.tds_rate.manage";
    private static final String PAYEE_READ = "payroll.payee.read";
    private static final String PAYEE_MANAGE = "payroll.payee.manage";
    private static final String BILL_MANAGE = "payroll.payee_bill.manage";
    private static final String BILL_APPROVE = "payroll.payee_bill.approve";

    private static final List<String> EVERY_ROLE_ACTION = List.of(TDS_RATE_MANAGE, PAYEE_READ, PAYEE_MANAGE);
    private static final List<String> BILL_ACTIONS = List.of(BILL_MANAGE, BILL_APPROVE);

    private static final UUID TENANT_BEFORE = UUID.randomUUID();
    private static UUID challanBefore;
    private static UUID tenantAfter;
    private static String jdbcUrl;

    @BeforeAll
    static void migrateSeedAndApply() throws SQLException {
        jdbcUrl = PostgresTestContainerInitializer.provisionAdditionalDatabase(DATABASE);
        launch("--spring.flyway.target=304");

        try (Connection conn = migrationUser()) {
            tenant(conn, TENANT_BEFORE, "Before V305");
            challanBefore = challan(conn, TENANT_BEFORE, "0000001");
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.tds_return"
                    + " (tenant_id, financial_year, quarter, token_number, filed_on)"
                    + " VALUES (?, '2026-2027', 'Q1', '123456789012345', DATE '2026-07-31')")) {
                ps.setObject(1, TENANT_BEFORE);
                ps.executeUpdate();
            }
        }

        launch();

        tenantAfter = UUID.randomUUID();
        try (Connection conn = migrationUser()) {
            tenant(conn, tenantAfter, "After V308");
        }
    }

    // ── the scripts applied

    @Test
    @DisplayName("V305, V305.1, V306, V307 and V308 are recorded as applied and successful")
    void scriptsApplied() throws SQLException {
        try (Connection conn = migrationUser();
                ResultSet rs = conn.createStatement()
                        .executeQuery("SELECT version FROM migration.flyway_schema_history"
                                + " WHERE version IN ('305', '305.1', '306', '307', '308') AND success"
                                + " ORDER BY installed_rank")) {
            List<String> versions = new ArrayList<>();
            while (rs.next()) {
                versions.add(rs.getString(1));
            }
            assertThat(versions).containsExactly("305", "305.1", "306", "307", "308");
        }
    }

    // ── W-125.5: the five kinds and their suggestions

    @Test
    @DisplayName("Five payment kinds are seeded, each with one rule from 2026-04-01")
    void fiveKindsSeeded() throws SQLException {
        try (Connection conn = migrationUser();
                ResultSet rs = conn.createStatement()
                        .executeQuery("SELECT k.code, r.effective_from, r.threshold_rule"
                                + " FROM reference.tds_payment_kind k"
                                + " JOIN reference.tds_payment_kind_rule r ON r.kind_code = k.code"
                                + " ORDER BY k.sort_order")) {
            List<String> rows = new ArrayList<>();
            while (rs.next()) {
                assertThat(rs.getDate(2).toLocalDate()).hasToString("2026-04-01");
                rows.add(rs.getString(1) + ":" + rs.getString(3));
            }
            assertThat(rows)
                    .containsExactly(
                            "PROFESSIONAL_FEES:ANNUAL",
                            "TECHNICAL_FEES:ANNUAL",
                            "CONTRACTOR_INDIVIDUAL:SINGLE_OR_ANNUAL",
                            "CONTRACTOR_OTHER:SINGLE_OR_ANNUAL",
                            "DIRECTOR_FEES:NONE");
        }
    }

    @Test
    @DisplayName("Professional and technical: yearly threshold 50,000; rates 10% and 2%; no PAN 20%")
    void professionalAndTechnicalThresholds() throws SQLException {
        assertRule("PROFESSIONAL_FEES", "10.00", null, "50000.0000", "20.00");
        assertRule("TECHNICAL_FEES", "2.00", null, "50000.0000", "20.00");
        assertRule("CONTRACTOR_INDIVIDUAL", "1.00", "30000.0000", "100000.0000", "20.00");
        assertRule("CONTRACTOR_OTHER", "2.00", "30000.0000", "100000.0000", "20.00");
        assertRule("DIRECTOR_FEES", "10.00", null, null, "20.00");
    }

    // ── the four actions and who holds them

    @Test
    @DisplayName("The five new actions are in the catalogue under payroll")
    void actionsInCatalogue() throws SQLException {
        try (Connection conn = migrationUser();
                ResultSet rs = conn.createStatement()
                        .executeQuery("SELECT count(*) FROM reference.action WHERE module = 'payroll' AND code IN ('"
                                + TDS_RATE_MANAGE + "', '" + PAYEE_READ + "', '" + PAYEE_MANAGE + "', '"
                                + BILL_MANAGE + "', '" + BILL_APPROVE + "')")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(5);
        }
    }

    @Test
    @DisplayName(
            "Existing and new companies: hr, payroll-officer and platform-admin hold rates and payees; hr no bills")
    void grantsInExistingAndNewTenant() throws SQLException {
        try (Connection conn = migrationUser()) {
            for (UUID tenant : List.of(TENANT_BEFORE, tenantAfter)) {
                for (String role : List.of("platform-admin", "payroll-officer", "hr")) {
                    for (String action : EVERY_ROLE_ACTION) {
                        assertThat(holds(conn, tenant, role, action))
                                .as("%s holds %s in %s", role, action, tenant)
                                .isTrue();
                    }
                }
                for (String role : List.of("platform-admin", "payroll-officer")) {
                    for (String action : BILL_ACTIONS) {
                        assertThat(holds(conn, tenant, role, action))
                                .as("%s holds %s in %s", role, action, tenant)
                                .isTrue();
                    }
                }
                for (String action : BILL_ACTIONS) {
                    assertThat(holds(conn, tenant, "hr", action))
                            .as("hr must not hold %s (founder, 2026-12-05)", action)
                            .isFalse();
                    assertThat(holds(conn, tenant, "employee", action)).isFalse();
                }
                assertThat(holds(conn, tenant, "employee", PAYEE_READ)).isFalse();
                // W-128.3 (V318): the five are money actions, and the tenant admin holds none.
                for (String action : EVERY_ROLE_ACTION) {
                    assertThat(holds(conn, tenant, "tenant-admin", action))
                            .as("tenant-admin must not hold %s in %s", action, tenant)
                            .isFalse();
                }
                for (String action : BILL_ACTIONS) {
                    assertThat(holds(conn, tenant, "tenant-admin", action))
                            .as("tenant-admin must not hold %s in %s", action, tenant)
                            .isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("The platform tenant gets none of the five")
    void platformTenantSkipped() throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM core.role_action"
                        + " WHERE tenant_id = ? AND action_code IN (?, ?, ?, ?, ?)")) {
            ps.setObject(1, PLATFORM_TENANT);
            ps.setString(2, TDS_RATE_MANAGE);
            ps.setString(3, PAYEE_READ);
            ps.setString(4, PAYEE_MANAGE);
            ps.setString(5, BILL_MANAGE);
            ps.setString(6, BILL_APPROVE);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    // ── row-level security on the new tables

    @Test
    @DisplayName("Company A cannot read company B's payees or rate settings")
    void rlsIsolatesTenants() throws SQLException {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        try (Connection conn = migrationUser()) {
            tenant(conn, tenantA, "RLS A");
            tenant(conn, tenantB, "RLS B");
            payee(conn, tenantA, "Alpha Caterers");
            payee(conn, tenantB, "Beta Transport");
            rateSetting(conn, tenantB);
        }
        try (Connection conn = appUser()) {
            conn.setAutoCommit(false);
            bindTenant(conn, tenantA);
            assertThat(strings(conn, "SELECT legal_name FROM payroll.payee")).containsExactly("Alpha Caterers");
            assertThat(strings(conn, "SELECT kind_code FROM payroll.tds_payee_rate_setting"))
                    .isEmpty();
            conn.rollback();

            bindTenant(conn, tenantB);
            assertThat(strings(conn, "SELECT legal_name FROM payroll.payee")).containsExactly("Beta Transport");
            assertThat(strings(conn, "SELECT kind_code FROM payroll.tds_payee_rate_setting"))
                    .containsExactly("PROFESSIONAL_FEES");
            conn.rollback();
        }
    }

    @Test
    @DisplayName("app_user may not change a rate history row nor delete a ledger row")
    void historyAndLedgerAreAppendOnly() throws SQLException {
        try (Connection conn = appUser()) {
            assertThatThrownBy(() -> conn.createStatement()
                            .executeUpdate("UPDATE payroll.tds_payee_rate_history SET reason = 'x'"))
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(INSUFFICIENT_PRIVILEGE);
            assertThatThrownBy(() -> conn.createStatement().executeUpdate("DELETE FROM payroll.payee_tds_deduction"))
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(INSUFFICIENT_PRIVILEGE);
        }
    }

    @Test
    @DisplayName("A linked payee may not hold its own PAN: it lives on the employee record")
    void linkedPayeeWithPanRefused() throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.payee"
                        + " (tenant_id, payee_type, employee_id, pan, default_kind_code)"
                        + " VALUES (?, 'LINKED', NULL, 'ABCPA1234B', 'PROFESSIONAL_FEES')")) {
            ps.setObject(1, TENANT_BEFORE);
            assertThatThrownBy(ps::executeUpdate)
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(CHECK_VIOLATION);
        }
    }

    @Test
    @DisplayName("A timesheet bill needs its period, quantity, unit and rate")
    void timesheetBillShape() throws SQLException {
        try (Connection conn = migrationUser()) {
            UUID payee = payee(conn, TENANT_BEFORE, "Timesheet Consultant");
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.payee_bill"
                    + " (tenant_id, payee_id, kind_code, source, credit_date, financial_year, taxable_amount)"
                    + " VALUES (?, ?, 'PROFESSIONAL_FEES', 'TIMESHEET', DATE '2026-05-01', '2026-2027', 1000)")) {
                ps.setObject(1, TENANT_BEFORE);
                ps.setObject(2, payee);
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(PSQLException.class)
                        .extracting(e -> ((PSQLException) e).getSQLState())
                        .isEqualTo(CHECK_VIOLATION);
            }
        }
    }

    // ── W-125.10: Form 140 on challans and returns

    @Test
    @DisplayName("A challan and a return recorded before V308 read as Form 138")
    void existingRowsAreForm138() throws SQLException {
        try (Connection conn = migrationUser()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT form FROM payroll.tds_challan WHERE id = ?")) {
                ps.setObject(1, challanBefore);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("138");
                }
            }
            try (PreparedStatement ps =
                    // The row seeded before V308, by its token: oneReturnPerFormAndQuarter adds a 140 row too.
                    conn.prepareStatement("SELECT form FROM payroll.tds_return"
                            + " WHERE tenant_id = ? AND token_number = '123456789012345'")) {
                ps.setObject(1, TENANT_BEFORE);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("138");
                    assertThat(rs.next()).isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("One quarter may be filed once per form: 138 and 140 side by side, a second 140 refused")
    void oneReturnPerFormAndQuarter() throws SQLException {
        try (Connection conn = migrationUser()) {
            fileReturn(conn, TENANT_BEFORE, "140", "2026-2027", "Q1");
            assertThatThrownBy(() -> fileReturn(conn, TENANT_BEFORE, "140", "2026-2027", "Q1"))
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(UNIQUE_VIOLATION);
            assertThatThrownBy(() -> fileReturn(conn, TENANT_BEFORE, "138", "2026-2027", "Q1"))
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(UNIQUE_VIOLATION);
            assertThatThrownBy(() -> fileReturn(conn, TENANT_BEFORE, "26Q", "2026-2027", "Q2"))
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(CHECK_VIOLATION);
        }
    }

    @Test
    @DisplayName("The old one-per-quarter index is gone and the per-form one exists")
    void returnIndexReplaced() throws SQLException {
        try (Connection conn = migrationUser()) {
            assertThat(
                            strings(
                                    conn,
                                    "SELECT indexname FROM pg_indexes WHERE schemaname = 'payroll' AND tablename = 'tds_return'"))
                    .contains("uk_tds_return_form_quarter")
                    .doesNotContain("uk_tds_return_quarter");
        }
    }

    @Test
    @DisplayName("A Form 140 challan can be allocated to a ledger row; the same pair twice is refused")
    void challanAllocatedToDeduction() throws SQLException {
        try (Connection conn = migrationUser()) {
            UUID payee = payee(conn, TENANT_BEFORE, "Allocation Firm");
            UUID bill = bill(conn, TENANT_BEFORE, payee);
            UUID deduction = deduction(conn, TENANT_BEFORE, bill, payee);
            UUID challan = challan(conn, TENANT_BEFORE, "0000140");
            try (PreparedStatement ps =
                    conn.prepareStatement("UPDATE payroll.tds_challan SET form = '140' WHERE id = ?")) {
                ps.setObject(1, challan);
                ps.executeUpdate();
            }
            allocate(conn, TENANT_BEFORE, challan, deduction);
            assertThatThrownBy(() -> allocate(conn, TENANT_BEFORE, challan, deduction))
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(UNIQUE_VIOLATION);
        }
    }

    // ── helpers

    private static void assertRule(String kind, String rate, String single, String annual, String noPan)
            throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement("SELECT suggested_rate, single_bill_threshold,"
                        + " annual_threshold, no_pan_rate FROM reference.tds_payment_kind_rule WHERE kind_code = ?")) {
            ps.setString(1, kind);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as("rule for %s", kind).isTrue();
                assertThat(rs.getBigDecimal(1)).isEqualByComparingTo(new BigDecimal(rate));
                assertDecimal(rs.getBigDecimal(2), single);
                assertDecimal(rs.getBigDecimal(3), annual);
                assertThat(rs.getBigDecimal(4)).isEqualByComparingTo(new BigDecimal(noPan));
                assertThat(rs.next()).isFalse();
            }
        }
    }

    private static void assertDecimal(BigDecimal actual, String expected) {
        if (expected == null) {
            assertThat(actual).isNull();
        } else {
            assertThat(actual).isEqualByComparingTo(new BigDecimal(expected));
        }
    }

    private static boolean holds(Connection conn, UUID tenant, String roleCode, String action) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM core.role_action ra"
                + " JOIN core.role r ON r.id = ra.role_id"
                + " WHERE ra.tenant_id = ? AND r.tenant_id = ? AND r.code = ? AND ra.action_code = ?")) {
            ps.setObject(1, tenant);
            ps.setObject(2, tenant);
            ps.setString(3, roleCode);
            ps.setString(4, action);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static void tenant(Connection conn, UUID tenant, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO core.tenant (tenant_id, name) VALUES (?, ?)")) {
            ps.setObject(1, tenant);
            ps.setString(2, name + " " + tenant);
            ps.executeUpdate();
        }
    }

    private static UUID challan(Connection conn, UUID tenant, String bsr) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.tds_challan"
                + " (tenant_id, financial_year, quarter, bsr_code, challan_serial_no, tender_date, tax_amount,"
                + " total_amount) VALUES (?, '2026-2027', 'Q1', ?, '1', DATE '2026-05-07', 100.00, 100.00)"
                + " RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setString(2, bsr);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static void fileReturn(Connection conn, UUID tenant, String form, String fy, String quarter)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.tds_return"
                + " (tenant_id, form, financial_year, quarter, token_number, filed_on)"
                + " VALUES (?, ?, ?, ?, '543210987654321', DATE '2026-07-31')")) {
            ps.setObject(1, tenant);
            ps.setString(2, form);
            ps.setString(3, fy);
            ps.setString(4, quarter);
            ps.executeUpdate();
        }
    }

    private static UUID payee(Connection conn, UUID tenant, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.payee"
                + " (tenant_id, payee_type, legal_name, constitution, pan, default_kind_code)"
                + " VALUES (?, 'OUTSIDE', ?, 'FIRM', 'AAAFA1234B', 'CONTRACTOR_OTHER') RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static void rateSetting(Connection conn, UUID tenant) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.tds_payee_rate_setting"
                + " (tenant_id, kind_code, rate_percent, annual_threshold, no_pan_rate_percent)"
                + " VALUES (?, 'PROFESSIONAL_FEES', 5.00, 50000, 20.00)")) {
            ps.setObject(1, tenant);
            ps.executeUpdate();
        }
    }

    private static UUID bill(Connection conn, UUID tenant, UUID payee) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.payee_bill"
                + " (tenant_id, payee_id, kind_code, credit_date, financial_year, taxable_amount, tds_base,"
                + " tds_amount, tds_applied, net_payable, status)"
                + " VALUES (?, ?, 'CONTRACTOR_OTHER', DATE '2026-05-01', '2026-2027', 35000, 35000, 700, true,"
                + " 34300, 'APPROVED') RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setObject(2, payee);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static UUID deduction(Connection conn, UUID tenant, UUID bill, UUID payee) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.payee_tds_deduction"
                + " (tenant_id, bill_id, taxed_bill_id, payee_id, kind_code, financial_year, quarter,"
                + " deduction_date, amount, rate_percent, tds_amount, rate_reason, pan_snapshot)"
                + " VALUES (?, ?, ?, ?, 'CONTRACTOR_OTHER', '2026-2027', 'Q1', DATE '2026-05-01', 35000, 2.00, 700,"
                + " 'COMPANY', 'AAAFA1234B') RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setObject(2, bill);
            ps.setObject(3, bill);
            ps.setObject(4, payee);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static void allocate(Connection conn, UUID tenant, UUID challan, UUID deduction) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.tds_challan_payee_allocation"
                + " (tenant_id, challan_id, deduction_id, allocated_tax) VALUES (?, ?, ?, 100.00)")) {
            ps.setObject(1, tenant);
            ps.setObject(2, challan);
            ps.setObject(3, deduction);
            ps.executeUpdate();
        }
    }

    private static void bindTenant(Connection conn, UUID tenant) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT set_config('app.current_tenant_id', ?, true)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }

    private static List<String> strings(Connection conn, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (ResultSet rs = conn.createStatement().executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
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

    private static Connection migrationUser() throws SQLException {
        return DriverManager.getConnection(
                jdbcUrl,
                PostgresTestContainerInitializer.MIGRATION_USER,
                PostgresTestContainerInitializer.MIGRATION_USER_PASSWORD);
    }

    private static Connection appUser() throws SQLException {
        return DriverManager.getConnection(
                jdbcUrl, PostgresTestContainerInitializer.APP_USER, PostgresTestContainerInitializer.APP_USER_PASSWORD);
    }
}
