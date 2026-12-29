package com.infinevo.payroll.payrun.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.EmployeePayRunRepository;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.payrun.SkipReason;
import com.infinevo.payroll.reimbursement.ClaimStatus;
import com.infinevo.payroll.reimbursement.ReimbursementClaim;
import com.infinevo.payroll.reimbursement.ReimbursementClaimRepository;
import com.infinevo.payroll.salary.CtcStructure;
import com.infinevo.payroll.salary.CtcStructureRepository;
import com.infinevo.payroll.settlement.FnfSettlement;
import com.infinevo.payroll.settlement.FnfSettlementRepository;
import com.infinevo.payroll.settlement.SettlementStatus;
import com.infinevo.shared.money.Money;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class PayRunChecksTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final YearMonth NOV = YearMonth.of(2026, 11);

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void claimWaitingCheck_capsAtFiveAndSumsMoney() {
        ReimbursementClaimRepository repo = mock(ReimbursementClaimRepository.class);
        List<ReimbursementClaim> claims = new ArrayList<>();
        UUID empId = UUID.randomUUID();
        for (int i = 0; i < 6; i++) {
            ReimbursementClaim c = new ReimbursementClaim(
                    TENANT_ID,
                    empId,
                    UUID.randomUUID(),
                    new BigDecimal("500.00"),
                    LocalDate.of(2026, 11, 20),
                    "c",
                    null,
                    "u");
            claims.add(c);
        }
        when(repo.findByTenantIdAndStatusAndCreatedAtLessThanEqual(eq(TENANT_ID), eq(ClaimStatus.SUBMITTED), any()))
                .thenReturn(claims);

        ClaimWaitingCheck check = new ClaimWaitingCheck(repo);
        Optional<PayRunCheck> found = check.evaluate(context(
                PayRunStatus.DRAFT,
                List.of(),
                Optional.empty(),
                List.of(),
                Map.of(
                        empId,
                        emp(empId, "E01", "Aman", "K", LocalDate.of(2025, 1, 1), null, EmploymentStatus.ACTIVE))));

        assertThat(found).isPresent();
        assertThat(found.get().code()).isEqualTo("CLAIM_WAITING");
        assertThat(found.get().count()).isEqualTo(6);
        assertThat(found.get().amount()).isEqualTo(Money.of(new BigDecimal("3000.00")));
        assertThat(found.get().items()).hasSize(5);
        assertThat(found.get().link()).isEqualTo("/approvals");

        when(repo.findByTenantIdAndStatusAndCreatedAtLessThanEqual(eq(TENANT_ID), eq(ClaimStatus.SUBMITTED), any()))
                .thenReturn(List.of());
        assertThat(check.evaluate(context(PayRunStatus.DRAFT, List.of(), Optional.empty(), List.of(), Map.of())))
                .isEmpty();
    }

    @Test
    void claimPaidLaterCheck_findsApprovedClaimPostedToLaterMonth() {
        ReimbursementClaimRepository repo = mock(ReimbursementClaimRepository.class);
        UUID empId = UUID.randomUUID();
        ReimbursementClaim c = new ReimbursementClaim(
                TENANT_ID,
                empId,
                UUID.randomUUID(),
                new BigDecimal("1000.00"),
                LocalDate.of(2026, 11, 25),
                "c",
                null,
                "u");
        c.setPostedPeriod("2026-12");
        c.setApprovedAmount(new BigDecimal("1000.00"));
        ReflectionTestUtils.setField(c, "createdAt", Instant.parse("2026-11-25T10:00:00Z"));
        when(repo.findByTenantIdAndStatusAndPostedPeriodGreaterThan(TENANT_ID, ClaimStatus.APPROVED, "2026-11"))
                .thenReturn(List.of(c));

        ClaimPaidLaterCheck check = new ClaimPaidLaterCheck(repo);
        Optional<PayRunCheck> found =
                check.evaluate(context(PayRunStatus.DRAFT, List.of(), Optional.empty(), List.of(), Map.of()));
        assertThat(found).isPresent();
        assertThat(found.get().code()).isEqualTo("CLAIM_PAID_LATER");
        assertThat(found.get().amount()).isEqualTo(Money.of(new BigDecimal("1000.00")));
    }

    @Test
    void leaverNoSettlementCheck_findsTerminatedWithoutActiveSettlement() {
        EmployeeService empSvc = mock(EmployeeService.class);
        FnfSettlementRepository settRepo = mock(FnfSettlementRepository.class);
        UUID leaverId = UUID.randomUUID();
        UUID settledId = UUID.randomUUID();
        when(empSvc.listEmployedBetween(NOV.atDay(1), NOV.atEndOfMonth()))
                .thenReturn(List.of(
                        emp(
                                leaverId,
                                "E02",
                                "Riya",
                                "S",
                                LocalDate.of(2024, 1, 1),
                                LocalDate.of(2026, 11, 28),
                                EmploymentStatus.TERMINATED),
                        emp(
                                settledId,
                                "E03",
                                "Kabir",
                                "M",
                                LocalDate.of(2024, 1, 1),
                                LocalDate.of(2026, 11, 20),
                                EmploymentStatus.TERMINATED)));
        FnfSettlement s = mock(FnfSettlement.class);
        when(s.getEmployeeId()).thenReturn(settledId);
        when(s.getStatus()).thenReturn(SettlementStatus.DRAFT);
        when(settRepo.findByTenantIdAndEmployeeIdInAndStatusNot(eq(TENANT_ID), any(), eq(SettlementStatus.CANCELLED)))
                .thenReturn(List.of(s));

        LeaverNoSettlementCheck check = new LeaverNoSettlementCheck(empSvc, settRepo);
        Optional<PayRunCheck> found =
                check.evaluate(context(PayRunStatus.DRAFT, List.of(), Optional.empty(), List.of(), Map.of()));
        assertThat(found).isPresent();
        assertThat(found.get().code()).isEqualTo("LEAVER_NO_SETTLEMENT");
        assertThat(found.get().count()).isEqualTo(1);
        assertThat(found.get().items().get(0).employeeNumber()).isEqualTo("E02");
    }

    @Test
    void revisionAfterMonthCheck_findsFutureEffectiveRevision() {
        CtcStructureRepository ctcRepo = mock(CtcStructureRepository.class);
        UUID empId = UUID.randomUUID();
        CtcStructure ctc = mock(CtcStructure.class);
        when(ctc.getEmployeeId()).thenReturn(empId);
        when(ctc.getEffectiveFrom()).thenReturn(LocalDate.of(2026, 12, 1));
        when(ctcRepo.findByTenantIdAndCancelledFalseAndEffectiveFromGreaterThan(TENANT_ID, NOV.atEndOfMonth()))
                .thenReturn(List.of(ctc));

        RevisionAfterMonthCheck check = new RevisionAfterMonthCheck(ctcRepo);
        Optional<PayRunCheck> found =
                check.evaluate(context(PayRunStatus.DRAFT, List.of(), Optional.empty(), List.of(), Map.of()));
        assertThat(found).isPresent();
        assertThat(found.get().code()).isEqualTo("REVISION_AFTER_MONTH");
    }

    @Test
    void paidLastMonthSkippedNow_and_joinerSkipped_and_afterComputeChecks() {
        UUID emp1 = UUID.randomUUID();
        UUID emp2 = UUID.randomUUID();
        UUID emp3 = UUID.randomUUID();
        Map<UUID, EmployeeResponse> emps = Map.of(
                emp1, emp(emp1, "E10", "A", "B", LocalDate.of(2024, 1, 1), null, EmploymentStatus.ACTIVE),
                emp2, emp(emp2, "E11", "C", "D", LocalDate.of(2026, 11, 10), null, EmploymentStatus.ACTIVE),
                emp3, emp(emp3, "E12", "E", "F", LocalDate.of(2024, 1, 1), null, EmploymentStatus.ACTIVE));

        EmployeePayRun r1 = row(emp1, InclusionStatus.SKIPPED, SkipReason.NO_BANK_DETAILS, null);
        EmployeePayRun r2 = row(emp2, InclusionStatus.SKIPPED, SkipReason.NO_SALARY, null);
        EmployeePayRun r3 = row(emp3, InclusionStatus.INCLUDED, null, new BigDecimal("-200.00"));
        EmployeePayRun prev1 = row(emp1, InclusionStatus.INCLUDED, null, new BigDecimal("50000.00"));
        EmployeePayRun prev3 = row(emp3, InclusionStatus.INCLUDED, null, new BigDecimal("50000.00"));

        PayRun lastPaid = mock(PayRun.class);
        when(lastPaid.getId()).thenReturn(UUID.randomUUID());

        PayRunCheckContext ctx =
                context(PayRunStatus.COMPUTED, List.of(r1, r2, r3), Optional.of(lastPaid), List.of(prev1, prev3), emps);

        assertThat(new PaidLastMonthSkippedNowCheck().evaluate(ctx)).isPresent();
        assertThat(new JoinerNoSalaryCheck().evaluate(ctx)).isPresent();
        assertThat(new JoinerNoBankCheck().evaluate(ctx)).isEmpty();
        assertThat(new LargeChangeCheck().evaluate(ctx)).isPresent();
        assertThat(new NegativeNetCheck().evaluate(ctx)).isPresent();
    }

    @Test
    void serviceOrdersChecksAndReturnsResponse() {
        UUID runId = UUID.randomUUID();
        PayRun run = mock(PayRun.class);
        when(run.getId()).thenReturn(runId);
        when(run.getPeriod()).thenReturn(NOV);
        when(run.getStatus()).thenReturn(PayRunStatus.DRAFT);

        PayRunRepository runRepo = mock(PayRunRepository.class);
        when(runRepo.findByIdAndTenantId(runId, TENANT_ID)).thenReturn(Optional.of(run));
        when(runRepo.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                        TENANT_ID, PayRunType.REGULAR, Set.of(PayRunStatus.PAID)))
                .thenReturn(Optional.empty());

        EmployeePayRunRepository empRunRepo = mock(EmployeePayRunRepository.class);
        when(empRunRepo.findByTenantIdAndPayrunId(TENANT_ID, runId)).thenReturn(List.of());

        PayRunCheckRule r1 = ctx ->
                Optional.of(new PayRunCheck("CLAIM_WAITING", "BEFORE_COMPUTE", 1, null, List.of(), "/approvals"));
        PayRunCheckRule r2 = ctx -> Optional.empty();
        PayRunCheckService svc =
                new PayRunCheckService(runRepo, empRunRepo, mock(EmployeeService.class), List.of(r1, r2));

        PayRunChecksResponse res = svc.checks(runId);
        assertThat(res.payRunId()).isEqualTo(runId);
        assertThat(res.period()).isEqualTo("2026-11");
        assertThat(res.checks()).hasSize(1);
    }

    @Test
    void comparesWithTheLastPaidRunBeforeThisRunsMonth() {
        UUID runId = UUID.randomUUID();
        PayRun run = mock(PayRun.class);
        when(run.getId()).thenReturn(runId);
        when(run.getPeriod()).thenReturn(NOV);
        when(run.getStatus()).thenReturn(PayRunStatus.COMPUTED);
        PayRun october = mock(PayRun.class);
        UUID octId = UUID.randomUUID();
        when(october.getId()).thenReturn(octId);

        PayRunRepository runRepo = mock(PayRunRepository.class);
        when(runRepo.findByIdAndTenantId(runId, TENANT_ID)).thenReturn(Optional.of(run));
        // A later PAID month (December) must not be the baseline: only months before November.
        when(runRepo.findFirstByTenantIdAndRunTypeAndStatusAndPeriodLessThanOrderByPeriodDesc(
                        TENANT_ID, PayRunType.REGULAR, PayRunStatus.PAID, "2026-11"))
                .thenReturn(Optional.of(october));
        EmployeePayRunRepository empRunRepo = mock(EmployeePayRunRepository.class);
        when(empRunRepo.findByTenantIdAndPayrunId(TENANT_ID, runId)).thenReturn(List.of());
        when(empRunRepo.findByTenantIdAndPayrunId(TENANT_ID, octId)).thenReturn(List.of());

        java.util.concurrent.atomic.AtomicReference<Optional<PayRun>> seen =
                new java.util.concurrent.atomic.AtomicReference<>();
        PayRunCheckRule spy = ctx -> {
            seen.set(ctx.lastPaidRun());
            return Optional.empty();
        };
        new PayRunCheckService(runRepo, empRunRepo, mock(EmployeeService.class), List.of(spy)).checks(runId);

        assertThat(seen.get()).contains(october);
    }

    @Test
    void maskDropsAmountsAndAmountDetailsButKeepsCountsAndNames() {
        PayRunChecksResponse full = new PayRunChecksResponse(
                UUID.randomUUID(),
                "2026-11",
                List.of(
                        new PayRunCheck(
                                NegativeNetCheck.CODE,
                                PayRunCheck.AFTER_COMPUTE,
                                1,
                                null,
                                List.of(new PayRunCheckItem("E1", "Aman K", "-500.00")),
                                "#lines"),
                        new PayRunCheck(
                                ClaimWaitingCheck.CODE,
                                PayRunCheck.BEFORE_COMPUTE,
                                1,
                                Money.of(new BigDecimal("1200")),
                                List.of(new PayRunCheckItem("E2", "Riya S", "1200.00")),
                                "/approvals"),
                        new PayRunCheck(
                                "JOINER_NO_BANK",
                                PayRunCheck.BEFORE_COMPUTE,
                                1,
                                null,
                                List.of(new PayRunCheckItem("E3", "Priya N", "Joined 2026-11-03")),
                                "/x"),
                        new PayRunCheck(
                                TdsSuggestionPendingCheck.CODE,
                                PayRunCheck.BEFORE_COMPUTE,
                                1,
                                null,
                                List.of(new PayRunCheckItem(
                                        "E4", "Nidhi K", "Officer 100.00, suggested 200.00 on 2026-12-29")),
                                TdsSuggestionPendingCheck.LINK)));

        PayRunChecksResponse masked = PayRunCheckService.mask(full);

        assertThat(masked.checks()).extracting(PayRunCheck::count).containsExactly(1, 1, 1, 1);
        assertThat(masked.checks()).allSatisfy(c -> assertThat(c.amount()).isNull());
        assertThat(masked.checks().get(0).items().get(0).detail()).isNull();
        assertThat(masked.checks().get(0).items().get(0).employeeName()).isEqualTo("Aman K");
        assertThat(masked.checks().get(1).items().get(0).detail()).isNull();
        assertThat(masked.checks().get(2).items().get(0).detail()).isEqualTo("Joined 2026-11-03");
        assertThat(masked.checks().get(3).items().get(0).detail()).isNull();
        assertThat(masked.checks().get(3).items().get(0).employeeName()).isEqualTo("Nidhi K");
    }

    @Test
    void tdsSuggestionPendingListsIncludedEmployeesWithASuggestionOnRegularRunsOnly() {
        UUID withSuggestion = UUID.randomUUID();
        UUID without = UUID.randomUUID();
        UUID skipped = UUID.randomUUID();
        Map<UUID, EmployeeResponse> emps = Map.of(
                withSuggestion,
                        emp(
                                withSuggestion,
                                "E1",
                                "Antoday",
                                "Sinha",
                                LocalDate.of(2020, 7, 1),
                                null,
                                EmploymentStatus.ACTIVE),
                without, emp(without, "E2", "Nidhi", "Kumari", LocalDate.of(2019, 2, 4), null, EmploymentStatus.ACTIVE),
                skipped, emp(skipped, "E3", "Riya", "S", LocalDate.of(2019, 2, 4), null, EmploymentStatus.ACTIVE));
        List<EmployeePayRun> rows = List.of(
                row(withSuggestion, InclusionStatus.INCLUDED, null, BigDecimal.TEN),
                row(without, InclusionStatus.INCLUDED, null, BigDecimal.TEN),
                row(skipped, InclusionStatus.SKIPPED, SkipReason.NO_BANK_DETAILS, null));

        com.infinevo.payroll.tds.EmployeeTds suggested = mock(com.infinevo.payroll.tds.EmployeeTds.class);
        when(suggested.hasSuggestion()).thenReturn(true);
        when(suggested.getAnnualTax()).thenReturn(new BigDecimal("2193600.7500"));
        when(suggested.getSuggestedAnnualTax()).thenReturn(new BigDecimal("2224800.0000"));
        when(suggested.getSuggestedAt()).thenReturn(Instant.parse("2026-12-29T10:00:00Z"));
        com.infinevo.payroll.tds.EmployeeTds plain = mock(com.infinevo.payroll.tds.EmployeeTds.class);
        when(plain.hasSuggestion()).thenReturn(false);
        com.infinevo.payroll.tds.EmployeeTdsRepository repo =
                mock(com.infinevo.payroll.tds.EmployeeTdsRepository.class);
        when(repo.findActive(TENANT_ID, withSuggestion, "2026-2027")).thenReturn(Optional.of(suggested));
        when(repo.findActive(TENANT_ID, without, "2026-2027")).thenReturn(Optional.of(plain));

        PayRunCheckContext ctx = context(PayRunStatus.DRAFT, rows, Optional.empty(), List.of(), emps);
        when(ctx.payRun().getRunType()).thenReturn(PayRunType.REGULAR);

        Optional<PayRunCheck> check = new TdsSuggestionPendingCheck(repo).evaluate(ctx);

        assertThat(check).isPresent();
        assertThat(check.get().code()).isEqualTo(TdsSuggestionPendingCheck.CODE);
        assertThat(check.get().when()).isEqualTo(PayRunCheck.BEFORE_COMPUTE);
        assertThat(check.get().count()).isEqualTo(1);
        assertThat(check.get().items()).hasSize(1);
        assertThat(check.get().items().get(0).employeeName()).isEqualTo("Antoday Sinha");
        assertThat(check.get().items().get(0).detail())
                .isEqualTo("Officer 2193600.75, suggested 2224800.00 on 2026-12-29");
        assertThat(check.get().link()).isEqualTo("/employees");
        // The skipped row is never looked up.
        org.mockito.Mockito.verify(repo, org.mockito.Mockito.never()).findActive(TENANT_ID, skipped, "2026-2027");

        // An off-cycle run has no monthly TDS line, so nothing to flag.
        PayRunCheckContext offCycle = context(PayRunStatus.DRAFT, rows, Optional.empty(), List.of(), emps);
        when(offCycle.payRun().getRunType()).thenReturn(PayRunType.OFF_CYCLE);
        assertThat(new TdsSuggestionPendingCheck(repo).evaluate(offCycle)).isEmpty();
    }

    @Test
    void tdsSuggestionPendingIsEmptyWhenNoIncludedEmployeeHasOne() {
        UUID id = UUID.randomUUID();
        com.infinevo.payroll.tds.EmployeeTdsRepository repo =
                mock(com.infinevo.payroll.tds.EmployeeTdsRepository.class);
        when(repo.findActive(any(), any(), any())).thenReturn(Optional.empty());
        PayRunCheckContext ctx = context(
                PayRunStatus.DRAFT,
                List.of(row(id, InclusionStatus.INCLUDED, null, BigDecimal.TEN)),
                Optional.empty(),
                List.of(),
                Map.of(id, emp(id, "E1", "A", "B", LocalDate.of(2020, 1, 1), null, EmploymentStatus.ACTIVE)));
        when(ctx.payRun().getRunType()).thenReturn(PayRunType.REGULAR);

        assertThat(new TdsSuggestionPendingCheck(repo).evaluate(ctx)).isEmpty();
    }

    private static PayRunCheckContext context(
            PayRunStatus status,
            List<EmployeePayRun> rows,
            Optional<PayRun> lastPaid,
            List<EmployeePayRun> lastRows,
            Map<UUID, EmployeeResponse> emps) {
        PayRun run = mock(PayRun.class);
        when(run.getId()).thenReturn(UUID.randomUUID());
        when(run.getPeriod()).thenReturn(NOV);
        when(run.getStatus()).thenReturn(status);
        when(run.getNegativeNetCount()).thenReturn(status == PayRunStatus.COMPUTED ? 1 : 0);
        return new PayRunCheckContext(TENANT_ID, run, rows, lastPaid, lastRows, emps);
    }

    private static EmployeePayRun row(UUID empId, InclusionStatus inc, SkipReason skip, BigDecimal net) {
        EmployeePayRun r = mock(EmployeePayRun.class);
        when(r.getEmployeeId()).thenReturn(empId);
        when(r.getInclusionStatus()).thenReturn(inc);
        when(r.getSkipReason()).thenReturn(skip);
        when(r.getNetPay()).thenReturn(net);
        return r;
    }

    private static EmployeeResponse emp(
            UUID id, String num, String first, String last, LocalDate doj, LocalDate term, EmploymentStatus st) {
        return new EmployeeResponse(
                id, TENANT_ID, num, first, null, last, null, doj, term, st, null, null, false, null, null, null, null,
                null, null);
    }
}
