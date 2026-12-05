package com.infinevo.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.shared.test.EnabledIfDockerAvailable;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

/**
 * W-125.1 ({@code core/V304}) spec §8 row 1: the employment type master. Migrates to {@code V303},
 * seeds a company with employment rows holding the old text type, applies the rest, and reads what
 * V304 left - the {@code PreExistingTenantCatalogueIT} pattern. A company inserted afterwards proves
 * the trigger.
 */
@EnabledIfDockerAvailable
class EmploymentTypeMigrationIT {

    private static final String DATABASE = "infinevo_employment_type";
    private static final UUID PLATFORM_TENANT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final String UNIQUE_VIOLATION = "23505";

    private static final Map<String, String> EXPECTED_NATURES = expectedNatures();

    private static final UUID TENANT_BEFORE = UUID.randomUUID();
    private static UUID contractEmployment;
    private static UUID consultantEmployment;
    private static UUID untypedEmployment;
    private static UUID tenantAfter;
    private static String jdbcUrl;

    @BeforeAll
    static void migrateSeedAndBackfill() throws SQLException {
        jdbcUrl = PostgresTestContainerInitializer.provisionAdditionalDatabase(DATABASE);
        launch("--spring.flyway.target=303");

        try (Connection conn = migrationUser()) {
            tenant(conn, TENANT_BEFORE, "Before V304");
            contractEmployment = employment(conn, TENANT_BEFORE, "CONTRACT");
            consultantEmployment = employment(conn, TENANT_BEFORE, "CONSULTANT");
            untypedEmployment = employment(conn, TENANT_BEFORE, null);
        }

        launch();

        tenantAfter = UUID.randomUUID();
        try (Connection conn = migrationUser()) {
            tenant(conn, tenantAfter, "After V304");
        }
    }

    @Test
    @DisplayName("A company that existed before V304 has the eight types with the right natures")
    void existingTenantHasTheEight() throws SQLException {
        assertThat(natures(TENANT_BEFORE)).isEqualTo(EXPECTED_NATURES);
    }

    @Test
    @DisplayName("A company inserted after V304 gets the eight from the trigger")
    void newTenantHasTheEight() throws SQLException {
        assertThat(natures(tenantAfter)).isEqualTo(EXPECTED_NATURES);
    }

    @Test
    @DisplayName("Every company except the platform tenant has the eight; the platform tenant has none")
    void everyTenantSeeded() throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement("SELECT t.tenant_id,"
                        + " (SELECT count(*) FROM core.employment_type et WHERE et.tenant_id = t.tenant_id)"
                        + " FROM core.tenant t");
                ResultSet rs = ps.executeQuery()) {
            int tenants = 0;
            while (rs.next()) {
                tenants++;
                UUID tenant = rs.getObject(1, UUID.class);
                int expected = PLATFORM_TENANT.equals(tenant) ? 0 : 8;
                assertThat(rs.getInt(2)).as("types of tenant %s", tenant).isEqualTo(expected);
            }
            assertThat(tenants).isGreaterThanOrEqualTo(2);
        }
    }

    @Test
    @DisplayName("Each company has exactly one default, PERMANENT, and it is active")
    void oneDefaultPermanent() throws SQLException {
        for (UUID tenant : new UUID[] {TENANT_BEFORE, tenantAfter}) {
            try (Connection conn = migrationUser();
                    PreparedStatement ps = conn.prepareStatement(
                            "SELECT code, is_active FROM core.employment_type WHERE tenant_id = ? AND is_default")) {
                ps.setObject(1, tenant);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("PERMANENT");
                    assertThat(rs.getBoolean(2)).isTrue();
                    assertThat(rs.next()).as("a second default").isFalse();
                }
            }
        }
    }

    @Test
    @DisplayName("An existing employment row with a text type gets the matching employment_type_id")
    void existingRowsBackfilled() throws SQLException {
        assertThat(typeCodeOf(contractEmployment)).isEqualTo("CONTRACT");
        assertThat(typeCodeOf(consultantEmployment)).isEqualTo("CONSULTANT");
        assertThat(typeIdOf(untypedEmployment)).isNull();
    }

    @Test
    @DisplayName("The unique partial index refuses a second default in one company")
    void secondDefaultRefused() throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement("UPDATE core.employment_type SET is_default = true"
                        + " WHERE tenant_id = ? AND code = 'CONTRACT'")) {
            ps.setObject(1, TENANT_BEFORE);
            assertThatThrownBy(ps::executeUpdate)
                    .isInstanceOf(PSQLException.class)
                    .extracting(e -> ((PSQLException) e).getSQLState())
                    .isEqualTo(UNIQUE_VIOLATION);
        }
    }

    @Test
    @DisplayName("The six-value CHECK is gone: a code HR adds can be stored in the text column")
    void textCheckDropped() throws SQLException {
        try (Connection conn = migrationUser()) {
            UUID row = employment(conn, TENANT_BEFORE, "FIXED_TERM");
            assertThat(typeIdOf(row)).isNull();
        }
    }

    @Test
    @DisplayName("Re-running the seed for a company changes nothing")
    void seedIsIdempotent() throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement("SELECT core.seed_employment_types(?)")) {
            ps.setObject(1, TENANT_BEFORE);
            ps.execute();
        }
        assertThat(natures(TENANT_BEFORE)).isEqualTo(EXPECTED_NATURES);
    }

    private static Map<String, String> expectedNatures() {
        Map<String, String> natures = new LinkedHashMap<>();
        natures.put("APPRENTICE", "APPRENTICE");
        natures.put("CONSULTANT", "NON_EMPLOYEE");
        natures.put("CONTRACT", "EMPLOYEE");
        natures.put("FIXED_TERM", "EMPLOYEE");
        natures.put("INTERN", "EMPLOYEE");
        natures.put("PART_TIME", "EMPLOYEE");
        natures.put("PERMANENT", "EMPLOYEE");
        natures.put("PROBATION", "EMPLOYEE");
        return natures;
    }

    private static Map<String, String> natures(UUID tenant) throws SQLException {
        Map<String, String> natures = new LinkedHashMap<>();
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT code, nature FROM core.employment_type WHERE tenant_id = ? ORDER BY code")) {
            ps.setObject(1, tenant);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    natures.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        return natures;
    }

    private static UUID typeIdOf(UUID employment) throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT employment_type_id FROM core.employee_employment WHERE id = ?")) {
            ps.setObject(1, employment);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    /** The code of the type the row points at, read through the id and checked to be the row's own tenant. */
    private static String typeCodeOf(UUID employment) throws SQLException {
        try (Connection conn = migrationUser();
                PreparedStatement ps = conn.prepareStatement("SELECT et.code FROM core.employee_employment ee"
                        + " JOIN core.employment_type et ON et.id = ee.employment_type_id"
                        + " AND et.tenant_id = ee.tenant_id WHERE ee.id = ?")) {
            ps.setObject(1, employment);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next())
                        .as("employment %s points at a type of its tenant", employment)
                        .isTrue();
                return rs.getString(1);
            }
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

    private static void tenant(Connection conn, UUID tenant, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO core.tenant (tenant_id, name) VALUES (?, ?)")) {
            ps.setObject(1, tenant);
            ps.setString(2, name + " " + tenant);
            ps.executeUpdate();
        }
    }

    /** One employee with one employment row holding {@code type} as text; returns the employment row id. */
    private static UUID employment(Connection conn, UUID tenant, String type) throws SQLException {
        UUID employee = UUID.randomUUID();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO core.employee (id, tenant_id, employee_number, first_name, work_email, date_of_joining, status)"
                        + " VALUES (?, ?, ?, 'Test', ?, DATE '2026-04-01', 'ACTIVE')")) {
            ps.setObject(1, employee);
            ps.setObject(2, tenant);
            ps.setString(3, "EMP-" + employee.toString().substring(0, 8));
            ps.setString(4, "emp-" + employee.toString().substring(0, 8) + "@test.com");
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO core.employee_employment"
                + " (tenant_id, employee_id, employment_type) VALUES (?, ?, ?) RETURNING id")) {
            ps.setObject(1, tenant);
            ps.setObject(2, employee);
            ps.setString(3, type);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static Connection migrationUser() throws SQLException {
        return DriverManager.getConnection(
                jdbcUrl,
                PostgresTestContainerInitializer.MIGRATION_USER,
                PostgresTestContainerInitializer.MIGRATION_USER_PASSWORD);
    }
}
