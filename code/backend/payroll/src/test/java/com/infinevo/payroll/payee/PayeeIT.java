package com.infinevo.payroll.payee;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static com.infinevo.payroll.PayrollTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.core.org.EmploymentNature;
import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * W-125.6 §7 — V306 against real Postgres as {@code app_user}: the grants, a linked payee reading the employee's PAN
 * and bank, RLS between two companies, a future {@code closed_on} and reopen, certificates through the database. The
 * audit row's redaction is {@code PayeeAuditIT}, which needs the audit listener this context does not register.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class PayeeIT extends AbstractIntegrationTest {

    private static final List<String> ACTIONS = List.of("payroll.payee.read", "payroll.payee.manage");
    private static final Set<String> ROLES = Set.of("hr", "payroll-officer", "tenant-admin", "platform-admin");
    private static final String ACCOUNT = "001234567890";

    @Autowired
    private PayeeService service;

    private final List<UUID> natures = new ArrayList<>();

    @BeforeAll
    static void initSchema() throws Exception {
        PayrollTestSchema.apply();
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            if (!PayrollTestSchema.tableExists(conn, "core", "employee_bank")) {
                PayrollTestSchema.executeResource(conn, "db/migration/core/V019__employee_bank.sql");
            }
            if (!PayrollTestSchema.columnExists(conn, "core", "employee_bank", "transfer_type")) {
                PayrollTestSchema.executeResource(
                        conn, "db/migration/core/V260__employee_bank_transfer_type_and_narration.sql");
            }
        }
        PayrollTestSchema.seedTenants();
    }

    @BeforeEach
    void setUp() throws Exception {
        TenantContext.clear();
        PayrollTestSchema.cleanTables();
    }

    @AfterEach
    void tearDown() throws Exception {
        TenantContext.clear();
        natures.forEach(PayrollTestApp.TEST_NATURES::remove);
        PayrollTestSchema.cleanTables();
    }

    private UUID person(UUID tenant, String number, EmploymentNature nature) throws SQLException {
        UUID id = PayrollTestSchema.insertEmployee(tenant, number, LocalDate.of(2025, 4, 1));
        PayrollTestApp.TEST_NATURES.put(id, nature);
        natures.add(id);
        return id;
    }

    private static void bank(UUID tenant, UUID employee) throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        INSERT INTO core.employee_bank (tenant_id, employee_id, payment_mode, account_holder_name,
                            bank_name, ifsc_code, bank_account_number, bank_account_type, transfer_type,
                            credit_narration)
                        VALUES (?, ?, 'BANK_TRANSFER', 'Test Employee', 'HDFC Bank', 'HDFC0001234', ?, 'SAVINGS',
                            'IMPS', 'CONSULTANT_FEES')
                        """)) {
            ps.setObject(1, tenant);
            ps.setObject(2, employee);
            ps.setString(3, ACCOUNT);
            ps.executeUpdate();
        }
    }

    @Test
    @DisplayName(
            "hr, payroll-officer, tenant-admin and platform-admin hold read and manage, in every and a new company")
    void grants() throws SQLException {
        for (String action : ACTIONS) {
            assertThat(rolesHolding(TENANT_A, action)).containsAll(ROLES).doesNotContain("employee");
            assertThat(rolesHolding(TENANT_B, action)).containsAll(ROLES);
        }
        UUID fresh = UUID.randomUUID();
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            try {
                try (PreparedStatement ps =
                        conn.prepareStatement("INSERT INTO core.tenant (tenant_id, name) VALUES (?, ?)")) {
                    ps.setObject(1, fresh);
                    ps.setString(2, "Payees trigger " + fresh);
                    ps.executeUpdate();
                }
                for (String action : ACTIONS) {
                    assertThat(rolesHolding(fresh, action)).containsAll(ROLES);
                }
            } finally {
                for (String sql : List.of(
                        "DELETE FROM core.role_action WHERE tenant_id = ?",
                        "DELETE FROM core.role WHERE tenant_id = ?")) {
                    delete(conn, sql, fresh);
                }
                for (String table : List.of("notification_template", "approval_definition")) {
                    if (PayrollTestSchema.tableExists(conn, "core", table)) {
                        delete(conn, "DELETE FROM core." + table + " WHERE tenant_id = ?", fresh);
                    }
                }
                delete(conn, "DELETE FROM core.tenant WHERE tenant_id = ?", fresh);
            }
        }
    }

    @Test
    @DisplayName(
            "a linked consultant shows the employee's name, PAN and bank (masked); a permanent employee is refused")
    void linkedReadsTheEmployeeRecord() throws SQLException {
        UUID consultant = person(TENANT_A, "C-001", EmploymentNature.NON_EMPLOYEE);
        UUID permanent = person(TENANT_A, "E-001", EmploymentNature.EMPLOYEE);
        PayrollTestSchema.setPan(TENANT_A, consultant, "ABCPK1234L");
        bank(TENANT_A, consultant);
        TenantContext.set(TENANT_A);

        PayeeResponse r = service.create(PayeeRequest.linked(consultant, "PROFESSIONAL_FEES"));

        assertThat(r.name()).isEqualTo("Test Employee");
        assertThat(r.employeeNumber()).isEqualTo("C-001");
        assertThat(r.pan()).isEqualTo("ABCPK1234L");
        assertThat(r.panStatus()).isEqualTo(PanStatus.VALID);
        assertThat(r.bank().source()).isEqualTo(PayeeBankResponse.FROM_EMPLOYEE);
        assertThat(r.bank().bankAccountNumberMasked()).isEqualTo("XXXXXXXX7890");
        assertThat(r.bank().ifscCode()).isEqualTo("HDFC0001234");
        assertThat(r.bank().transferType()).isEqualTo("IMPS");
        assertThat(r.companyRatePercent()).isEqualByComparingTo("10");
        assertThat(service.tdsProfile(r.id()).employeeId()).isEqualTo(consultant);
        // Nothing copied onto the payee row: PAN and bank stay on the employee record.
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT pan, bank_account_number, legal_name FROM payroll.payee WHERE id = ?")) {
            ps.setObject(1, r.id());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertThat(rs.getString(1)).isNull();
                assertThat(rs.getString(2)).isNull();
                assertThat(rs.getString(3)).isNull();
            }
        }

        assertThatThrownBy(() -> service.create(PayeeRequest.linked(permanent, "PROFESSIONAL_FEES")))
                .isInstanceOf(PayeeValidationException.class)
                .hasMessageContaining("pay run");
        assertThatThrownBy(() -> service.create(PayeeRequest.linked(consultant, "TECHNICAL_FEES")))
                .isInstanceOf(PayeeConflictException.class);

        // A consultant without PAN reads MISSING.
        PayrollTestSchema.setPan(TENANT_A, consultant, null);
        assertThat(service.get(r.id()).panStatus()).isEqualTo(PanStatus.MISSING);
    }

    @Test
    @DisplayName("RLS: company B sees neither company A's payee nor its certificate, by the service or by SQL")
    void rlsIsolatesCompanies() throws SQLException {
        TenantContext.set(TENANT_A);
        PayeeResponse a = service.create(PayeeFixtures.withBank(
                PayeeRequest.outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", "AAAFA1234B"),
                "BANK_TRANSFER",
                "SBIN0001234",
                ACCOUNT));
        service.addCertificate(
                a.id(), PayeeFixtures.certificate("LDC-1", "CONTRACTOR_OTHER", "0.5", "2026-04-01", "2027-03-31"));
        assertThat(a.bank().bankAccountNumberMasked()).isEqualTo("XXXXXXXX7890");

        TenantContext.set(TENANT_B);
        assertThat(service.list(PayeeFilter.all())).isEmpty();
        assertThatThrownBy(() -> service.get(a.id())).isInstanceOf(PayeeNotFoundException.class);
        assertThatThrownBy(() -> service.certificates(a.id())).isInstanceOf(PayeeNotFoundException.class);

        try (Connection conn = PayrollTestSchema.appConnection()) {
            PayrollTestSchema.bindTenant(conn, TENANT_B);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee")).isZero();
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_tds_certificate"))
                    .isZero();
            PayrollTestSchema.bindTenant(conn, TENANT_A);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee")).isEqualTo(1);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee_tds_certificate"))
                    .isEqualTo(1);
            PayrollTestSchema.clearTenant(conn);
            assertThat(count(conn, "SELECT count(*) FROM payroll.payee")).isZero();
        }
    }

    @Test
    @DisplayName("a future closed_on still allows a bill dated before it; reopen clears the date in the database")
    void futureCloseAndReopen() throws SQLException {
        TenantContext.set(TENANT_A);
        PayeeResponse r = service.create(PayeeRequest.outside("Zed Transport", "COMPANY", "CONTRACTOR_OTHER", null));
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        LocalDate ahead = today.plusMonths(3);

        PayeeResponse closed = service.close(r.id(), ahead);
        assertThat(closed.status()).isEqualTo(PayeeStatus.CLOSED);
        PayeeTdsProfile profile = service.tdsProfile(r.id());
        assertThat(profile.acceptsBillDated(today)).isTrue();
        assertThat(profile.acceptsBillDated(ahead)).isTrue();
        assertThat(profile.acceptsBillDated(ahead.plusDays(1))).isFalse();
        assertThat(service.list(new PayeeFilter(null, null, PayeeStatus.CLOSED, null, null)))
                .hasSize(1);

        service.reopen(r.id());
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT status, closed_on FROM payroll.payee WHERE id = ?")) {
            ps.setObject(1, r.id());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertThat(rs.getString(1)).isEqualTo("ACTIVE");
                assertThat(rs.getObject(2)).isNull();
            }
        }
    }

    @Test
    @DisplayName("certificates through the database: nil rate, overlap refused, retire, the one in force on a date")
    void certificates() {
        TenantContext.set(TENANT_A);
        PayeeResponse r =
                service.create(PayeeRequest.outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", "AAAFA1234B"));

        PayeeCertificateResponse nil = service.addCertificate(
                r.id(), PayeeFixtures.certificate("NIL-1", "CONTRACTOR_OTHER", "0", "2026-04-01", "2027-03-31"));
        assertThat(nil.ratePercent()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThatThrownBy(() -> service.addCertificate(
                        r.id(),
                        PayeeFixtures.certificate("LDC-2", "CONTRACTOR_OTHER", "1", "2027-01-01", "2027-12-31")))
                .isInstanceOf(PayeeValidationException.class);
        assertThat(service.certificateInForce(r.id(), "CONTRACTOR_OTHER", LocalDate.of(2026, 10, 1)))
                .get()
                .extracting(PayeeCertificateResponse::certificateNumber)
                .isEqualTo("NIL-1");

        service.retireCertificate(r.id(), nil.id());
        assertThat(service.certificateInForce(r.id(), "CONTRACTOR_OTHER", LocalDate.of(2026, 10, 1)))
                .isEmpty();
        assertThat(service.addCertificate(
                                r.id(),
                                PayeeFixtures.certificate("LDC-2", "CONTRACTOR_OTHER", "1", "2027-01-01", "2027-12-31"))
                        .certificateNumber())
                .isEqualTo("LDC-2");
        assertThat(service.certificates(r.id())).hasSize(2);
    }

    @Test
    @DisplayName("V306's checks hold even past the service: a linked payee with a PAN, an unpaired fee, CLOSED undated")
    void databaseChecks() throws SQLException {
        UUID consultant = person(TENANT_A, "C-002", EmploymentNature.NON_EMPLOYEE);
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            assertThatThrownBy(() -> insert(
                            conn,
                            "INSERT INTO payroll.payee (tenant_id, payee_type, employee_id, pan, default_kind_code)"
                                    + " VALUES ('" + TENANT_A + "', 'LINKED', '" + consultant
                                    + "', 'ABCPK1234L', 'PROFESSIONAL_FEES')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_payee_linked_shape");
            assertThatThrownBy(() -> insert(
                            conn,
                            "INSERT INTO payroll.payee (tenant_id, payee_type, legal_name, default_kind_code, fee_basis)"
                                    + " VALUES ('" + TENANT_A + "', 'OUTSIDE', 'X', 'PROFESSIONAL_FEES', 'HOURLY')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_payee_fee_pair");
            assertThatThrownBy(() -> insert(
                            conn,
                            "INSERT INTO payroll.payee (tenant_id, payee_type, legal_name, default_kind_code, status)"
                                    + " VALUES ('" + TENANT_A + "', 'OUTSIDE', 'X', 'PROFESSIONAL_FEES', 'CLOSED')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_payee_closed_on");
        }
    }

    private static void insert(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.executeUpdate();
        }
    }

    private static void delete(Connection conn, String sql, UUID tenant) throws SQLException {
        try (PreparedStatement del = conn.prepareStatement(sql)) {
            del.setObject(1, tenant);
            del.executeUpdate();
        }
    }

    private static Set<String> rolesHolding(UUID tenant, String action) throws SQLException {
        Set<String> roles = new TreeSet<>();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        SELECT r.code FROM core.role_action ra
                        JOIN core.role r ON r.id = ra.role_id AND r.tenant_id = ra.tenant_id
                        WHERE ra.tenant_id = ? AND ra.action_code = ?
                        """)) {
            ps.setObject(1, tenant);
            ps.setString(2, action);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    roles.add(rs.getString(1));
                }
            }
        }
        return roles;
    }

    private static int count(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
