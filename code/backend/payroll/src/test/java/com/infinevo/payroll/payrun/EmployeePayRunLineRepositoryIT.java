package com.infinevo.payroll.payrun;

import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_A;
import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** W-128.1: {@code taxableEarningsByPeriod} against real Postgres — what the TDS projection counts as paid. */
@SpringBootTest(classes = PayrollTestApp.class)
class EmployeePayRunLineRepositoryIT extends AbstractIntegrationTest {

    @Autowired
    private EmployeePayRunLineRepository lineRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID employee;

    @BeforeAll
    static void applySchema() throws Exception {
        PayRunTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        PayRunTestSchema.clean();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        PayRunTestSchema.clean();
        employee = PayRunTestSchema.insertPayableEmployee(TENANT_A, "A-01");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Taxable earning lines are summed per period and run type; non-taxable and other kinds are left out")
    void sumsTaxableEarningsPerPeriodAndRunType() throws SQLException {
        UUID april = row(TENANT_A, employee, "2026-04", PayRunType.REGULAR, PayRunStatus.PAID);
        line(TENANT_A, april, "EARNING", "BASIC", "50000.0000", true);
        line(TENANT_A, april, "EARNING", "HRA", "20000.5000", true);
        line(TENANT_A, april, "EARNING", "MEAL", "2000.0000", false);
        line(TENANT_A, april, "DEDUCTION", "PF", "1800.0000", true);
        line(TENANT_A, april, "REIMBURSEMENT", "FUEL", "900.0000", true);
        // Two off-cycle runs of one month make one row, apart from the regular run's.
        UUID firstBonus = row(TENANT_A, employee, "2026-04", PayRunType.OFF_CYCLE, PayRunStatus.APPROVED);
        line(TENANT_A, firstBonus, "EARNING", "BONUS", "10000.0000", true);
        UUID secondBonus = row(TENANT_A, employee, "2026-04", PayRunType.OFF_CYCLE, PayRunStatus.COMPUTED);
        line(TENANT_A, secondBonus, "EARNING", "BONUS", "5000.0000", true);
        UUID may = row(TENANT_A, employee, "2026-05", PayRunType.REGULAR, PayRunStatus.COMPUTED);
        line(TENANT_A, may, "EARNING", "BASIC", "51000.0000", true);

        assertThat(query(TENANT_A, employee, "2026-04", "2027-03"))
                .containsExactlyInAnyOrder(
                        "2026-04 REGULAR 70000.5000", "2026-04 OFF_CYCLE 15000.0000", "2026-05 REGULAR 51000.0000");
    }

    @Test
    @DisplayName("Draft and cancelled runs do not count")
    void excludesDraftAndCancelledRuns() throws SQLException {
        UUID cancelled = row(TENANT_A, employee, "2026-04", PayRunType.REGULAR, PayRunStatus.CANCELLED);
        line(TENANT_A, cancelled, "EARNING", "BASIC", "50000.0000", true);
        UUID draft = row(TENANT_A, employee, "2026-05", PayRunType.REGULAR, PayRunStatus.DRAFT);
        line(TENANT_A, draft, "EARNING", "BASIC", "50000.0000", true);

        assertThat(query(TENANT_A, employee, "2026-04", "2027-03")).isEmpty();
    }

    @Test
    @DisplayName("Another employee's lines and another tenant's lines do not count")
    void excludesOtherEmployeesAndTenants() throws SQLException {
        UUID other = PayRunTestSchema.insertPayableEmployee(TENANT_A, "A-02");
        UUID othersRow = row(TENANT_A, other, "2026-04", PayRunType.REGULAR, PayRunStatus.PAID);
        line(TENANT_A, othersRow, "EARNING", "BASIC", "60000.0000", true);
        // The same employee id under tenant B, which only the tenant condition keeps out.
        UUID tenantBRow = row(TENANT_B, employee, "2026-04", PayRunType.REGULAR, PayRunStatus.PAID);
        line(TENANT_B, tenantBRow, "EARNING", "BASIC", "70000.0000", true);

        assertThat(query(TENANT_A, employee, "2026-04", "2027-03")).isEmpty();
        assertThat(query(TENANT_A, other, "2026-04", "2027-03")).containsExactly("2026-04 REGULAR 60000.0000");
        assertThat(query(TENANT_B, employee, "2026-04", "2027-03")).containsExactly("2026-04 REGULAR 70000.0000");
    }

    @Test
    @DisplayName("Only the periods asked for count, both ends included")
    void limitsToThePeriodRange() throws SQLException {
        for (String period : List.of("2026-03", "2026-04", "2027-03", "2027-04")) {
            UUID row = row(TENANT_A, employee, period, PayRunType.REGULAR, PayRunStatus.PAID);
            line(TENANT_A, row, "EARNING", "BASIC", "50000.0000", true);
        }

        assertThat(query(TENANT_A, employee, "2026-04", "2027-03"))
                .containsExactlyInAnyOrder("2026-04 REGULAR 50000.0000", "2027-03 REGULAR 50000.0000");
    }

    private List<String> query(UUID tenantId, UUID employeeId, String from, String to) {
        TenantContext.set(tenantId);
        try {
            return new TransactionTemplate(transactionManager)
                    .execute(status -> lineRepository.taxableEarningsByPeriod(tenantId, employeeId, from, to).stream()
                            .map(r -> r.period() + " " + r.runType() + " "
                                    + r.amount().setScale(4).toPlainString())
                            .toList());
        } finally {
            TenantContext.clear();
        }
    }

    /** A run of the period with one included row for the employee; returns the row's id. */
    private static UUID row(UUID tenantId, UUID employeeId, String period, PayRunType type, PayRunStatus status)
            throws SQLException {
        UUID runId = UUID.randomUUID();
        LocalDate start = YearMonth.parse(period).atDay(1);
        LocalDate end = YearMonth.parse(period).atEndOfMonth();
        PayRunTestSchema.execute(
                """
                INSERT INTO payroll.payrun (id, tenant_id, period, period_start, period_end, cutoff_date, pay_date,
                    paid_on, run_type, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?::date, ?, ?)
                """,
                runId,
                tenantId,
                period,
                start,
                end,
                end,
                end,
                status == PayRunStatus.PAID ? end.toString() : null,
                type.name(),
                status.name());
        UUID rowId = UUID.randomUUID();
        PayRunTestSchema.execute(
                "INSERT INTO payroll.employee_payrun (id, tenant_id, payrun_id, employee_id, inclusion_status)"
                        + " VALUES (?, ?, ?, ?, 'INCLUDED')",
                rowId,
                tenantId,
                runId,
                employeeId);
        return rowId;
    }

    private static void line(UUID tenantId, UUID rowId, String kind, String code, String amount, boolean taxable)
            throws SQLException {
        PayRunTestSchema.execute(
                """
                INSERT INTO payroll.employee_payrun_line (tenant_id, employee_payrun_id, payrun_id, line_kind, source,
                    component_code, component_name, amount, is_taxable, sort_order)
                SELECT ?, r.id, r.payrun_id, ?, 'STRUCTURE', ?, ?, ?, ?, 1
                FROM payroll.employee_payrun r WHERE r.id = ?
                """,
                tenantId,
                kind,
                code,
                code,
                new BigDecimal(amount),
                taxable,
                rowId);
    }
}
