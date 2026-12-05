package com.infinevo.core.org;

import static com.infinevo.core.org.OrgTestSchema.TENANT_A;
import static com.infinevo.core.org.OrgTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.core.CoreFeatureTestApp;
import com.infinevo.core.employee.detail.EmployeeDetailService;
import com.infinevo.core.employee.detail.EmployeeEmploymentRequest;
import com.infinevo.core.employee.detail.EmployeeEmploymentResponse;
import com.infinevo.core.employee.detail.EmployeeEmploymentService;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * W-125.1 spec section 8 row 3 — tenant A cannot read or assign tenant B's employment type, against real PostgreSQL
 * as {@code app_user}; and the partial unique index refuses a second default.
 *
 * <p>As {@link OrgMasterRlsIT}: every cross-tenant assertion through a service ends at a raw {@code app_user} read,
 * because a service that filters by tenant in Java would answer "not found" whether the {@code tenant_isolation}
 * policy from {@code V304__employment_type_master.sql} works or not.
 *
 * <p>The two dev tenants carry the eight seeded types (V304's backfill, or its trigger for a tenant inserted later);
 * {@link #seed} calls the seed function again, which is idempotent. Nothing here changes a seeded row for good.
 */
@SpringBootTest(classes = CoreFeatureTestApp.class)
class EmploymentTypeRlsIT extends AbstractIntegrationTest {

    @Autowired
    private EmploymentTypeService employmentTypeService;

    @Autowired
    private EmployeeEmploymentService employmentService;

    @Autowired
    private EmploymentNatureQuery natureQuery;

    private UUID consultantOfA;
    private UUID consultantOfB;
    private UUID permanentOfB;
    private UUID employeeOfA;
    private UUID employeeOfB;

    @BeforeAll
    static void applySchema() throws Exception {
        OrgTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        OrgTestSchema.clearAll();
    }

    @BeforeEach
    void seed() throws Exception {
        TenantContext.clear();
        OrgTestSchema.seedTenants();
        OrgTestSchema.clearAll();
        try (Connection conn = OrgTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT core.seed_employment_types(?)")) {
            for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
                ps.setObject(1, tenant);
                ps.execute();
            }
        }
        consultantOfA = typeId(TENANT_A, "CONSULTANT");
        consultantOfB = typeId(TENANT_B, "CONSULTANT");
        permanentOfB = typeId(TENANT_B, "PERMANENT");
        employeeOfA = OrgTestSchema.seedEmployee(TENANT_A, "ET-A1", "Asha", null);
        employeeOfB = OrgTestSchema.seedEmployee(TENANT_B, "ET-B1", "Bela", null);
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Row-level security alone hides tenant B's types from tenant A, on a raw app_user connection")
    void rlsHidesTheOtherTenantsTypes() throws SQLException {
        assertThat(OrgTestSchema.visibleToAppUser("employment_type", TENANT_B, consultantOfB))
                .as("control: B sees its own type")
                .isTrue();
        assertThat(OrgTestSchema.visibleToAppUser("employment_type", TENANT_A, consultantOfB))
                .as("app_user bound to tenant A must not see tenant B's type")
                .isFalse();
        assertThat(OrgTestSchema.visibleRowCount("employment_type", TENANT_A))
                .isEqualTo(OrgTestSchema.countFor("employment_type", TENANT_A));
    }

    @Test
    @DisplayName("Bound to A, the list is A's eight seeded types with natures, PERMANENT the one default")
    void listSeesOnlyTheBoundTenant() {
        TenantContext.set(TENANT_A);

        List<EmploymentTypeResponse> listed = employmentTypeService.list(false);

        assertThat(listed).allSatisfy(t -> assertThat(t.tenantId()).isEqualTo(TENANT_A));
        assertThat(listed)
                .extracting(EmploymentTypeResponse::code)
                .contains(
                        "PERMANENT",
                        "CONTRACT",
                        "PART_TIME",
                        "INTERN",
                        "PROBATION",
                        "CONSULTANT",
                        "FIXED_TERM",
                        "APPRENTICE");
        assertThat(listed)
                .filteredOn(EmploymentTypeResponse::defaultType)
                .singleElement()
                .satisfies(t -> assertThat(t.code()).isEqualTo("PERMANENT"));
        assertThat(listed)
                .filteredOn(t -> t.code().equals("CONSULTANT"))
                .singleElement()
                .satisfies(t -> assertThat(t.nature()).isEqualTo(EmploymentNature.NON_EMPLOYEE));
        assertThat(listed).extracting(EmploymentTypeResponse::id).doesNotContain(consultantOfB, permanentOfB);
    }

    @Test
    @DisplayName("Tenant A cannot rename, delete or make default tenant B's type; the row is untouched")
    void cannotChangeTheOtherTenantsType() throws SQLException {
        TenantContext.set(TENANT_A);

        assertThatThrownBy(() -> employmentTypeService.update(
                        consultantOfB, new EmploymentTypeRequest("CONSULTANT", "Mine", null, null)))
                .isInstanceOf(OrgMasterService.NotFoundException.class);
        assertThatThrownBy(() -> employmentTypeService.makeDefault(consultantOfB))
                .isInstanceOf(OrgMasterService.NotFoundException.class);
        assertThatThrownBy(() -> employmentTypeService.delete(consultantOfB))
                .isInstanceOf(OrgMasterService.NotFoundException.class);

        assertThat(OrgTestSchema.readColumn("employment_type", consultantOfB, "name"))
                .isEqualTo("Consultant");
        assertThat(OrgTestSchema.readColumn("employment_type", permanentOfB, "is_default"))
                .isEqualTo(true);
    }

    @Test
    @DisplayName("Tenant A cannot assign tenant B's type to its employee (400 naming the field); its own type it can")
    void cannotAssignTheOtherTenantsType() throws SQLException {
        TenantContext.set(TENANT_A);

        assertThatThrownBy(() -> employmentService.put(employeeOfA, withType(consultantOfB)))
                .isInstanceOf(EmployeeDetailService.ValidationException.class)
                .satisfies(e -> assertThat(((EmployeeDetailService.ValidationException) e).fieldErrors())
                        .containsKey("employmentTypeId"));
        assertThat(OrgTestSchema.countFor("employee_employment", TENANT_A)).isZero();

        EmployeeEmploymentResponse saved = employmentService.put(employeeOfA, withType(consultantOfA));
        assertThat(saved.employmentTypeId()).isEqualTo(consultantOfA);
        assertThat(saved.employmentTypeCode()).isEqualTo("CONSULTANT");
        assertThat(saved.employmentTypeNature()).isEqualTo(EmploymentNature.NON_EMPLOYEE);
        // The expand step: the code is still written into the old text column.
        assertThat(OrgTestSchema.readColumn("employee_employment", saved.id(), "employment_type"))
                .isEqualTo("CONSULTANT");
        assertThat(OrgTestSchema.readColumn("employee_employment", saved.id(), "employment_type_id"))
                .isEqualTo(consultantOfA);

        // A type employees hold is not deleted: 409, and the row stays.
        assertThatThrownBy(() -> employmentTypeService.delete(consultantOfA))
                .isInstanceOf(OrgMasterService.RecordInUseException.class);
        assertThat(OrgTestSchema.readColumn("employment_type", consultantOfA, "code"))
                .isEqualTo("CONSULTANT");
    }

    @Test
    @DisplayName("The nature query reads A's employee's type in one call; B's employee and no type read EMPLOYEE")
    void natureQueryIsTenantScoped() {
        TenantContext.set(TENANT_A);
        employmentService.put(employeeOfA, withType(consultantOfA));
        UUID noRecord = UUID.randomUUID();

        Map<UUID, EmploymentNature> natures =
                natureQuery.naturesOf(TENANT_A, List.of(employeeOfA, employeeOfB, noRecord));

        assertThat(natures)
                .containsEntry(employeeOfA, EmploymentNature.NON_EMPLOYEE)
                .containsEntry(employeeOfB, EmploymentNature.EMPLOYEE)
                .containsEntry(noRecord, EmploymentNature.EMPLOYEE);
        assertThat(natureQuery.natureOf(TENANT_A, employeeOfA)).isEqualTo(EmploymentNature.NON_EMPLOYEE);
    }

    @Test
    @DisplayName("Bound to B, the nature query for A refuses instead of reading every A employee as EMPLOYEE")
    void natureQueryRefusesAnotherTenantsBinding() {
        TenantContext.set(TENANT_A);
        employmentService.put(employeeOfA, withType(consultantOfA));

        TenantContext.set(TENANT_B);
        assertThatThrownBy(() -> natureQuery.naturesOf(TENANT_A, List.of(employeeOfA)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TENANT_A.toString());
        TenantContext.clear();
        assertThatThrownBy(() -> natureQuery.natureOf(TENANT_A, employeeOfA)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("The partial unique index refuses a second default in one company, whatever writes it")
    void indexRefusesASecondDefault() throws SQLException {
        try (Connection conn = OrgTestSchema.migrationConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps =
                    conn.prepareStatement("UPDATE core.employment_type SET is_default = true WHERE id = ?")) {
                ps.setObject(1, consultantOfA);
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining(EmploymentTypeServiceImpl.DEFAULT_INDEX);
            } finally {
                conn.rollback();
            }
        }
    }

    @Test
    @DisplayName("A type cannot be written into another tenant: the policy is the INSERT check")
    void aTypeCannotBeWrittenIntoAnotherTenant() throws SQLException {
        try (Connection conn = OrgTestSchema.appConnection()) {
            conn.setAutoCommit(false);
            OrgTestSchema.bindTenant(conn, TENANT_A);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO core.employment_type (tenant_id, code, name) VALUES (?, 'SMUGGLED', 'Mallory')")) {
                ps.setObject(1, TENANT_B);
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("row-level security");
            } finally {
                conn.rollback();
            }
        }
    }

    private static EmployeeEmploymentRequest withType(UUID typeId) {
        return new EmployeeEmploymentRequest(null, null, null, null, null, null, typeId, null, null);
    }

    private static UUID typeId(UUID tenantId, String code) throws SQLException {
        try (Connection conn = OrgTestSchema.migrationConnection();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT id FROM core.employment_type WHERE tenant_id = ? AND code = ?")) {
            ps.setObject(1, tenantId);
            ps.setString(2, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("no type " + code + " in " + tenantId);
                }
                return rs.getObject(1, UUID.class);
            }
        }
    }
}
