package com.infinevo.payroll.salary;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.payrun.PayRunTestSchema;
import com.infinevo.payroll.taxcalc.TaxRegime;
import com.infinevo.payroll.taxcalc.recalc.RecalcTestPool;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationService;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationTestSchema;
import com.infinevo.payroll.taxdeclaration.dto.TaxDeclarationRequest;
import com.infinevo.payroll.tds.EmployeeTds;
import com.infinevo.payroll.tds.EmployeeTdsService;
import com.infinevo.payroll.tds.TdsFigures;
import com.infinevo.payroll.tds.TdsSource;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.convention.TestBean;

/**
 * W-128.2: changing what one bonus month pays recalculates the year's tax after the change commits. The bonus
 * is paid this month, 25,000 as planned, on a basic of 2,00,000 a month; the employee has a declaration.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class BonusPayoutRecalcIT extends AbstractIntegrationTest {

    private static final YearMonth THIS_MONTH = YearMonth.now(ZoneOffset.UTC);
    private static final FinancialYear YEAR = FinancialYear.of(THIS_MONTH.atDay(1));

    @Autowired
    private BonusPayoutService service;

    @Autowired
    private EmployeeSalaryService salaryService;

    @Autowired
    private EarningRepository earningRepository;

    @Autowired
    private TaxDeclarationService taxDeclarationService;

    @Autowired
    private EmployeeTdsService tdsService;

    @TestBean(name = "taxRecalc", methodName = "pooledTaxRecalc")
    private Executor taxRecalc;

    private static ThreadPoolTaskExecutor pool;

    private UUID employeeId;
    private UUID bonusId;

    static Executor pooledTaxRecalc() {
        pool = RecalcTestPool.create("tax-recalc-bonus-");
        return pool;
    }

    @BeforeAll
    static void applySchema() throws Exception {
        PayRunTestSchema.apply();
        try (Connection conn = TaxDeclarationTestSchema.migrationConnection()) {
            if (!TaxDeclarationTestSchema.ruleForYearExists(conn, "standard_deduction_rule_master", "2026-2027")) {
                TaxDeclarationTestSchema.executeResource(conn, "db/migration/reference/V147__fy_2026_27_tax_rules.sql");
            }
        }
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        clear();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        clear();
        employeeId =
                PayRunTestSchema.insertEmployee(TENANT_A, "W1282", YEAR.start().minusYears(1), "ACTIVE", null);
        TenantContext.set(TENANT_A);
        UUID basicId = earningRepository.save(earning("BASIC", "Basic", false)).getId();
        bonusId = earningRepository.save(earning("BONUS", "Bonus", true)).getId();
        salaryService.create(
                employeeId,
                new SalaryVersionRequest(
                        new BigDecimal("2425000"),
                        YEAR.start(),
                        null,
                        List.of(
                                new SalaryComponentItemRequest(
                                        basicId,
                                        CalculationType.FLAT,
                                        new BigDecimal("200000"),
                                        null,
                                        true,
                                        "MONTHLY",
                                        null),
                                new SalaryComponentItemRequest(
                                        bonusId,
                                        CalculationType.FLAT,
                                        null,
                                        null,
                                        true,
                                        null,
                                        null,
                                        null,
                                        List.of(new PayoutMonth(THIS_MONTH.getMonthValue(), new BigDecimal("25000"))),
                                        null,
                                        new BigDecimal("80000"))),
                        List.of(),
                        List.of()));
        // The test pool has two connections and PayrollTestApp's employee stub opens its own, so the salary's
        // recalculation has to finish before the next call.
        RecalcTestPool.awaitIdle(pool);
        taxDeclarationService.save(employeeId, YEAR.label(), new TaxDeclarationRequest("NEW", null, null, null));
        RecalcTestPool.awaitIdle(pool);
    }

    @AfterEach
    void tearDown() {
        RecalcTestPool.awaitIdle(pool);
        TenantContext.clear();
    }

    @Test
    @DisplayName("Changing a bonus month writes one TAXABLE_PAY_CHANGED row on the new amount and names the month")
    void changedMonthRecalculates() throws SQLException {
        assertThat(taxablePayRows()).isEmpty();
        BigDecimal before =
                tdsService.active(employeeId, YEAR.label()).orElseThrow().getAnnualGross();

        service.setPayAmount(employeeId, bonusId, THIS_MONTH.toString(), new BigDecimal("75000"));
        RecalcTestPool.awaitIdle(pool);

        List<BigDecimal> rows = taxablePayRows();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).subtract(before)).isEqualByComparingTo("50000");
        EmployeeTds active = tdsService.active(employeeId, YEAR.label()).orElseThrow();
        assertThat(active.getAnnualGross()).isEqualByComparingTo(rows.get(0));
        assertThat(active.getNote())
                .startsWith("TAXABLE_PAY_CHANGED ")
                .endsWith(" Bonus payout Bonus " + THIS_MONTH + " changed");
    }

    @Test
    @DisplayName("An officer's figure stays as it is; the recalculated one becomes its suggestion (D-151)")
    void officerFigureKept() throws SQLException {
        EmployeeTds officer = tdsService.record(
                employeeId,
                YEAR.label(),
                new TdsFigures(
                        TaxRegime.NEW,
                        new BigDecimal("2425000.00"),
                        new BigDecimal("2350000.00"),
                        new BigDecimal("123456.00"),
                        null,
                        null,
                        "Set by hand",
                        TdsSource.OFFICER));
        assertThat(officer.hasSuggestion()).isFalse();

        service.setPayAmount(employeeId, bonusId, THIS_MONTH.toString(), new BigDecimal("75000"));
        RecalcTestPool.awaitIdle(pool);

        List<BigDecimal> rows = taxablePayRows();
        assertThat(rows).hasSize(1);
        EmployeeTds active = tdsService.active(employeeId, YEAR.label()).orElseThrow();
        assertThat(active.getId()).isEqualTo(officer.getId());
        assertThat(active.getSource()).isEqualTo(TdsSource.OFFICER);
        assertThat(active.getAnnualTax()).isEqualByComparingTo("123456");
        assertThat(active.getNote()).isEqualTo("Set by hand");
        assertThat(active.hasSuggestion()).isTrue();
        assertThat(active.getSuggestedAnnualGross()).isEqualByComparingTo(rows.get(0));
        assertThat(active.getSuggestedNote()).endsWith(" Bonus payout Bonus " + THIS_MONTH + " changed");
    }

    /** Gross total income of each TAXABLE_PAY_CHANGED computation stored for the employee and year. */
    private List<BigDecimal> taxablePayRows() throws SQLException {
        List<BigDecimal> rows = new ArrayList<>();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        SELECT gross_total_income FROM payroll.tax_computation
                         WHERE tenant_id = ? AND employee_id = ? AND financial_year = ?
                           AND trigger = 'TAXABLE_PAY_CHANGED'
                        """)) {
            ps.setObject(1, TENANT_A);
            ps.setObject(2, employeeId);
            ps.setString(3, YEAR.label());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(rs.getBigDecimal(1));
                }
            }
        }
        return rows;
    }

    /** Recalculation rows point at the declaration, and the declaration at the employee: in that order. */
    private static void clear() throws SQLException {
        try (Connection conn = PayrollTestSchema.migrationConnection();
                Statement st = conn.createStatement()) {
            st.execute("DELETE FROM payroll.employee_tds");
            st.execute("DELETE FROM payroll.tax_computation");
            st.execute("DELETE FROM payroll.tax_recalc_failure");
        }
        TaxDeclarationTestSchema.clearDeclarations();
        PayRunTestSchema.clean();
    }

    private static Earning earning(String code, String name, boolean variable) {
        Earning e = new Earning(TENANT_A, "system");
        e.setCode(code);
        e.setName(name);
        e.setEarningType(code);
        e.setCalculationType(CalculationType.FLAT);
        e.setIncludedInCtc(true);
        e.setTaxable(true);
        e.setVariable(variable);
        e.setEarningFrequency(variable ? "ANNUAL" : null);
        return e;
    }
}
