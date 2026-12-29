package com.infinevo.payroll.payrun;

import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.schedule.PayDayRule;
import com.infinevo.payroll.schedule.PayScheduleRequest;
import com.infinevo.payroll.schedule.PayScheduleService;
import com.infinevo.payroll.taxcalc.recalc.RecalcTestPool;
import com.infinevo.payroll.taxcalc.recalc.event.TaxablePayChangedEvent;
import com.infinevo.payroll.taxdeclaration.TaxDeclarationTestSchema;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

/**
 * W-128.2: approving a run, and computing an off-cycle one, recalculates tax once for each employee the run
 * pays. None of the three has a declaration, so the stored trigger is SALARY_DEFAULT (W-33.3's rule for them)
 * and the TDS record's note says what changed.
 */
@SpringBootTest(classes = PayrollTestApp.class)
@RecordApplicationEvents
class PayRunApproveRecalcIT extends AbstractIntegrationTest {

    private static final YearMonth JULY = YearMonth.of(2026, 7);

    @Autowired
    private PayRunService payRunService;

    @Autowired
    private InProcessPayRunWorker worker;

    @Autowired
    private PayScheduleService scheduleService;

    @Autowired
    private ApplicationEvents events;

    @TestBean(name = "taxRecalc", methodName = "pooledTaxRecalc")
    private Executor taxRecalc;

    private static ThreadPoolTaskExecutor pool;

    private List<UUID> employees;

    static Executor pooledTaxRecalc() {
        pool = RecalcTestPool.create("tax-recalc-payrun-");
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
        PayRunTestSchema.clean();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        PayRunTestSchema.clean();
        TenantContext.set(TENANT_A);
        scheduleService.upsert(new PayScheduleRequest(
                List.of(1, 2, 3, 4, 5), PayDayRule.LAST_DAY_OF_PERIOD, null, 25, LocalDate.of(2026, 1, 1)));
        PayRunTestSchema.Catalogue catalogue = PayRunTestSchema.insertWorkedExampleCatalogue(TENANT_A);
        employees = List.of(
                PayRunTestSchema.insertWorkedExampleEmployee(TENANT_A, "R-01", catalogue),
                PayRunTestSchema.insertWorkedExampleEmployee(TENANT_A, "R-02", catalogue),
                PayRunTestSchema.insertWorkedExampleEmployee(TENANT_A, "R-03", catalogue));
    }

    @AfterEach
    void tearDown() {
        RecalcTestPool.awaitIdle(pool);
        TenantContext.clear();
    }

    @Test
    @DisplayName("Approving a run of three employees: three events, three computation rows; computing it: none")
    void approveRecalculatesEveryIncludedEmployee() throws SQLException {
        PayRunResponse run = payRunService.create(JULY);
        payRunService.lock(run.id());
        assertThat(worker.computeNow(run.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        RecalcTestPool.awaitIdle(pool);
        assertThat(published()).as("a regular run waits for approval").isEmpty();
        assertThat(computedFor()).isEmpty();

        payRunService.approve(run.id());
        RecalcTestPool.awaitIdle(pool);

        assertEventPerEmployee(employees, "2026-07 regular run approved");
        assertThat(computedFor()).containsExactlyInAnyOrderElementsOf(employees);
        assertThat(activeNotes()).hasSize(3).allSatisfy(note -> assertThat(note)
                .endsWith(" 2026-07 regular run approved"));
    }

    @Test
    @DisplayName("Computing an off-cycle run recalculates the employees it names, and approving it does again")
    void offCycleComputeRecalculates() throws SQLException {
        List<UUID> named = employees.subList(0, 2);
        PayRunResponse run = payRunService.createOffCycle(LocalDate.of(2026, 7, 15), named, "Bonus");
        payRunService.addInputs(
                run.id(),
                List.of(
                        new PayRunInputRequest(
                                named.get(0), PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("10000"), "r-1"),
                        new PayRunInputRequest(
                                named.get(1), PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("20000"), "r-2")));
        payRunService.lock(run.id());
        assertThat(published()).isEmpty();

        assertThat(worker.computeNow(run.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        RecalcTestPool.awaitIdle(pool);

        assertEventPerEmployee(named, "2026-07 off cycle run computed");
        assertThat(computedFor()).containsExactlyInAnyOrderElementsOf(named);

        payRunService.approve(run.id());
        RecalcTestPool.awaitIdle(pool);
        assertThat(published()).hasSize(4);
        assertThat(computedFor()).hasSize(4);
    }

    private List<TaxablePayChangedEvent> published() {
        return events.stream(TaxablePayChangedEvent.class).toList();
    }

    private void assertEventPerEmployee(List<UUID> expected, String reason) {
        assertThat(published())
                .containsExactlyInAnyOrderElementsOf(expected.stream()
                        .map(id -> new TaxablePayChangedEvent(TENANT_A, id, JULY.atDay(1), reason))
                        .toList());
    }

    /** The employee of every FY 2026-27 computation row, one entry per row. */
    private static List<UUID> computedFor() throws SQLException {
        return query(
                "SELECT employee_id FROM payroll.tax_computation WHERE tenant_id = ? AND financial_year = '2026-2027'",
                UUID.class);
    }

    private static List<String> activeNotes() throws SQLException {
        return query(
                "SELECT note FROM payroll.employee_tds WHERE tenant_id = ? AND financial_year = '2026-2027'"
                        + " AND is_active",
                String.class);
    }

    private static <T> List<T> query(String sql, Class<T> type) throws SQLException {
        List<T> values = new ArrayList<>();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, TENANT_A);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    values.add(rs.getObject(1, type));
                }
            }
        }
        return values;
    }
}
