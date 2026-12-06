package com.infinevo.payroll.tdsrate;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static com.infinevo.payroll.PayrollTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * W-125.5 §7 — V305 and V305.1 against real Postgres as {@code app_user}: the seeded kinds, the grants, a save and a
 * reset through the service with their history rows, and RLS between two companies.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class TdsPayeeRateIT extends AbstractIntegrationTest {

    private static final String MANAGE = "payroll.tds_rate.manage";

    @Autowired
    private TdsPayeeRateService service;

    @BeforeAll
    static void initSchema() throws Exception {
        PayrollTestSchema.apply();
        PayrollTestSchema.seedTenants();
    }

    @BeforeEach
    void setUp() throws Exception {
        TenantContext.clear();
        clean();
    }

    @AfterEach
    void tearDown() throws Exception {
        TenantContext.clear();
        clean();
    }

    private static void clean() throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement h = conn.prepareStatement("DELETE FROM payroll.tds_payee_rate_history");
                PreparedStatement s = conn.prepareStatement("DELETE FROM payroll.tds_payee_rate_setting")) {
            h.executeUpdate();
            s.executeUpdate();
        }
    }

    private static TdsPayeeRateRequest professional(String rate, String annual, String reason) {
        return new TdsPayeeRateRequest(
                new BigDecimal(rate), null, new BigDecimal(annual), new BigDecimal("20"), reason);
    }

    @Test
    @DisplayName("five seeded kinds in order; professional and technical at ₹50,000 a year; all on the suggestion")
    void seededKinds() {
        TenantContext.set(TENANT_A);

        List<TdsPayeeRateResponse> rows = service.list();

        assertThat(rows)
                .extracting(TdsPayeeRateResponse::kindCode)
                .containsExactly(
                        "PROFESSIONAL_FEES",
                        "TECHNICAL_FEES",
                        "CONTRACTOR_INDIVIDUAL",
                        "CONTRACTOR_OTHER",
                        "DIRECTOR_FEES");
        assertThat(rows).allSatisfy(r -> assertThat(r.source()).isEqualTo(TdsRateSource.SUGGESTED));
        assertThat(rows.get(0).suggested().annualThreshold()).isEqualByComparingTo("50000");
        assertThat(rows.get(0).suggested().ratePercent()).isEqualByComparingTo("10");
        assertThat(rows.get(1).suggested().annualThreshold()).isEqualByComparingTo("50000");
        assertThat(rows.get(1).suggested().ratePercent()).isEqualByComparingTo("2");
        assertThat(rows.get(2).thresholdRule()).isEqualTo(TdsThresholdRule.SINGLE_OR_ANNUAL);
        assertThat(rows.get(2).suggested().singleBillThreshold()).isEqualByComparingTo("30000");
        assertThat(rows.get(4).thresholdRule()).isEqualTo(TdsThresholdRule.NONE);
        assertThat(rows.get(4).suggested().annualThreshold()).isNull();
    }

    @Test
    @DisplayName("save with a reason, then reset: setting row, two history rows newest first, JSONB before and after")
    void saveAndResetThroughTheDatabase() {
        TenantContext.set(TENANT_A);
        assertThatThrownBy(() -> service.save("PROFESSIONAL_FEES", professional("10", "75000", null)))
                .isInstanceOf(TdsRateValidationException.class);

        TdsPayeeRateResponse saved =
                service.save("PROFESSIONAL_FEES", professional("10", "75000", "Agreed with the auditor"));
        assertThat(saved.source()).isEqualTo(TdsRateSource.COMPANY);
        assertThat(saved.warnings()).containsExactly("annual_threshold");
        TdsPayeeRateEffective effective = service.effective("PROFESSIONAL_FEES", LocalDate.of(2026, 6, 1));
        assertThat(effective.annualThreshold()).isEqualByComparingTo("75000");
        assertThat(effective.suggestedAnnualThreshold()).isEqualByComparingTo("50000");
        assertThat(effective.source()).isEqualTo(TdsRateSource.COMPANY);

        service.reset("PROFESSIONAL_FEES");

        List<TdsPayeeRateHistoryResponse> history = service.history("PROFESSIONAL_FEES");
        assertThat(history)
                .extracting(TdsPayeeRateHistoryResponse::operation)
                .containsExactly(TdsRateOperation.RESET, TdsRateOperation.SET);
        TdsPayeeRateHistoryResponse set = history.get(1);
        assertThat(set.before()).isNull();
        assertThat(set.after().annualThreshold()).isEqualByComparingTo("75000");
        assertThat(set.after().ratePercent()).isEqualByComparingTo("10");
        assertThat(set.belowSuggestion()).isTrue();
        assertThat(set.reason()).isEqualTo("Agreed with the auditor");
        assertThat(set.changedAt()).isNotNull();
        assertThat(set.changedBy()).isNotNull();
        TdsPayeeRateHistoryResponse reset = history.get(0);
        assertThat(reset.before().annualThreshold()).isEqualByComparingTo("75000");
        assertThat(reset.after()).isNull();
        assertThat(service.effective("PROFESSIONAL_FEES", LocalDate.of(2026, 6, 1))
                        .source())
                .isEqualTo(TdsRateSource.SUGGESTED);
    }

    @Test
    @DisplayName("RLS: company B reads neither company A's setting nor its history, by the service or by SQL")
    void rlsIsolatesCompanies() throws SQLException {
        TenantContext.set(TENANT_A);
        service.save("TECHNICAL_FEES", professional("1", "50000", "Lower rate agreed"));

        TenantContext.set(TENANT_B);
        assertThat(service.list().get(1).source()).isEqualTo(TdsRateSource.SUGGESTED);
        assertThat(service.history("TECHNICAL_FEES")).isEmpty();
        assertThat(service.effective("TECHNICAL_FEES", LocalDate.of(2026, 6, 1)).ratePercent())
                .isEqualByComparingTo("2");

        try (Connection conn = PayrollTestSchema.appConnection()) {
            PayrollTestSchema.bindTenant(conn, TENANT_B);
            assertThat(count(conn, "SELECT count(*) FROM payroll.tds_payee_rate_setting"))
                    .isZero();
            assertThat(count(conn, "SELECT count(*) FROM payroll.tds_payee_rate_history"))
                    .isZero();
            PayrollTestSchema.bindTenant(conn, TENANT_A);
            assertThat(count(conn, "SELECT count(*) FROM payroll.tds_payee_rate_setting"))
                    .isEqualTo(1);
            assertThat(count(conn, "SELECT count(*) FROM payroll.tds_payee_rate_history"))
                    .isEqualTo(1);
            PayrollTestSchema.clearTenant(conn);
            assertThat(count(conn, "SELECT count(*) FROM payroll.tds_payee_rate_setting"))
                    .isZero();
        }
    }

    @Test
    @DisplayName(
            "hr, payroll-officer, tenant-admin and platform-admin hold payroll.tds_rate.manage, also in a new company")
    void grants() throws SQLException {
        Set<String> expected = Set.of("hr", "payroll-officer", "tenant-admin", "platform-admin");
        assertThat(rolesHolding(TENANT_A)).containsAll(expected);
        assertThat(rolesHolding(TENANT_B)).containsAll(expected);
        assertThat(rolesHolding(TENANT_A)).doesNotContain("employee");

        UUID fresh = UUID.randomUUID();
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            try {
                try (PreparedStatement ps =
                        conn.prepareStatement("INSERT INTO core.tenant (tenant_id, name) VALUES (?, ?)")) {
                    ps.setObject(1, fresh);
                    ps.setString(2, "TDS rates trigger " + fresh);
                    ps.executeUpdate();
                }
                assertThat(rolesHolding(fresh)).containsAll(expected);
            } finally {
                for (String sql : List.of(
                        "DELETE FROM core.role_action WHERE tenant_id = ?",
                        "DELETE FROM core.role WHERE tenant_id = ?")) {
                    try (PreparedStatement del = conn.prepareStatement(sql)) {
                        del.setObject(1, fresh);
                        del.executeUpdate();
                    }
                }
                if (PayrollTestSchema.tableExists(conn, "core", "notification_template")) {
                    try (PreparedStatement del =
                            conn.prepareStatement("DELETE FROM core.notification_template WHERE tenant_id = ?")) {
                        del.setObject(1, fresh);
                        del.executeUpdate();
                    }
                }
                if (PayrollTestSchema.tableExists(conn, "core", "approval_definition")) {
                    try (PreparedStatement del =
                            conn.prepareStatement("DELETE FROM core.approval_definition WHERE tenant_id = ?")) {
                        del.setObject(1, fresh);
                        del.executeUpdate();
                    }
                }
                try (PreparedStatement del = conn.prepareStatement("DELETE FROM core.tenant WHERE tenant_id = ?")) {
                    del.setObject(1, fresh);
                    del.executeUpdate();
                }
            }
        }
    }

    private static Set<String> rolesHolding(UUID tenant) throws SQLException {
        Set<String> roles = new TreeSet<>();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        SELECT r.code FROM core.role_action ra
                        JOIN core.role r ON r.id = ra.role_id AND r.tenant_id = ra.tenant_id
                        WHERE ra.tenant_id = ? AND ra.action_code = ?
                        """)) {
            ps.setObject(1, tenant);
            ps.setString(2, MANAGE);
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
