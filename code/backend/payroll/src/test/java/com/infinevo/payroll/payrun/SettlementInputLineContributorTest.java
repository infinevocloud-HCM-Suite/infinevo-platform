package com.infinevo.payroll.payrun;

import static com.infinevo.payroll.payrun.StructureFixtures.JULY;
import static com.infinevo.payroll.payrun.StructureFixtures.TENANT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.infinevo.core.lop.LopRounding;
import com.infinevo.core.lop.WorkingDayBasisResponse;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputResponse;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-90.3 — a {@code FINAL_SETTLEMENT} run's contributors: the tagged inputs become one line per
 * label, tax-free and TDS lines carry the right flags, month-level inputs stay with the
 * {@code PAY_INPUT} contributor, and structure and loss of pay follow the salary flag.
 */
class SettlementInputLineContributorTest {

    private static final UUID RUN = UUID.randomUUID();

    private final SettlementInputLineContributor settlement = new SettlementInputLineContributor();
    private final PayInputLineContributor payInput = new PayInputLineContributor();

    @Test
    @DisplayName("Each labelled input is its own line: side and tax flag from the kind, name from the label")
    void oneLinePerLabel() {
        PayRunEmployeeContext ctx = settlementContext(
                false,
                List.of(
                        tagged(PayInputKind.ONE_TIME_PAYOUT, "30000", "Leave encashment", 1),
                        tagged(PayInputKind.EXEMPT_PAYOUT, "200000", "Gratuity (tax-free part)", 2),
                        tagged(PayInputKind.ONE_TIME_PAYOUT, "10000", "Notice pay", 3),
                        tagged(PayInputKind.REIMBURSEMENT, "750", "Travel claim", 4),
                        tagged(PayInputKind.AD_HOC_DEDUCTION, "5000", "Laptop recovery", 5),
                        tagged(PayInputKind.TAX_DEDUCTION, "12000", "Final TDS", 6)));

        assertThat(settlement.contribute(ctx))
                .extracting(
                        PayLine::kind,
                        PayLine::source,
                        PayLine::componentCode,
                        PayLine::componentName,
                        l -> l.amount().raw(),
                        PayLine::taxable)
                .containsExactly(
                        tuple(
                                LineKind.EARNING,
                                LineSource.PAY_INPUT,
                                "ONE_TIME_PAYOUT:LEAVE_ENCASHMENT",
                                "Leave encashment",
                                new BigDecimal("30000.0000"),
                                true),
                        tuple(
                                LineKind.EARNING,
                                LineSource.PAY_INPUT,
                                "EXEMPT_PAYOUT:GRATUITY_TAX_FREE_PART",
                                "Gratuity (tax-free part)",
                                new BigDecimal("200000.0000"),
                                false),
                        tuple(
                                LineKind.EARNING,
                                LineSource.PAY_INPUT,
                                "ONE_TIME_PAYOUT:NOTICE_PAY",
                                "Notice pay",
                                new BigDecimal("10000.0000"),
                                true),
                        tuple(
                                LineKind.REIMBURSEMENT,
                                LineSource.PAY_INPUT,
                                "REIMBURSEMENT:TRAVEL_CLAIM",
                                "Travel claim",
                                new BigDecimal("750.0000"),
                                false),
                        tuple(
                                LineKind.DEDUCTION,
                                LineSource.PAY_INPUT,
                                "AD_HOC_DEDUCTION:LAPTOP_RECOVERY",
                                "Laptop recovery",
                                new BigDecimal("5000.0000"),
                                false),
                        // The TDS line is the one TaxLineContributor writes: source TAX, code TDS, its own name.
                        tuple(
                                LineKind.DEDUCTION,
                                LineSource.TAX,
                                "TDS",
                                "Tax deducted at source",
                                new BigDecimal("12000.0000"),
                                false));
        // The tagged inputs are not written a second time by the PAY_INPUT contributor.
        assertThat(payInput.contribute(ctx)).isEmpty();
    }

    @Test
    @DisplayName("Same kind and label is one line; no label falls back to the kind's name; all TDS inputs are one line")
    void groupingAndFallbacks() {
        PayRunEmployeeContext ctx = settlementContext(
                false,
                List.of(
                        tagged(PayInputKind.AD_HOC_DEDUCTION, "1000", "Loan recovery", 1),
                        tagged(PayInputKind.AD_HOC_DEDUCTION, "500", "  loan  recovery ", 2),
                        tagged(PayInputKind.ONE_TIME_PAYOUT, "700", null, 3),
                        tagged(PayInputKind.TAX_DEDUCTION, "100", "TDS on leave", 4),
                        tagged(PayInputKind.TAX_DEDUCTION, "200", null, 5)));

        assertThat(settlement.contribute(ctx))
                .extracting(PayLine::componentCode, PayLine::componentName, l -> l.amount()
                        .raw())
                .containsExactly(
                        tuple("AD_HOC_DEDUCTION:LOAN_RECOVERY", "Loan recovery", new BigDecimal("1500.0000")),
                        tuple("ONE_TIME_PAYOUT:SETTLEMENT", "One-time payout", new BigDecimal("700.0000")),
                        tuple("TDS", "Tax deducted at source", new BigDecimal("300.0000")));
    }

    @Test
    @DisplayName(
            "A reversal nets against the input it reverses whatever its own note; an orphan follows <KIND>_REVERSAL")
    void reversals() {
        PayInputResponse gratuity = tagged(PayInputKind.EXEMPT_PAYOUT, "200000", "Gratuity", 1);
        PayInputResponse recovery = tagged(PayInputKind.AD_HOC_DEDUCTION, "900", "Asset recovery", 2);
        PayRunEmployeeContext ctx = settlementContext(
                false,
                List.of(
                        gratuity,
                        recovery,
                        reversal(gratuity, "entered twice", 3),
                        reversal(recovery, "waived", 4),
                        // Reversals whose originals are not on this run: the net is on the other side.
                        reversalOf(UUID.randomUUID(), PayInputKind.AD_HOC_DEDUCTION, "400", 5),
                        reversalOf(UUID.randomUUID(), PayInputKind.TAX_DEDUCTION, "150", 6)));

        assertThat(settlement.contribute(ctx))
                .extracting(
                        PayLine::kind,
                        PayLine::source,
                        PayLine::componentCode,
                        PayLine::componentName,
                        l -> l.amount().raw(),
                        PayLine::taxable)
                .containsExactly(
                        tuple(
                                LineKind.EARNING,
                                LineSource.PAY_INPUT,
                                "AD_HOC_DEDUCTION:SETTLEMENT_REVERSAL",
                                "Ad-hoc deduction reversal",
                                new BigDecimal("400.0000"),
                                false),
                        tuple(
                                LineKind.EARNING,
                                LineSource.PAY_INPUT,
                                "TAX_DEDUCTION_REVERSAL",
                                "Tax deducted at source reversal",
                                new BigDecimal("150.0000"),
                                false));
    }

    @Test
    @DisplayName("Long labels fit the line table: code at most 64 characters with _REVERSAL, name at most 120")
    void longLabelsAreCut() {
        String label = "Recovery of the relocation allowance paid in advance, "
                .repeat(4)
                .strip();
        PayInputResponse original = tagged(PayInputKind.AD_HOC_DEDUCTION, "100", label, 1);
        PayLine line = settlement
                .contribute(settlementContext(false, List.of(original)))
                .get(0);
        PayLine reversed = settlement
                .contribute(settlementContext(
                        false, List.of(original, reversal(original, "x", 2), reversal(original, "y", 3))))
                .get(0);

        assertThat(line.componentCode()).startsWith("AD_HOC_DEDUCTION:RECOVERY_OF_THE_RELOCATION");
        assertThat(line.componentCode().length()).isLessThanOrEqualTo(64 - "_REVERSAL".length());
        assertThat(line.componentName().length()).isLessThanOrEqualTo(111);
        assertThat(reversed.componentCode()).endsWith("_REVERSAL");
        assertThat(reversed.componentCode().length()).isLessThanOrEqualTo(64);
        assertThat(reversed.componentName().length()).isLessThanOrEqualTo(120);
        assertThat(SettlementInputLineContributor.labelCode("  -- ")).isEqualTo("SETTLEMENT");
    }

    @Test
    @DisplayName(
            "With the held salary: month-level inputs are PAY_INPUT lines as on a regular run, tagged ones settlement lines")
    void monthLevelAndTaggedAreSplit() {
        PayRunEmployeeContext ctx = settlementContext(
                true,
                List.of(
                        LopFixtures.input(PayInputKind.REIMBURSEMENT, null, "300"),
                        LopFixtures.input(PayInputKind.ONE_TIME_PAYOUT, null, "2000"),
                        LopFixtures.input(PayInputKind.LOP_DAYS, "2", null),
                        tagged(PayInputKind.ONE_TIME_PAYOUT, "30000", "Leave encashment", 1),
                        tagged(PayInputKind.REIMBURSEMENT, "750", null, 2)));

        assertThat(ctx.paysSalary()).isTrue();
        assertThat(payInput.contribute(ctx))
                .extracting(PayLine::componentCode, l -> l.amount().raw())
                .containsExactly(
                        tuple("ONE_TIME_PAYOUT", new BigDecimal("2000.0000")),
                        tuple("REIMBURSEMENT", new BigDecimal("300.0000")));
        assertThat(settlement.contribute(ctx))
                .extracting(PayLine::componentCode, l -> l.amount().raw())
                .containsExactly(
                        tuple("ONE_TIME_PAYOUT:LEAVE_ENCASHMENT", new BigDecimal("30000.0000")),
                        tuple("REIMBURSEMENT:SETTLEMENT", new BigDecimal("750.0000")));
    }

    @Test
    @DisplayName("Nothing on a regular or an off-cycle run, whatever the inputs carry")
    void otherRunTypesAreUntouched() {
        List<PayInputResponse> inputs = List.of(tagged(PayInputKind.ONE_TIME_PAYOUT, "30000", "Leave encashment", 1));

        assertThat(settlement.contribute(context(PayRunType.OFF_CYCLE, false, inputs)))
                .isEmpty();
        assertThat(settlement.contribute(context(PayRunType.REGULAR, true, inputs)))
                .isEmpty();
        // Off-cycle keeps its one line per kind, named as ever - the label is a settlement matter.
        assertThat(payInput.contribute(context(PayRunType.OFF_CYCLE, false, inputs)))
                .extracting(PayLine::componentCode, PayLine::componentName)
                .containsExactly(tuple("ONE_TIME_PAYOUT", "One-time payout"));
    }

    @Test
    @DisplayName("PAY_INPUT maps EXEMPT_PAYOUT to a non-taxable earning and TAX_DEDUCTION to the TDS line")
    void payInputContributorKnowsTheTwoKinds() {
        PayRunEmployeeContext ctx = context(
                PayRunType.OFF_CYCLE,
                false,
                List.of(
                        LopFixtures.input(PayInputKind.EXEMPT_PAYOUT, null, "1000"),
                        LopFixtures.input(PayInputKind.TAX_DEDUCTION, null, "50")));

        assertThat(payInput.contribute(ctx))
                .extracting(
                        PayLine::kind,
                        PayLine::source,
                        PayLine::componentCode,
                        PayLine::componentName,
                        PayLine::taxable)
                .containsExactly(
                        tuple(LineKind.EARNING, LineSource.PAY_INPUT, "EXEMPT_PAYOUT", "Tax-exempt payout", false),
                        tuple(LineKind.DEDUCTION, LineSource.TAX, "TDS", "Tax deducted at source", false));

        PayInputResponse exempt = LopFixtures.input(PayInputKind.EXEMPT_PAYOUT, null, "1000", UUID.randomUUID());
        PayInputResponse tax = LopFixtures.input(PayInputKind.TAX_DEDUCTION, null, "50", UUID.randomUUID());
        assertThat(payInput.contribute(context(PayRunType.OFF_CYCLE, false, List.of(exempt, tax))))
                .extracting(PayLine::kind, PayLine::source, PayLine::componentCode, PayLine::taxable)
                .containsExactly(
                        tuple(LineKind.DEDUCTION, LineSource.PAY_INPUT, "EXEMPT_PAYOUT_REVERSAL", false),
                        tuple(LineKind.EARNING, LineSource.PAY_INPUT, "TAX_DEDUCTION_REVERSAL", false));
    }

    @Test
    @DisplayName("Structure and loss of pay: nothing without the salary, computed with it")
    void structureAndLopFollowTheSalaryFlag() {
        EarningRepository earnings = mock(EarningRepository.class);
        StructureLineContributor structure = new StructureLineContributor(earnings);
        LopLineContributor lop = new LopLineContributor();
        UUID basic = UUID.randomUUID();
        List<PayLine> prior = List.of(LopFixtures.structure(LineKind.EARNING, basic, "BASIC", "31000.0000"));

        PayRunEmployeeContext without =
                context(PayRunType.FINAL_SETTLEMENT, false, List.of()).withPriorLines(prior);
        assertThat(without.paysSalary()).isFalse();
        assertThat(structure.contribute(without)).isEmpty();
        assertThat(lop.contribute(without)).isEmpty();
        verifyNoInteractions(earnings);

        // 16 of 31 days outside the employment (last working day the 15th): Basic loses 16,000.
        PayRunEmployeeContext with = new PayRunEmployeeContext(
                TENANT,
                RUN,
                UUID.randomUUID(),
                JULY,
                JULY.atDay(1),
                JULY.atEndOfMonth(),
                // Still ACTIVE on the record: the days came from the run's last working day.
                LopFixtures.employee(LocalDate.of(2025, 1, 1), null),
                version(),
                new WorkingDayBasisResponse(
                        new BigDecimal("31"), new BigDecimal("31"), UUID.randomUUID(), LopRounding.HALF_UP_2),
                LopRounding.HALF_UP_2,
                List.of(),
                PayRunDays.of(new BigDecimal("31"), BigDecimal.ZERO, new BigDecimal("16")),
                Set.of(basic),
                prior,
                PayRunType.FINAL_SETTLEMENT);
        assertThat(with.paysSalary()).isTrue();
        assertThat(lop.contribute(with))
                .extracting(PayLine::componentCode, PayLine::amount)
                .containsExactly(tuple(LopLineContributor.LOP_CODE, Money.of("16000.0000")));
    }

    private static PayRunEmployeeContext settlementContext(boolean paysSalary, List<PayInputResponse> inputs) {
        return context(PayRunType.FINAL_SETTLEMENT, paysSalary, inputs);
    }

    private static PayRunEmployeeContext context(PayRunType type, boolean withSalary, List<PayInputResponse> inputs) {
        return new PayRunEmployeeContext(
                TENANT,
                RUN,
                UUID.randomUUID(),
                JULY,
                JULY.atDay(1),
                JULY.atEndOfMonth(),
                LopFixtures.employee(LocalDate.of(2025, 1, 1), null),
                withSalary ? version() : null,
                withSalary
                        ? new WorkingDayBasisResponse(
                                new BigDecimal("31"), new BigDecimal("31"), UUID.randomUUID(), LopRounding.HALF_UP_2)
                        : null,
                LopRounding.HALF_UP_2,
                inputs,
                PayRunDays.zero(),
                Set.of(),
                List.of(),
                type);
    }

    private static SalaryVersionResponse version() {
        return StructureFixtures.version(List.of(), List.of(), List.of());
    }

    /** A row tagged to the run; {@code order} spaces the created-at times so the line order is the entry order. */
    private static PayInputResponse tagged(PayInputKind kind, String amount, String note, int order) {
        return new PayInputResponse(
                UUID.randomUUID(),
                LopFixtures.EMPLOYEE,
                JULY,
                kind,
                null,
                new BigDecimal(amount),
                "payroll",
                "fnf:" + order,
                RUN,
                null,
                Instant.parse("2026-07-20T10:00:00Z").plusSeconds(order),
                "test",
                note);
    }

    private static PayInputResponse reversal(PayInputResponse original, String reason, int order) {
        return new PayInputResponse(
                UUID.randomUUID(),
                LopFixtures.EMPLOYEE,
                JULY,
                original.kind(),
                null,
                original.amount(),
                "payroll",
                original.sourceRef(),
                RUN,
                original.id(),
                Instant.parse("2026-07-20T10:00:00Z").plusSeconds(order),
                "test",
                reason);
    }

    private static PayInputResponse reversalOf(UUID missingOriginal, PayInputKind kind, String amount, int order) {
        return new PayInputResponse(
                UUID.randomUUID(),
                LopFixtures.EMPLOYEE,
                JULY,
                kind,
                null,
                new BigDecimal(amount),
                "payroll",
                "elsewhere:" + order,
                RUN,
                missingOriginal,
                Instant.parse("2026-07-20T10:00:00Z").plusSeconds(order),
                "test",
                "reversed");
    }
}
