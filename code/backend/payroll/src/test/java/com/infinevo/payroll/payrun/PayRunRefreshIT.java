package com.infinevo.payroll.payrun;

import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.schedule.PayDayRule;
import com.infinevo.payroll.schedule.PayScheduleRequest;
import com.infinevo.payroll.schedule.PayScheduleService;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * W-114.34 — "Update this run" on a computed run: a person no longer employed in the month leaves the
 * run, and a person now skipped keeps no figure or line from the earlier compute; the run computes.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class PayRunRefreshIT extends AbstractIntegrationTest {

    private static final YearMonth JULY = YearMonth.of(2026, 7);

    @Autowired
    private PayRunService payRunService;

    @Autowired
    private InProcessPayRunWorker worker;

    @Autowired
    private PayScheduleService scheduleService;

    @Autowired
    private PayRunComparisonService comparisonService;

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
        TenantContext.set(TENANT_A);
        scheduleService.upsert(new PayScheduleRequest(
                List.of(1, 2, 3, 4, 5), PayDayRule.LAST_DAY_OF_PERIOD, null, 25, LocalDate.of(2026, 1, 1)));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Leaver dated before the month is removed, no-bank row is skipped with no lines; run computes")
    void refreshRemovesLeaverAndClearsSkippedRow() throws SQLException {
        PayRunTestSchema.Catalogue catalogue = PayRunTestSchema.insertWorkedExampleCatalogue(TENANT_A);
        UUID stays = PayRunTestSchema.insertWorkedExampleEmployee(TENANT_A, "R-01", catalogue);
        UUID leaver = PayRunTestSchema.insertWorkedExampleEmployee(TENANT_A, "R-02", catalogue);
        UUID noBank = PayRunTestSchema.insertWorkedExampleEmployee(TENANT_A, "R-03", catalogue);
        PayRunResponse run = payRunService.create(JULY);
        payRunService.lock(run.id());
        PayRunResponse computed = worker.computeNow(run.id());
        assertThat(computed.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(computed.includedCount()).isEqualTo(3);

        PayRunTestSchema.execute(
                "UPDATE core.employee SET status = 'TERMINATED', termination_date = ? WHERE id = ?",
                LocalDate.of(2026, 6, 30),
                leaver);
        PayRunTestSchema.execute("DELETE FROM core.employee_bank WHERE employee_id = ?", noBank);

        PayRunResponse refreshed = worker.refreshNow(run.id());

        assertThat(refreshed.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(refreshed.includedCount()).isEqualTo(1);
        assertThat(refreshed.skippedCount()).isEqualTo(1);
        List<EmployeePayRunResponse> rows = payRunService
                .employees(run.id(), null, PageRequest.of(0, 50, Sort.by("createdAt", "id")))
                .getContent();
        assertThat(rows).extracting(EmployeePayRunResponse::employeeId).containsExactlyInAnyOrder(stays, noBank);
        EmployeePayRunResponse skipped = rows.stream()
                .filter(r -> r.employeeId().equals(noBank))
                .findFirst()
                .orElseThrow();
        assertThat(skipped.inclusionStatus()).isEqualTo(InclusionStatus.SKIPPED);
        assertThat(skipped.skipReason()).isEqualTo(SkipReason.NO_BANK_DETAILS);
        assertThat(skipped.netPay()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(payRunService.lines(run.id(), noBank).lines()).isEmpty();

        // W-114.36: "What changed?" against the previous compute names both people who dropped out.
        PayRunComparisonResponse changes =
                comparisonService.compare(run.id(), PayRunComparisonService.CompareWith.PREVIOUS_COMPUTE);
        assertThat(changes.removed())
                .extracting(PayRunComparisonResponse.EmployeeRef::employeeNumber)
                .containsExactlyInAnyOrder("R-02", "R-03");
        assertThat(changes.added()).isEmpty();
    }
}
