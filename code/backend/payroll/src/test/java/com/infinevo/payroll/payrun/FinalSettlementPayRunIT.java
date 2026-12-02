package com.infinevo.payroll.payrun;

import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.infinevo.core.payinput.PayInputCommand;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputLockStage;
import com.infinevo.core.payinput.PayInputService;
import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.schedule.PayDayRule;
import com.infinevo.payroll.schedule.PayScheduleRequest;
import com.infinevo.payroll.schedule.PayScheduleService;
import com.infinevo.shared.money.Money;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-90.3 - the pay-run plumbing of a full and final settlement, against the real database:
 *
 * <ul>
 *   <li>without the salary, a {@code FINAL_SETTLEMENT} run pays only its inputs, each a line named by
 *       its label, with a tax-free line and a TDS line that the year-to-date readers count;
 *   <li>with the held salary, its structure, loss of pay and statutory lines equal, to the paisa, what
 *       the regular run computes for an identical employee who left on the same day;
 *   <li>the regular run skips an employee a {@link SalaryHold} reports, at creation and at lock;
 *   <li>{@link PayRunStatusChangedEvent} fires on approve, pay and cancel.
 * </ul>
 */
@SpringBootTest(classes = PayrollTestApp.class)
@Import(FinalSettlementPayRunIT.Probes.class)
class FinalSettlementPayRunIT extends AbstractIntegrationTest {

    private static final YearMonth JUNE = YearMonth.of(2026, 6);
    private static final YearMonth JULY = YearMonth.of(2026, 7);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 7, 15);

    /** A hold the test switches on per employee and month - the stand-in for the settlement module's bean. */
    static class TestSalaryHold implements SalaryHold {
        private final Set<String> held = ConcurrentHashMap.newKeySet();

        void hold(UUID tenantId, UUID employeeId, YearMonth period) {
            held.add(tenantId + "/" + employeeId + "/" + period);
        }

        void clear() {
            held.clear();
        }

        @Override
        public boolean isHeld(UUID tenantId, UUID employeeId, YearMonth period) {
            return held.contains(tenantId + "/" + employeeId + "/" + period);
        }
    }

    /** Collects every status event the context publishes. */
    static class StatusEvents {
        private final List<PayRunStatusChangedEvent> seen = new CopyOnWriteArrayList<>();

        @EventListener
        public void on(PayRunStatusChangedEvent event) {
            seen.add(event);
        }

        List<PayRunStatusChangedEvent> of(UUID payRunId) {
            return seen.stream().filter(e -> e.payRunId().equals(payRunId)).toList();
        }
    }

    @TestConfiguration
    static class Probes {
        @Bean
        TestSalaryHold testSalaryHold() {
            return new TestSalaryHold();
        }

        @Bean
        StatusEvents statusEvents() {
            return new StatusEvents();
        }
    }

    @Autowired
    private PayRunService payRunService;

    @Autowired
    private PayInputService payInputService;

    @Autowired
    private InProcessPayRunWorker worker;

    @Autowired
    private PayScheduleService scheduleService;

    @Autowired
    private EmployeePayRunLineRepository lineRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TestSalaryHold salaryHold;

    @Autowired
    private StatusEvents events;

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
        salaryHold.clear();
        events.seen.clear();
        TenantContext.set(TENANT_A);
        scheduleService.upsert(new PayScheduleRequest(
                List.of(1, 2, 3, 4, 5), PayDayRule.LAST_DAY_OF_PERIOD, null, 25, LocalDate.of(2026, 1, 1)));
    }

    @AfterEach
    void tearDown() {
        salaryHold.clear();
        TenantContext.clear();
    }

    @Test
    @DisplayName("Without salary: only the inputs are paid, one line per label; the tax-free line is not taxable and"
            + " the TDS line is counted by sumTaxLines; approve and pay publish their events")
    void settlementWithoutSalaryPaysOnlyItsInputs() throws SQLException {
        PayRunTestSchema.Catalogue catalogue = PayRunTestSchema.insertWorkedExampleCatalogue(TENANT_A);
        UUID leaver = PayRunTestSchema.insertWorkedExampleEmployee(TENANT_A, "L-01", catalogue);
        // Already marked TERMINATED, and with a date before the run's month: the regular rule would not
        // consider this employee for June at all. The settlement names them, so the run takes them.
        PayRunTestSchema.execute(
                "UPDATE core.employee SET status = 'TERMINATED', termination_date = DATE '2026-05-31' WHERE id = ?",
                leaver);
        LocalDate lastDay = LocalDate.of(2026, 6, 2);

        PayRunResponse run = payRunService.createFinalSettlement(leaver, lastDay, false, null, "Full and final");

        assertThat(run.runType()).isEqualTo(PayRunType.FINAL_SETTLEMENT);
        assertThat(run.status()).isEqualTo(PayRunStatus.DRAFT);
        assertThat(run.period()).isEqualTo("2026-06");
        assertThat(run.settlementLastDay()).isEqualTo(lastDay);
        assertThat(run.settlementIncludesSalary()).isFalse();
        assertThat(run.includedCount()).isEqualTo(1);
        assertThat(run.skippedCount()).isZero();
        assertThat(run.payDate()).isAfterOrEqualTo(lastDay);
        assertThat(run.notes()).isEqualTo("Full and final");

        List<PayRunSettlementInput> inputs = List.of(
                new PayRunSettlementInput(
                        PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("30000"), ref(run, "leave"), "Leave encashment"),
                new PayRunSettlementInput(
                        PayInputKind.EXEMPT_PAYOUT,
                        new BigDecimal("200000"),
                        ref(run, "grat"),
                        "Gratuity (tax-free part)"),
                new PayRunSettlementInput(
                        PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("10000"), ref(run, "notice"), "Notice pay"),
                new PayRunSettlementInput(
                        PayInputKind.AD_HOC_DEDUCTION, new BigDecimal("5000"), ref(run, "laptop"), "Laptop recovery"),
                new PayRunSettlementInput(
                        PayInputKind.TAX_DEDUCTION, new BigDecimal("12000"), ref(run, "tds"), "Final TDS"));
        assertThat(payRunService.addSettlementInputs(run.id(), inputs))
                .extracting(PayRunInputResponse::employeeId, PayRunInputResponse::result)
                .containsOnly(tuple(leaver, PayRunInputResponse.Result.RECORDED))
                .hasSize(5);
        // A retry writes nothing twice.
        assertThat(payRunService.addSettlementInputs(run.id(), inputs))
                .extracting(PayRunInputResponse::result)
                .containsOnly(PayRunInputResponse.Result.DUPLICATE);
        assertThat(PayRunTestSchema.countTaggedInputs(TENANT_A, run.id())).isEqualTo(5);
        // The same reference for a different amount is not a retry: refused, never a silent duplicate.
        assertThatThrownBy(() -> payRunService.addSettlementInputs(
                        run.id(),
                        List.of(new PayRunSettlementInput(
                                PayInputKind.ONE_TIME_PAYOUT,
                                new BigDecimal("31000"),
                                ref(run, "leave"),
                                "Leave encashment"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already used on this run");
        // The officer's off-cycle endpoint method does not reach a settlement run, and LOP days are no settlement line.
        assertThatThrownBy(() -> payRunService.addInputs(
                        run.id(),
                        List.of(new PayRunInputRequest(
                                leaver, PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("1"), "x"))))
                .isInstanceOf(NotAnOffCycleRunException.class);
        assertThatThrownBy(() -> payRunService.addSettlementInputs(
                        run.id(),
                        List.of(new PayRunSettlementInput(
                                PayInputKind.LOP_DAYS, new BigDecimal("1"), ref(run, "lop"), null))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LOP_DAYS");
        assertThat(PayRunTestSchema.countTaggedInputs(TENANT_A, run.id())).isEqualTo(5);

        payRunService.lock(run.id());
        // Its own inputs are locked, never the month.
        assertThat(PayRunTestSchema.countRunLocks(TENANT_A, run.id())).isEqualTo(1);
        assertThat(PayRunTestSchema.countPeriodLocks(TENANT_A, "2026-06")).isZero();
        assertThatThrownBy(() -> payRunService.addSettlementInputs(
                        run.id(),
                        List.of(new PayRunSettlementInput(
                                PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("1"), ref(run, "late"), "Late"))))
                .isInstanceOf(IllegalStateException.class);

        PayRunResponse computed = worker.computeNow(run.id());

        assertThat(computed.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(computed.failureReason()).isNull();
        EmployeePayRunLinesResponse lines = payRunService.lines(run.id(), leaver);
        assertThat(lines.computationError()).isNull();
        assertThat(lines.lines())
                .extracting(
                        EmployeePayRunLineResponse::source,
                        EmployeePayRunLineResponse::lineKind,
                        EmployeePayRunLineResponse::componentCode,
                        EmployeePayRunLineResponse::componentName,
                        EmployeePayRunLineResponse::amount,
                        EmployeePayRunLineResponse::taxable)
                .containsExactlyInAnyOrder(
                        tuple(
                                LineSource.PAY_INPUT,
                                LineKind.EARNING,
                                "ONE_TIME_PAYOUT:LEAVE_ENCASHMENT",
                                "Leave encashment",
                                new BigDecimal("30000.0000"),
                                true),
                        tuple(
                                LineSource.PAY_INPUT,
                                LineKind.EARNING,
                                "EXEMPT_PAYOUT:GRATUITY_TAX_FREE_PART",
                                "Gratuity (tax-free part)",
                                new BigDecimal("200000.0000"),
                                false),
                        tuple(
                                LineSource.PAY_INPUT,
                                LineKind.EARNING,
                                "ONE_TIME_PAYOUT:NOTICE_PAY",
                                "Notice pay",
                                new BigDecimal("10000.0000"),
                                true),
                        tuple(
                                LineSource.PAY_INPUT,
                                LineKind.DEDUCTION,
                                "AD_HOC_DEDUCTION:LAPTOP_RECOVERY",
                                "Laptop recovery",
                                new BigDecimal("5000.0000"),
                                false),
                        tuple(
                                LineSource.TAX,
                                LineKind.DEDUCTION,
                                "TDS",
                                "Tax deducted at source",
                                new BigDecimal("12000.0000"),
                                false));
        assertThat(computed.totalGross()).isEqualByComparingTo("240000");
        assertThat(computed.totalDeductions()).isEqualByComparingTo("17000");
        assertThat(computed.totalNetPay()).isEqualByComparingTo("223000");
        // No days are priced, so no policy stands behind the figure - as on an off-cycle run.
        assertThat(PayRunTestSchema.stamps(TENANT_A, run.id())).singleElement().satisfies(row -> {
            assertThat(row.computationError()).isNull();
            assertThat(row.unstamped()).isTrue();
        });
        // The run's page still names the leaver, who is outside the month's "employed between" read.
        assertThat(payRunService
                        .employees(run.id(), InclusionStatus.INCLUDED, PageRequest.of(0, 10))
                        .getContent())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.employeeNumber()).isEqualTo("L-01");
                    assertThat(row.netPay()).isEqualByComparingTo("223000");
                    assertThat(row.paidDays()).isEqualByComparingTo("0");
                });

        // The TDS line is a TAX line like any other: year-to-date counts it as soon as the run is computed.
        assertThat(sumTaxLines(leaver, "2026-04", "2026-06", null)).isEqualByComparingTo("12000");
        assertThat(sumTaxLines(leaver, "2026-04", "2026-06", run.id())).isEqualByComparingTo("0");

        payRunService.approve(run.id());
        // Approving a settlement run does not close the month for everyone else.
        assertThat(payInputService.periodStage(JUNE)).isEmpty();
        PayRunResponse paid = payRunService.pay(run.id(), LocalDate.of(2026, 6, 30));

        assertThat(paid.status()).isEqualTo(PayRunStatus.PAID);
        assertThat(sumTaxLines(leaver, "2026-04", "2026-06", null)).isEqualByComparingTo("12000");
        // Form 16's reader: tax deducted per month in paid runs.
        List<PeriodTaxTotal> paidTax = new TransactionTemplate(transactionManager)
                .execute(status -> lineRepository.sumTaxLinesByPeriod(TENANT_A, leaver, "2026-04", "2027-03"));
        assertThat(paidTax).singleElement().satisfies(total -> {
            assertThat(total.getPeriod()).isEqualTo("2026-06");
            assertThat(total.getAmount()).isEqualByComparingTo("12000");
        });
        assertThat(events.of(run.id()))
                .containsExactly(
                        new PayRunStatusChangedEvent(
                                TENANT_A,
                                run.id(),
                                PayRunType.FINAL_SETTLEMENT,
                                PayRunStatus.COMPUTED,
                                PayRunStatus.APPROVED),
                        new PayRunStatusChangedEvent(
                                TENANT_A,
                                run.id(),
                                PayRunType.FINAL_SETTLEMENT,
                                PayRunStatus.APPROVED,
                                PayRunStatus.PAID));
    }

    @Test
    @DisplayName("Cancel publishes its event; a cancelled run's references stay taken, loudly; off-cycle and"
            + " regular runs never take the two settlement kinds")
    void cancelAndGuards() throws SQLException {
        UUID leaver = PayRunTestSchema.insertPayableEmployee(TENANT_A, "L-02");
        UUID noBank = PayRunTestSchema.insertEmployee(TENANT_A, "L-03", LocalDate.of(2025, 1, 1), "ACTIVE", null);

        PayRunResponse first =
                payRunService.createFinalSettlement(leaver, LAST_DAY, false, LocalDate.of(2026, 7, 20), null);
        assertThat(first.payDate()).isEqualTo(LocalDate.of(2026, 7, 20));
        payRunService.addSettlementInputs(
                first.id(),
                List.of(new PayRunSettlementInput(
                        PayInputKind.EXEMPT_PAYOUT, new BigDecimal("1000"), "settlement:abc:gratuity", "Gratuity")));

        PayRunResponse cancelled = payRunService.cancel(first.id());

        assertThat(cancelled.status()).isEqualTo(PayRunStatus.CANCELLED);
        assertThat(events.of(first.id()))
                .containsExactly(new PayRunStatusChangedEvent(
                        TENANT_A, first.id(), PayRunType.FINAL_SETTLEMENT, PayRunStatus.DRAFT, PayRunStatus.CANCELLED));

        // The settlement is approved again: a new run. A reference without the run in it is still held
        // by the cancelled run's row, and the ledger would call the new line a duplicate - so it is refused.
        PayRunResponse second = payRunService.createFinalSettlement(leaver, LAST_DAY, false, null, null);
        assertThatThrownBy(() -> payRunService.addSettlementInputs(
                        second.id(),
                        List.of(new PayRunSettlementInput(
                                PayInputKind.EXEMPT_PAYOUT,
                                new BigDecimal("1000"),
                                "settlement:abc:gratuity",
                                "Gratuity"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already used by another pay input");
        assertThat(PayRunTestSchema.countTaggedInputs(TENANT_A, second.id())).isZero();
        assertThat(payRunService.addSettlementInputs(
                        second.id(),
                        List.of(new PayRunSettlementInput(
                                PayInputKind.EXEMPT_PAYOUT,
                                new BigDecimal("1000"),
                                ref(second, "gratuity"),
                                "Gratuity"))))
                .extracting(PayRunInputResponse::result)
                .containsExactly(PayRunInputResponse.Result.RECORDED);

        // An off-cycle run refuses both settlement kinds with its usual validation error.
        PayRunResponse offCycle = payRunService.createOffCycle(LAST_DAY, List.of(leaver), "Bonus");
        for (PayInputKind kind : List.of(PayInputKind.EXEMPT_PAYOUT, PayInputKind.TAX_DEDUCTION)) {
            assertThatThrownBy(() -> payRunService.addInputs(
                            offCycle.id(),
                            List.of(new PayRunInputRequest(
                                    leaver, kind, new BigDecimal("100"), "k-" + kind.ordinal()))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("only a final settlement run");
        }
        assertThat(PayRunTestSchema.countTaggedInputs(TENANT_A, offCycle.id())).isZero();
        // Settlement inputs go on a settlement run only.
        assertThatThrownBy(() -> payRunService.addSettlementInputs(
                        offCycle.id(),
                        List.of(new PayRunSettlementInput(
                                PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("100"), ref(offCycle, "x"), "X"))))
                .isInstanceOf(IllegalStateException.class);

        // No bank section: the run exists with its one row skipped, and takes no inputs.
        PayRunResponse unpayable = payRunService.createFinalSettlement(noBank, LAST_DAY, false, null, null);
        assertThat(unpayable.includedCount()).isZero();
        assertThat(unpayable.skippedCount()).isEqualTo(1);
        assertThat(payRunService
                        .employees(unpayable.id(), InclusionStatus.SKIPPED, PageRequest.of(0, 10))
                        .getContent())
                .extracting(EmployeePayRunResponse::skipReason)
                .containsExactly(SkipReason.NO_BANK_DETAILS);
        assertThatThrownBy(() -> payRunService.addSettlementInputs(
                        unpayable.id(),
                        List.of(new PayRunSettlementInput(
                                PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("100"), ref(unpayable, "x"), "X"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no included employee");
        // With the salary and no salary version on the last working day: skipped, as a regular run would.
        PayRunResponse noSalary = payRunService.createFinalSettlement(
                PayRunTestSchema.insertEmployee(TENANT_A, "L-04", LocalDate.of(2025, 1, 1), "ACTIVE", null),
                LAST_DAY,
                true,
                null,
                null);
        assertThat(payRunService
                        .employees(noSalary.id(), InclusionStatus.SKIPPED, PageRequest.of(0, 10))
                        .getContent())
                .extracting(EmployeePayRunResponse::skipReason)
                .containsExactly(SkipReason.NO_SALARY);
        // Unknown employee, or a last working day before the joining date.
        assertThatThrownBy(() -> payRunService.createFinalSettlement(UUID.randomUUID(), LAST_DAY, false, null, null))
                .isInstanceOf(EmployeeNotInRunException.class);
        assertThatThrownBy(() ->
                        payRunService.createFinalSettlement(leaver, LocalDate.of(2024, 12, 31), false, null, null))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("With salary: structure, loss of pay, month inputs and statutory lines equal the regular run's for"
            + " an identical leaver; the regular run skips the held employee; the month is never locked or closed by"
            + " the settlement run")
    void settlementWithSalaryEqualsTheRegularRun() throws SQLException {
        UUID location = UUID.randomUUID();
        seedWorkLocation(location);
        seedStatutorySettings();
        UUID[] components = seedComponents();
        // Two identical employees. One left on 15 July and is paid by the regular run; the other is still
        // ACTIVE on the record, their July salary held for a settlement to the same last working day.
        UUID regularLeaver = seedStatutoryEmployee("S-01", location, "TERMINATED", LAST_DAY, components);
        UUID heldLeaver = seedStatutoryEmployee("S-02", location, "ACTIVE", null, components);
        // The same month-level entries for both: one day's loss of pay and a reimbursement.
        for (UUID employee : List.of(regularLeaver, heldLeaver)) {
            payInputService.record(new PayInputCommand(
                    employee, JULY, PayInputKind.LOP_DAYS, new BigDecimal("1"), null, "test", "lop-" + employee));
            payInputService.record(new PayInputCommand(
                    employee, JULY, PayInputKind.REIMBURSEMENT, null, Money.of("500"), "test", "reimb-" + employee));
        }
        salaryHold.hold(TENANT_A, heldLeaver, JULY);

        PayRunResponse regular = payRunService.create(JULY);

        assertThat(regular.includedCount()).isEqualTo(1);
        assertThat(regular.skippedCount()).isEqualTo(1);
        assertThat(payRunService
                        .employees(regular.id(), InclusionStatus.SKIPPED, PageRequest.of(0, 10))
                        .getContent())
                .extracting(EmployeePayRunResponse::employeeId, EmployeePayRunResponse::skipReason)
                .containsExactly(tuple(heldLeaver, SkipReason.HELD_FOR_SETTLEMENT));
        // A DRAFT regular run has not taken anybody's salary yet.
        assertThat(payRunService.regularRunCoversEmployee(regularLeaver, JULY)).isFalse();
        payRunService.lock(regular.id());
        assertThat(worker.computeNow(regular.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(payRunService.regularRunCoversEmployee(regularLeaver, JULY)).isTrue();
        assertThat(payRunService.regularRunCoversEmployee(heldLeaver, JULY)).isFalse();
        assertThat(payRunService.regularRunCoversEmployee(regularLeaver, JUNE)).isFalse();
        List<EmployeePayRunLineResponse> regularLines =
                payRunService.lines(regular.id(), regularLeaver).lines();
        // The reference really is a pro-rated month with statutory lines, not an empty comparison.
        assertThat(regularLines)
                .extracting(EmployeePayRunLineResponse::componentCode)
                .contains("BASIC", "LOP", "REIMBURSEMENT", "EPF_EMPLOYEE", "EPS_EMPLOYER")
                // 14 paid days of 42,500 is under Karnataka's professional-tax slab: no PT this month.
                .doesNotContain("PROFESSIONAL_TAX");

        // The salary the regular run already carries cannot be paid again in a settlement run.
        assertThatThrownBy(() -> payRunService.createFinalSettlement(regularLeaver, LAST_DAY, true, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already includes employee");

        PayRunResponse settlement =
                payRunService.createFinalSettlement(heldLeaver, LAST_DAY, true, LocalDate.of(2026, 7, 31), "F&F");
        assertThat(settlement.settlementIncludesSalary()).isTrue();
        assertThat(settlement.settlementLastDay()).isEqualTo(LAST_DAY);
        assertThat(settlement.includedCount()).isEqualTo(1);
        // One salary, one settlement run.
        assertThatThrownBy(() -> payRunService.createFinalSettlement(heldLeaver, LAST_DAY, true, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already carries the salary");
        payRunService.addSettlementInputs(
                settlement.id(),
                List.of(
                        new PayRunSettlementInput(
                                PayInputKind.ONE_TIME_PAYOUT,
                                new BigDecimal("50000"),
                                ref(settlement, "leave"),
                                "Leave encashment"),
                        new PayRunSettlementInput(
                                PayInputKind.TAX_DEDUCTION, new BigDecimal("4000"), ref(settlement, "tds"), null)));
        payRunService.lock(settlement.id());
        // The month's lock is the regular run's, untouched: still one, still LOCKED.
        assertThat(PayRunTestSchema.countPeriodLocks(TENANT_A, "2026-07")).isEqualTo(1);
        assertThat(payInputService.periodStage(JULY)).contains(PayInputLockStage.LOCKED);

        PayRunResponse computed = worker.computeNow(settlement.id());

        assertThat(computed.status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(computed.failureReason()).isNull();
        List<EmployeePayRunLineResponse> settlementLines =
                payRunService.lines(settlement.id(), heldLeaver).lines();
        // Everything but the settlement's own lines is, line for line, what the regular run computed for
        // the employee who left the same day. That includes professional tax: the 50,000 of leave
        // encashment would lift the month over the slab, and it is not counted - no PT line here either.
        assertThat(settlementLines)
                .extracting(EmployeePayRunLineResponse::componentCode)
                .doesNotContain("PROFESSIONAL_TAX");
        assertThat(settlementLines.stream()
                        .filter(line -> !line.componentCode().contains(":") && line.source() != LineSource.TAX)
                        .map(FinalSettlementPayRunIT::figure)
                        .toList())
                .containsExactlyElementsOf(regularLines.stream()
                        .map(FinalSettlementPayRunIT::figure)
                        .toList());
        assertThat(settlementLines.stream()
                        .filter(line -> line.componentCode().contains(":") || line.source() == LineSource.TAX)
                        .toList())
                .extracting(
                        EmployeePayRunLineResponse::source,
                        EmployeePayRunLineResponse::lineKind,
                        EmployeePayRunLineResponse::componentCode,
                        EmployeePayRunLineResponse::componentName,
                        EmployeePayRunLineResponse::amount)
                .containsExactly(
                        tuple(
                                LineSource.PAY_INPUT,
                                LineKind.EARNING,
                                "ONE_TIME_PAYOUT:LEAVE_ENCASHMENT",
                                "Leave encashment",
                                new BigDecimal("50000.0000")),
                        tuple(
                                LineSource.TAX,
                                LineKind.DEDUCTION,
                                "TDS",
                                "Tax deducted at source",
                                new BigDecimal("4000.0000")));
        // The same day figures and the same policy stamp as the regular run's row.
        EmployeePayRunResponse regularRow = payRunService
                .employees(regular.id(), InclusionStatus.INCLUDED, PageRequest.of(0, 10))
                .getContent()
                .get(0);
        EmployeePayRunResponse settlementRow = payRunService
                .employees(settlement.id(), InclusionStatus.INCLUDED, PageRequest.of(0, 10))
                .getContent()
                .get(0);
        assertThat(settlementRow.lopDays()).isEqualByComparingTo(regularRow.lopDays());
        assertThat(settlementRow.unpaidDays()).isEqualByComparingTo(regularRow.unpaidDays());
        assertThat(settlementRow.paidDays()).isEqualByComparingTo(regularRow.paidDays());
        assertThat(settlementRow.unpaidDays()).isEqualByComparingTo("17");
        assertThat(settlementRow.netPay())
                .isEqualByComparingTo(regularRow.netPay().add(new BigDecimal("46000")));
        assertThat(PayRunTestSchema.stamps(TENANT_A, settlement.id()))
                .singleElement()
                .satisfies(row -> assertThat(row.unstamped()).isFalse());
        assertThat(sumTaxLines(heldLeaver, "2026-04", "2026-07", null)).isEqualByComparingTo("4000");

        // A month-level entry for the leaver after the compute: the settlement run read the month's
        // entries, so it is told to compute again - approval is refused until it has.
        payInputService.record(new PayInputCommand(
                heldLeaver, JULY, PayInputKind.REIMBURSEMENT, null, Money.of("250"), "test", "late-" + heldLeaver));
        assertThat(payRunService.get(settlement.id()).inputsSinceCompute()).isEqualTo(1L);
        assertThatThrownBy(() -> payRunService.approve(settlement.id()))
                .isInstanceOf(PayRunInputsChangedException.class);
        assertThat(worker.computeNow(settlement.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        assertThat(payRunService.lines(settlement.id(), heldLeaver).lines())
                .filteredOn(line -> line.componentCode().equals("REIMBURSEMENT"))
                .singleElement()
                .satisfies(line -> assertThat(line.amount()).isEqualByComparingTo("750"));

        payRunService.approve(settlement.id());
        // Approving the settlement run does not close July: the regular run is still only computed.
        assertThat(payInputService.periodStage(JULY)).contains(PayInputLockStage.LOCKED);
        payRunService.pay(settlement.id(), LocalDate.of(2026, 7, 31));
        assertThat(events.of(settlement.id()))
                .extracting(
                        PayRunStatusChangedEvent::type, PayRunStatusChangedEvent::from, PayRunStatusChangedEvent::to)
                .containsExactly(
                        tuple(PayRunType.FINAL_SETTLEMENT, PayRunStatus.COMPUTED, PayRunStatus.APPROVED),
                        tuple(PayRunType.FINAL_SETTLEMENT, PayRunStatus.APPROVED, PayRunStatus.PAID));
        // The regular run's own lifecycle publishes too, with its type. (It is computed again first: the
        // late entry above is a July entry, and D-144 asks the same of the regular run.)
        assertThat(worker.computeNow(regular.id()).status()).isEqualTo(PayRunStatus.COMPUTED);
        payRunService.approve(regular.id());
        assertThat(events.of(regular.id()))
                .extracting(PayRunStatusChangedEvent::type, PayRunStatusChangedEvent::to)
                .containsExactly(tuple(PayRunType.REGULAR, PayRunStatus.APPROVED));
        assertThat(payInputService.periodStage(JULY)).contains(PayInputLockStage.CLOSED);
    }

    @Test
    @DisplayName("A salary put on hold after the regular run was created: locking the run moves the employee to"
            + " SKIPPED HELD_FOR_SETTLEMENT, so the month is not paid twice")
    void holdAfterDraftIsAppliedAtLock() throws SQLException {
        UUID stays = PayRunTestSchema.insertPayableEmployee(TENANT_A, "H-01");
        UUID leaves = PayRunTestSchema.insertPayableEmployee(TENANT_A, "H-02");

        PayRunResponse draft = payRunService.create(JULY);
        assertThat(draft.includedCount()).isEqualTo(2);
        assertThat(draft.skippedCount()).isZero();

        salaryHold.hold(TENANT_A, leaves, JULY);
        PayRunResponse locked = payRunService.lock(draft.id());

        assertThat(locked.status()).isEqualTo(PayRunStatus.LOCKED);
        assertThat(locked.includedCount()).isEqualTo(1);
        assertThat(locked.skippedCount()).isEqualTo(1);
        assertThat(payRunService
                        .employees(draft.id(), InclusionStatus.SKIPPED, PageRequest.of(0, 10))
                        .getContent())
                .extracting(
                        EmployeePayRunResponse::employeeId,
                        EmployeePayRunResponse::skipReason,
                        EmployeePayRunResponse::salaryVersionId)
                .containsExactly(tuple(leaves, SkipReason.HELD_FOR_SETTLEMENT, null));
        assertThat(payRunService
                        .employees(draft.id(), InclusionStatus.INCLUDED, PageRequest.of(0, 10))
                        .getContent())
                .extracting(EmployeePayRunResponse::employeeId)
                .containsExactly(stays);
        // The held employee's salary is free for the settlement run; the other's is taken.
        assertThat(payRunService.regularRunCoversEmployee(leaves, JULY)).isFalse();
        assertThat(payRunService.regularRunCoversEmployee(stays, JULY)).isTrue();
        // A hold for another month changes nothing in this one.
        assertThat(payRunService.get(draft.id()).includedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Inside the caller's transaction: the run and its inputs commit with it - even when the leaver has"
            + " no salary version - and roll back with it")
    void joinsTheCallersTransaction() throws SQLException {
        // No salary version: the inclusion rule's "no salary" signal is thrown and caught on the way, and
        // must not poison the caller's transaction.
        UUID leaver = PayRunTestSchema.insertEmployee(TENANT_A, "T-01", LocalDate.of(2025, 1, 1), "ACTIVE", null);
        PayRunTestSchema.insertBank(TENANT_A, leaver);
        TransactionTemplate callerTransaction = new TransactionTemplate(transactionManager);

        UUID committed = callerTransaction.execute(status -> {
            PayRunResponse run = payRunService.createFinalSettlement(leaver, LAST_DAY, false, null, null);
            PayRunSettlementInput line = new PayRunSettlementInput(
                    PayInputKind.EXEMPT_PAYOUT, new BigDecimal("75000"), ref(run, "gratuity"), "Gratuity");
            assertThat(payRunService.addSettlementInputs(run.id(), List.of(line)))
                    .extracting(PayRunInputResponse::result)
                    .containsExactly(PayRunInputResponse.Result.RECORDED);
            assertThat(payRunService.addSettlementInputs(run.id(), List.of(line)))
                    .extracting(PayRunInputResponse::result)
                    .containsExactly(PayRunInputResponse.Result.DUPLICATE);
            return run.id();
        });

        assertThat(payRunService.get(committed).includedCount()).isEqualTo(1);
        assertThat(PayRunTestSchema.countTaggedInputs(TENANT_A, committed)).isEqualTo(1);

        UUID[] rolledBack = new UUID[1];
        assertThatThrownBy(() -> callerTransaction.executeWithoutResult(status -> {
                    PayRunResponse run = payRunService.createFinalSettlement(leaver, LAST_DAY, false, null, null);
                    rolledBack[0] = run.id();
                    payRunService.addSettlementInputs(
                            run.id(),
                            List.of(new PayRunSettlementInput(
                                    PayInputKind.ONE_TIME_PAYOUT, new BigDecimal("100"), ref(run, "x"), "X")));
                    throw new IllegalStateException("the settlement's approval failed after the run was made");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("approval failed");

        assertThat(rolledBack[0]).isNotNull();
        assertThatThrownBy(() -> payRunService.get(rolledBack[0])).isInstanceOf(PayRunNotFoundException.class);
        assertThat(PayRunTestSchema.countTaggedInputs(TENANT_A, rolledBack[0])).isZero();
    }

    private static String ref(PayRunResponse run, String line) {
        return "fnf:" + run.id() + ":" + line;
    }

    /** What must be equal between the two runs: everything about a line but its ids and its position. */
    private static List<Object> figure(EmployeePayRunLineResponse line) {
        return List.of(
                line.source(),
                line.lineKind(),
                line.componentCode(),
                line.componentName(),
                line.amount(),
                line.taxable());
    }

    private BigDecimal sumTaxLines(UUID employeeId, String from, String to, UUID excludingRun) {
        return new TransactionTemplate(transactionManager)
                .execute(status -> lineRepository.sumTaxLines(TENANT_A, employeeId, from, to, excludingRun));
    }

    private static void seedWorkLocation(UUID locationId) throws SQLException {
        PayRunTestSchema.execute(
                "INSERT INTO core.work_location (id, tenant_id, code, name, state_code, is_active)"
                        + " VALUES (?, ?, 'BLR-FNF', 'Bengaluru', 'KA', true)",
                locationId,
                TENANT_A);
    }

    private static void seedStatutorySettings() throws SQLException {
        PayRunTestSchema.execute(
                """
                INSERT INTO payroll.epf_setting
                    (id, tenant_id, is_enabled, wage_ceiling, restrict_employee_to_ceiling, restrict_employer_to_ceiling,
                     employee_rate, employer_rate, eps_rate, edli_rate, admin_charge_rate, eps_senior_age,
                     consider_earned_wage, prorate_restricted_wage, include_edli_in_structure,
                     include_admin_in_structure)
                VALUES (gen_random_uuid(), ?, true, 15000.0000, true, true, 12.0000, 12.0000, 8.3300, 0.5000, 0.5000, 58,
                        true, false, true, true)
                """,
                TENANT_A);
        PayRunTestSchema.execute(
                """
                INSERT INTO payroll.esi_setting
                    (id, tenant_id, is_enabled, wage_ceiling, employee_rate, employer_rate)
                VALUES (gen_random_uuid(), ?, true, 21000.0000, 0.7500, 3.2500)
                """,
                TENANT_A);
    }

    /** Basic, HRA and special allowance, all pro-rata, so a part month is priced. */
    private static UUID[] seedComponents() throws SQLException {
        UUID[] components = {
            PayRunTestSchema.insertEarningComponent(TENANT_A, "BASIC", "Basic", false, true, false),
            PayRunTestSchema.insertEarningComponent(TENANT_A, "HRA", "House Rent Allowance", false, true, false),
            PayRunTestSchema.insertEarningComponent(TENANT_A, "SPECIAL", "Special Allowance", false, true, false)
        };
        PayRunTestSchema.markWorkedExampleProRata(TENANT_A);
        return components;
    }

    /** An employee on 25,000 + 10,000 + 7,500 with PF, EPS, ESI and PT switched on, as {@code PayRunStatutoryIT}'s. */
    private static UUID seedStatutoryEmployee(
            String number, UUID locationId, String status, LocalDate terminated, UUID[] components)
            throws SQLException {
        UUID employee = UUID.randomUUID();
        PayRunTestSchema.execute(
                """
                INSERT INTO core.employee
                    (id, tenant_id, employee_number, first_name, last_name, gender, date_of_joining, status,
                     termination_date, work_location_id, created_by, updated_by)
                VALUES (?, ?, ?, 'Test', 'Leaver', 'MALE', DATE '2023-04-01', ?, ?, ?, 'test', 'test')
                """,
                employee,
                TENANT_A,
                number,
                status,
                terminated,
                locationId);
        PayRunTestSchema.insertBank(TENANT_A, employee);
        PayRunTestSchema.execute(
                """
                INSERT INTO payroll.employee_statutory_profile
                    (id, tenant_id, employee_id, is_eligible_for_pf, is_eligible_for_eps, is_eligible_for_esi,
                     is_eligible_for_pt, contributes_eps_on_higher_wages)
                VALUES (gen_random_uuid(), ?, ?, true, true, true, true, false)
                """,
                TENANT_A,
                employee);
        UUID ctc = PayRunTestSchema.insertSalary(TENANT_A, employee, LocalDate.of(2025, 1, 1));
        PayRunTestSchema.insertStructureLine("employee_earning", TENANT_A, ctc, components[0], "25000.0000", null);
        PayRunTestSchema.insertStructureLine("employee_earning", TENANT_A, ctc, components[1], "10000.0000", null);
        PayRunTestSchema.insertStructureLine("employee_earning", TENANT_A, ctc, components[2], "7500.0000", null);
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        INSERT INTO payroll.ctc_epf_component
                            (id, tenant_id, ctc_structure_id, component_code, share, wage_base, rate, monthly_amount, annual_amount, is_included_in_ctc)
                        VALUES
                            (gen_random_uuid(), ?, ?, 'EPF_EMPLOYEE', 'EMPLOYEE', 15000.0000, 12.0000, 1800.0000, 21600.0000, false),
                            (gen_random_uuid(), ?, ?, 'EPS_EMPLOYER', 'EMPLOYER', 15000.0000, 8.3300, 1249.5000, 14994.0000, true),
                            (gen_random_uuid(), ?, ?, 'EPF_EMPLOYER', 'EMPLOYER', 15000.0000, 3.6700, 550.5000, 6606.0000, true),
                            (gen_random_uuid(), ?, ?, 'EDLI', 'EMPLOYER', 15000.0000, 0.5000, 75.0000, 900.0000, true),
                            (gen_random_uuid(), ?, ?, 'EPF_ADMIN', 'EMPLOYER', 15000.0000, 0.5000, 75.0000, 900.0000, true)
                        """)) {
            for (int i = 0; i < 5; i++) {
                ps.setObject(1 + i * 2, TENANT_A);
                ps.setObject(2 + i * 2, ctc);
            }
            ps.executeUpdate();
        }
        return employee;
    }
}
