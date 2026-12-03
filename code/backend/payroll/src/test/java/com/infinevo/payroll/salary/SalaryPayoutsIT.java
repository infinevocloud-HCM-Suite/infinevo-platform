package com.infinevo.payroll.salary;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** W-124.1: payout months and the in-CTC switch of a variable earning line, saved and read back. */
@SpringBootTest(classes = PayrollTestApp.class)
class SalaryPayoutsIT extends AbstractIntegrationTest {

    private static final LocalDate FROM = LocalDate.of(2026, 4, 1);

    @Autowired
    private EmployeeSalaryService salaryService;

    @Autowired
    private EarningRepository earningRepository;

    private UUID employeeId;
    private UUID basicId;
    private UUID bonusId;

    @BeforeAll
    static void initSchema() throws Exception {
        PayrollTestSchema.apply();
        PayrollTestSchema.seedTenants();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        PayrollTestSchema.cleanTables();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        PayrollTestSchema.cleanTables();
        employeeId = UUID.randomUUID();
        seedEmployee(employeeId);

        TenantContext.set(TENANT_A);
        basicId = earningRepository.save(earning("BASIC", "BASIC", false, null)).getId();
        bonusId = earningRepository
                .save(earning("BONUS", "Bonus", true, "HALF_YEARLY"))
                .getId();
    }

    @AfterEach
    void tearDown() throws SQLException {
        TenantContext.clear();
        PayrollTestSchema.cleanTables();
    }

    @Test
    @DisplayName("bonus 30,000 in March and 20,000 in September: in CTC, annual 50,000, months read back")
    void savesPayoutsInCtc() {
        TenantContext.set(TENANT_A);
        SalaryVersionResponse saved =
                salaryService.create(employeeId, request(new BigDecimal("650000"), plan("30000", "20000"), null));

        assertThat(saved.annualCtc()).isEqualByComparingTo("650000");
        SalaryComponentItemResponse bonus = line(saved, bonusId);
        assertThat(bonus.annualAmount()).isEqualByComparingTo("50000");
        assertThat(bonus.includedInCtc()).isTrue();
        assertThat(bonus.payouts()).extracting(PayoutMonth::month).containsExactly(3, 9);
        assertThat(bonus.payouts().get(0).amount()).isEqualByComparingTo("30000");

        SalaryVersionResponse fetched = salaryService.getAsOf(employeeId, FROM);
        assertThat(line(fetched, bonusId).payouts()).hasSize(2);
    }

    @Test
    @DisplayName("switched out of CTC for this employee: CTC is Basic alone and the line says not in CTC")
    void outsideCtc() {
        TenantContext.set(TENANT_A);
        SalaryVersionResponse saved =
                salaryService.create(employeeId, request(new BigDecimal("600000"), plan("30000", "20000"), false));

        SalaryComponentItemResponse bonus = line(saved, bonusId);
        assertThat(bonus.includedInCtc()).isFalse();
        assertThat(bonus.annualAmount()).isEqualByComparingTo("50000");
        assertThat(line(saved, basicId).includedInCtc()).isTrue();
    }

    @Test
    @DisplayName("company turns the bonus out of CTC after the save: the saved version still counts it in CTC")
    void componentChangeLeavesSavedVersion() {
        TenantContext.set(TENANT_A);
        salaryService.create(employeeId, request(new BigDecimal("650000"), plan("30000", "20000"), null));

        Earning bonus = earningRepository.findById(bonusId).orElseThrow();
        bonus.setIncludedInCtc(false);
        earningRepository.save(bonus);

        SalaryVersionResponse fetched = salaryService.getAsOf(employeeId, FROM);
        assertThat(fetched.annualCtc()).isEqualByComparingTo("650000");
        assertThat(line(fetched, bonusId).includedInCtc()).isTrue();
    }

    @Test
    @DisplayName("a bonus sent without months keeps value as monthly and gets the default months at annual / 2")
    void defaultMonths() {
        TenantContext.set(TENANT_A);
        SalaryComponentItemRequest bonus = new SalaryComponentItemRequest(
                bonusId, CalculationType.FLAT, new BigDecimal("1000"), null, true, null, null);
        SalaryVersionResponse saved = salaryService.create(
                employeeId,
                new SalaryVersionRequest(
                        new BigDecimal("612000"), FROM, null, List.of(basic(), bonus), List.of(), List.of()));

        SalaryComponentItemResponse line = line(saved, bonusId);
        assertThat(line.payouts()).extracting(PayoutMonth::month).containsExactly(1, 7);
        assertThat(line.payouts().get(1).amount()).isEqualByComparingTo("6000");
    }

    @Test
    @DisplayName("months on a fixed earning, and an in-CTC switch on a fixed earning, are refused")
    void refusals() {
        TenantContext.set(TENANT_A);
        SalaryComponentItemRequest basicWithMonths = new SalaryComponentItemRequest(
                basicId,
                CalculationType.FLAT,
                new BigDecimal("50000"),
                null,
                true,
                null,
                null,
                null,
                plan("1", "1"),
                null);
        assertThatThrownBy(() -> salaryService.create(
                        employeeId,
                        new SalaryVersionRequest(
                                new BigDecimal("600000"), FROM, null, List.of(basicWithMonths), List.of(), List.of())))
                .isInstanceOf(SalaryValidationException.class)
                .hasMessageContaining("Payout months");

        SalaryComponentItemRequest basicOut = new SalaryComponentItemRequest(
                basicId, CalculationType.FLAT, new BigDecimal("50000"), null, true, null, null, null, null, false);
        assertThatThrownBy(() -> salaryService.create(
                        employeeId,
                        new SalaryVersionRequest(
                                new BigDecimal("600000"), FROM, null, List.of(basicOut), List.of(), List.of())))
                .isInstanceOf(SalaryValidationException.class)
                .hasMessageContaining("variable");
    }

    private SalaryVersionRequest request(BigDecimal ctc, List<PayoutMonth> payouts, Boolean inCtc) {
        SalaryComponentItemRequest bonus = new SalaryComponentItemRequest(
                bonusId, CalculationType.FLAT, null, null, true, null, null, null, payouts, inCtc);
        return new SalaryVersionRequest(ctc, FROM, null, List.of(basic(), bonus), List.of(), List.of());
    }

    private SalaryComponentItemRequest basic() {
        return new SalaryComponentItemRequest(
                basicId, CalculationType.FLAT, new BigDecimal("50000"), null, true, "MONTHLY", null);
    }

    private static List<PayoutMonth> plan(String march, String september) {
        return List.of(new PayoutMonth(9, new BigDecimal(september)), new PayoutMonth(3, new BigDecimal(march)));
    }

    private static SalaryComponentItemResponse line(SalaryVersionResponse version, UUID componentId) {
        return version.earnings().stream()
                .filter(e -> componentId.equals(e.componentId()))
                .findFirst()
                .orElseThrow();
    }

    private static Earning earning(String code, String name, boolean variable, String frequency) {
        Earning e = new Earning(TENANT_A, "system");
        e.setCode(code);
        e.setName(name);
        e.setEarningType(code);
        e.setCalculationType(CalculationType.FLAT);
        e.setIncludedInCtc(true);
        e.setVariable(variable);
        e.setEarningFrequency(frequency);
        return e;
    }

    private static void seedEmployee(UUID id) throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO core.employee (id, tenant_id, employee_number, first_name, last_name, work_email, date_of_joining, status) "
                                + "VALUES (?, ?, 'EMP-124', 'Bonus', 'Test', 'emp-124@example.com', '2026-01-01', 'ACTIVE') ON CONFLICT DO NOTHING")) {
            ps.setObject(1, id);
            ps.setObject(2, TENANT_A);
            ps.executeUpdate();
        }
    }
}
