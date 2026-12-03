package com.infinevo.hrms.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.hrms.attendance.HrmsAttendanceTestSchema;
import com.infinevo.hrms.project.HrmsTestApp;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;

/**
 * W-106.1 §7: row-level security on the two tables. On a raw {@code app_user} connection tenant B neither reads nor
 * changes tenant A's cycles and reviews; tenant A sees its own; with no tenant bound nothing shows.
 *
 * <p>The configuration is {@code ExitItSupport}'s, so the two share one application context.
 */
@SpringBootTest(classes = HrmsTestApp.class, properties = "spring.datasource.hikari.maximum-pool-size=6")
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            HrmsAttendanceTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class PerformanceRlsIT extends AbstractIntegrationTest {

    private static final String[] TABLES = {"hrms.performance_cycle", "hrms.performance_review"};

    private UUID tenantA;
    private UUID tenantB;
    private UUID cycleA;

    @BeforeEach
    void seed() throws SQLException {
        tenantA = HrmsAttendanceTestSchema.insertTenant("Performance RLS A " + UUID.randomUUID());
        tenantB = HrmsAttendanceTestSchema.insertTenant("Performance RLS B " + UUID.randomUUID());
        UUID employee = HrmsAttendanceTestSchema.insertEmployee(tenantA, "PERF-RLS-" + UUID.randomUUID());
        cycleA = UUID.randomUUID();
        try (Connection conn = HrmsAttendanceTestSchema.migrationConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO hrms.performance_cycle"
                    + " (id, tenant_id, name, period_start, period_end, self_review_deadline, manager_review_deadline,"
                    + " status) VALUES (?, ?, 'Cycle A', DATE '2026-04-01', DATE '2027-03-31', DATE '2026-11-20',"
                    + " DATE '2026-11-30', 'ACTIVE')")) {
                ps.setObject(1, cycleA);
                ps.setObject(2, tenantA);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO hrms.performance_review"
                    + " (tenant_id, cycle_id, employee_id, manager_id, status)"
                    + " VALUES (?, ?, ?, NULL, 'PENDING_SELF_REVIEW')")) {
                ps.setObject(1, tenantA);
                ps.setObject(2, cycleA);
                ps.setObject(3, employee);
                ps.executeUpdate();
            }
        }
    }

    @Test
    @DisplayName("Each table shows tenant A's rows to tenant A only")
    void rowsStayInTheirTenant() throws SQLException {
        for (String table : TABLES) {
            assertThat(visible(table, tenantA))
                    .as("%s seen by its tenant", table)
                    .isPositive();
            assertThat(visible(table, tenantB))
                    .as("%s seen by another tenant", table)
                    .isZero();
            assertThat(visibleUnbound(table))
                    .as("%s with no tenant bound", table)
                    .isZero();
        }
    }

    @Test
    @DisplayName("Tenant B cannot change or delete tenant A's cycle or reviews")
    void otherTenantCannotWrite() throws SQLException {
        try (Connection conn = HrmsAttendanceTestSchema.appConnection()) {
            HrmsAttendanceTestSchema.bindTenant(conn, tenantB);
            try (PreparedStatement ps =
                    conn.prepareStatement("UPDATE hrms.performance_cycle SET status = 'CLOSED' WHERE id = ?")) {
                ps.setObject(1, cycleA);
                assertThat(ps.executeUpdate()).isZero();
            }
            try (PreparedStatement ps =
                    conn.prepareStatement("UPDATE hrms.performance_review SET self_rating = 5 WHERE cycle_id = ?")) {
                ps.setObject(1, cycleA);
                assertThat(ps.executeUpdate()).isZero();
            }
            try (PreparedStatement ps =
                    conn.prepareStatement("DELETE FROM hrms.performance_review WHERE cycle_id = ?")) {
                ps.setObject(1, cycleA);
                assertThat(ps.executeUpdate()).isZero();
            }
        }
        assertThat(visible("hrms.performance_review", tenantA)).isEqualTo(1);
    }

    /** Rows of tenant A an app_user connection bound to {@code boundTo} can see. */
    private long visible(String table, UUID boundTo) throws SQLException {
        try (Connection conn = HrmsAttendanceTestSchema.appConnection()) {
            HrmsAttendanceTestSchema.bindTenant(conn, boundTo);
            try (PreparedStatement ps =
                    conn.prepareStatement("SELECT count(*) FROM " + table + " WHERE tenant_id = ?")) {
                ps.setObject(1, tenantA);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        }
    }

    private long visibleUnbound(String table) throws SQLException {
        try (Connection conn = HrmsAttendanceTestSchema.appConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM " + table);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
