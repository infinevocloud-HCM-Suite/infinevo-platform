package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.leave.LeaveConsumptionService;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.user.ActorNameService;
import com.infinevo.payroll.gratuity.GratuityService;
import com.infinevo.payroll.payrun.EmployeeRegularRunPay;
import com.infinevo.payroll.payrun.PayRunResponse;
import com.infinevo.payroll.payrun.PayRunService;
import com.infinevo.payroll.payrun.PayRunSettlementInput;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunStatusChangedEvent;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * What the service does around the final tax line and the totals (W-90.3 §3, §6), with the database
 * and the calculators mocked.
 */
class SettlementServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final UUID SETTLEMENT = UUID.randomUUID();
    private static final LocalDate LAST_DAY = LocalDate.of(2025, 8, 20);

    private FnfSettlementRepository settlements;
    private FnfSettlementLineRepository lineRepository;
    private SettlementDrafter drafter;
    private SettlementTaxCalculator taxCalculator;
    private PayRunService payRunService;
    private SettlementServiceImpl service;
    private FnfSettlement settlement;
    private List<FnfSettlementLine> stored;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        settlements = mock(FnfSettlementRepository.class);
        lineRepository = mock(FnfSettlementLineRepository.class);
        drafter = mock(SettlementDrafter.class);
        taxCalculator = mock(SettlementTaxCalculator.class);
        payRunService = mock(PayRunService.class);
        EmployeeService employeeService = mock(EmployeeService.class);
        EmployeeResponse employee = new EmployeeResponse(
                EMPLOYEE,
                TENANT,
                "E-001",
                "Asha",
                null,
                "Rao",
                "FEMALE",
                LocalDate.of(2018, 4, 1),
                null,
                EmploymentStatus.ACTIVE,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now());
        when(employeeService.get(EMPLOYEE)).thenReturn(employee);
        when(employeeService.findByIdInIncludingDeleted(any())).thenReturn(Map.of(EMPLOYEE, employee));

        settlement = new FnfSettlement(TENANT, EMPLOYEE, "tester");
        ReflectionTestUtils.setField(settlement, "id", SETTLEMENT);
        settlement.setLastWorkingDay(LAST_DAY);
        settlement.setReason(SettlementReason.RESIGNATION);
        stored = new ArrayList<>();
        when(settlements.findByIdAndTenantId(SETTLEMENT, TENANT)).thenReturn(Optional.of(settlement));
        when(settlements.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(lineRepository.findByTenantIdAndSettlementIdOrderBySortOrderAscCreatedAtAscIdAsc(TENANT, SETTLEMENT))
                .thenAnswer(invocation -> new ArrayList<>(stored));
        when(lineRepository.saveAllAndFlush(anyList())).thenAnswer(invocation -> {
            List<FnfSettlementLine> saved = invocation.getArgument(0);
            for (FnfSettlementLine line : saved) {
                if (line.getId() == null) {
                    ReflectionTestUtils.setField(line, "id", UUID.randomUUID());
                }
            }
            stored = new ArrayList<>(saved);
            return new ArrayList<>(saved);
        });
        when(drafter.draft(any()))
                .thenReturn(new SettlementDrafter.Draft(
                        List.of(new SettlementDrafter.DraftLine(
                                SettlementLineCode.LEAVE_ENCASHMENT,
                                SettlementLineKind.EARNING,
                                "Leave encashment",
                                new BigDecimal("12000.00"),
                                new BigDecimal("2000.00"),
                                true,
                                "{\"taxExemptAmount\":2000.00}")),
                        List.of()));

        service = new SettlementServiceImpl(
                settlements,
                lineRepository,
                employeeService,
                drafter,
                taxCalculator,
                payRunService,
                mock(GratuityService.class),
                null);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("The tax line follows the calculator until HR changes it; then HR's amount stays and only the"
            + " drafted amount moves; switched off, it stays off")
    void hrOverrideOfTheTaxLineIsKept() {
        taxIs("5000.00");
        SettlementResponse drafted = service.recalculate(SETTLEMENT);
        SettlementResponse.Line tds = line(drafted, SettlementLineCode.FINAL_TDS);
        assertThat(tds.amount()).isEqualByComparingTo("5000.00");
        assertThat(tds.kind()).isEqualTo(SettlementLineKind.DEDUCTION);
        assertThat(tds.origin()).isEqualTo(SettlementLineOrigin.SYSTEM);
        assertThat(tds.label()).isEqualTo("Income tax (TDS)");
        // The taxable part of the leave line is what the calculator was asked about.
        org.mockito.Mockito.verify(taxCalculator)
                .compute(eq(TENANT), eq(EMPLOYEE), eq(LAST_DAY), eq(new BigDecimal("10000.00")));

        // The calculator moves: the line moves with it.
        taxIs("6000.00");
        assertThat(line(service.recalculate(SETTLEMENT), SettlementLineCode.FINAL_TDS)
                        .amount())
                .isEqualByComparingTo("6000.00");

        // HR sets 3,000 with a reason.
        SettlementResponse changed = service.updateLine(
                SETTLEMENT, tds.id(), new SettlementLineUpdateRequest(null, new BigDecimal("3000"), "CA advised"));
        assertThat(line(changed, SettlementLineCode.FINAL_TDS).amountChanged()).isTrue();
        assertThat(changed.totals().totalDeductions()).isEqualByComparingTo("3000.00");

        // The calculator moves again: HR's 3,000 stays, the drafted amount is refreshed.
        taxIs("7000.00");
        SettlementResponse.Line kept = line(service.recalculate(SETTLEMENT), SettlementLineCode.FINAL_TDS);
        assertThat(kept.amount()).isEqualByComparingTo("3000.00");
        assertThat(kept.draftedAmount()).isEqualByComparingTo("7000.00");
        assertThat(kept.changeReason()).isEqualTo("CA advised");

        // Switched off with a reason: still off after a recalculation, and out of the totals.
        service.updateLine(SETTLEMENT, tds.id(), new SettlementLineUpdateRequest(false, null, "No TDS this time"));
        SettlementResponse off = service.recalculate(SETTLEMENT);
        assertThat(line(off, SettlementLineCode.FINAL_TDS).included()).isFalse();
        assertThat(off.totals().totalDeductions()).isEqualByComparingTo("0.00");
        assertThat(off.totals().netPayable()).isEqualByComparingTo("12000.00");
    }

    @Test
    @DisplayName("A TDS switch off: no tax line and the note; switched back on with nothing due: a zero line HR can"
            + " edit, and the note")
    void noTaxLineWhenTdsIsOff() {
        when(taxCalculator.compute(any(), any(), any(), any()))
                .thenReturn(new SettlementTaxCalculator.Result(
                        false, new BigDecimal("0.00"), "TDS is switched off for this company", Map.of()));
        SettlementResponse off = service.recalculate(SETTLEMENT);
        assertThat(off.lines())
                .extracting(SettlementResponse.Line::code)
                .containsExactly(SettlementLineCode.LEAVE_ENCASHMENT);
        assertThat(off.taxNote()).isEqualTo("TDS is switched off for this company");

        when(taxCalculator.compute(any(), any(), any(), any()))
                .thenReturn(new SettlementTaxCalculator.Result(
                        true,
                        new BigDecimal("0.00"),
                        "Final tax could not be worked out: boom. Enter it by hand if needed.",
                        Map.of("error", "boom")));
        SettlementResponse failed = service.recalculate(SETTLEMENT);
        SettlementResponse.Line tds = line(failed, SettlementLineCode.FINAL_TDS);
        assertThat(tds.amount()).isEqualByComparingTo("0.00");
        assertThat(tds.included()).isTrue();
        assertThat(failed.taxNote()).startsWith("Final tax could not be worked out: boom");
    }

    @Test
    @DisplayName("Deductions above earnings: net payable is zero and the difference is recoverable from the"
            + " employee; a changed leave amount caps its tax-free part")
    void netBelowZero() {
        taxIs("0.00");
        SettlementResponse drafted = service.recalculate(SETTLEMENT);
        when(lineRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            FnfSettlementLine line = invocation.getArgument(0);
            ReflectionTestUtils.setField(line, "id", UUID.randomUUID());
            stored.add(line);
            return line;
        });

        SettlementResponse withRecovery = service.addLine(
                SETTLEMENT,
                new SettlementLineAddRequest(
                        SettlementLineCode.DEDUCTION_RECOVERY,
                        "Laptop not returned",
                        new BigDecimal("50000"),
                        null,
                        SettlementDeductionType.ASSET_RECOVERY,
                        "Asset register"));
        assertThat(withRecovery.totals().totalEarnings()).isEqualByComparingTo("12000.00");
        assertThat(withRecovery.totals().totalDeductions()).isEqualByComparingTo("50000.00");
        assertThat(withRecovery.totals().netPayable()).isEqualByComparingTo("0.00");
        assertThat(withRecovery.totals().recoverableFromEmployee()).isEqualByComparingTo("38000.00");

        // Leave cut to 1,500: its tax-free part cannot stay at 2,000.
        SettlementResponse cut = service.updateLine(
                SETTLEMENT,
                line(drafted, SettlementLineCode.LEAVE_ENCASHMENT).id(),
                new SettlementLineUpdateRequest(null, new BigDecimal("1500.00"), "Policy cap"));
        assertThat(line(cut, SettlementLineCode.LEAVE_ENCASHMENT).taxExemptAmount())
                .isEqualByComparingTo("1500.00");
        // Back to the drafted amount: the drafted tax-free part and no trace of the change.
        SettlementResponse restored = service.updateLine(
                SETTLEMENT,
                line(drafted, SettlementLineCode.LEAVE_ENCASHMENT).id(),
                new SettlementLineUpdateRequest(null, new BigDecimal("12000.00"), null));
        SettlementResponse.Line leave = line(restored, SettlementLineCode.LEAVE_ENCASHMENT);
        assertThat(leave.taxExemptAmount()).isEqualByComparingTo("2000.00");
        assertThat(leave.amountChanged()).isFalse();
        assertThat(leave.changeReason()).isNull();
    }

    @Test
    @DisplayName("Approval works the tax out again: a moved figure is saved, the settlement stays a draft with no"
            + " pay run, and the answer is a conflict; approved again with the figure unchanged, it goes through")
    void approvalIsRefusedWhenTheTaxHasMoved() {
        taxIs("5000.00");
        service.recalculate(SETTLEMENT);
        PayRunResponse run = mock(PayRunResponse.class);
        UUID runId = UUID.randomUUID();
        when(run.id()).thenReturn(runId);
        when(run.includedCount()).thenReturn(1);
        when(payRunService.createFinalSettlement(any(), any(), anyBoolean(), any(), any()))
                .thenReturn(run);

        // A pay run was paid in between: the year's balance is now 6,000.
        taxIs("6000.00");
        assertThatThrownBy(() -> service.approve(SETTLEMENT))
                .isInstanceOf(SettlementConflictException.class)
                .hasMessage("The tax figure changed since this settlement was last worked out. Review it and approve"
                        + " again.");
        verify(payRunService, never()).createFinalSettlement(any(), any(), anyBoolean(), any(), any());
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.DRAFT);
        assertThat(settlement.getPayrunId()).isNull();
        FnfSettlementLine saved = storedTds();
        assertThat(saved.getDraftedAmount()).isEqualByComparingTo("6000.00");
        assertThat(saved.getAmount()).isEqualByComparingTo("6000.00");
        assertThat(settlement.getTotalDeductions()).isEqualByComparingTo("6000.00");

        // Nothing moved since: approved, with the refreshed tax on the run.
        SettlementResponse approved = service.approve(SETTLEMENT);
        assertThat(approved.status()).isEqualTo(SettlementStatus.APPROVED);
        assertThat(approved.payRunId()).isEqualTo(runId);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PayRunSettlementInput>> inputs = ArgumentCaptor.forClass(List.class);
        verify(payRunService).addSettlementInputs(eq(runId), inputs.capture());
        assertThat(inputs.getValue())
                .filteredOn(input -> input.kind() == PayInputKind.TAX_DEDUCTION)
                .singleElement()
                .satisfies(input -> assertThat(input.amount()).isEqualByComparingTo("6000.00"));
    }

    @Test
    @DisplayName("Approval with a moved tax keeps the amount HR set and refreshes only the drafted amount; a changed"
            + " tax note alone refuses the approval too")
    void approvalRefreshKeepsHrsAmount() {
        taxIs("5000.00");
        SettlementResponse.Line tds = line(service.recalculate(SETTLEMENT), SettlementLineCode.FINAL_TDS);
        service.updateLine(
                SETTLEMENT, tds.id(), new SettlementLineUpdateRequest(null, new BigDecimal("3000"), "CA advised"));

        taxIs("7000.00");
        assertThatThrownBy(() -> service.approve(SETTLEMENT))
                .isInstanceOf(SettlementConflictException.class)
                .hasMessage(SettlementServiceImpl.TAX_CHANGED);
        assertThat(storedTds().getAmount()).isEqualByComparingTo("3000.00");
        assertThat(storedTds().getDraftedAmount()).isEqualByComparingTo("7000.00");
        assertThat(storedTds().getChangeReason()).isEqualTo("CA advised");

        // The same amount, but the statement would now say something else about tax.
        when(taxCalculator.compute(any(), any(), any(), any()))
                .thenReturn(new SettlementTaxCalculator.Result(
                        true, new BigDecimal("7000.00"), "No more tax is due for this year.", Map.of()));
        assertThatThrownBy(() -> service.approve(SETTLEMENT))
                .isInstanceOf(SettlementConflictException.class)
                .hasMessage(SettlementServiceImpl.TAX_CHANGED);
        assertThat(settlement.getTaxNote()).isEqualTo("No more tax is due for this year.");
        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.DRAFT);
        verify(payRunService, never()).createFinalSettlement(any(), any(), anyBoolean(), any(), any());
    }

    @Test
    @DisplayName("Salary not held: the monthly run of the exit month rides beside the settlement as a reference and"
            + " changes no total; held, or with no monthly run yet, there is none")
    void exitMonthSalaryReference() {
        taxIs("0.00");
        assertThat(service.recalculate(SETTLEMENT).exitMonthSalary()).isNull();

        UUID regularRun = UUID.randomUUID();
        when(payRunService.regularRunPay(EMPLOYEE, YearMonth.of(2025, 8)))
                .thenReturn(Optional.of(new EmployeeRegularRunPay(
                        "2025-08", regularRun, PayRunStatus.COMPUTED, new BigDecimal("41250.00"))));
        SettlementResponse response = service.get(SETTLEMENT);
        assertThat(response.exitMonthSalary())
                .isEqualTo(new SettlementResponse.ExitMonthSalary(
                        "2025-08", regularRun, PayRunStatus.COMPUTED, new BigDecimal("41250.00")));
        assertThat(response.totals().totalEarnings()).isEqualByComparingTo("12000.00");
        assertThat(response.totals().netPayable()).isEqualByComparingTo("12000.00");
        assertThat(response.lines())
                .extracting(SettlementResponse.Line::code)
                .containsExactly(SettlementLineCode.LEAVE_ENCASHMENT, SettlementLineCode.FINAL_TDS);

        settlement.setSalaryHeld(true);
        assertThat(service.get(SETTLEMENT).exitMonthSalary()).isNull();
    }

    @Test
    @DisplayName("Paid: each encashed leave type loses the days paid - the drafted days when the amount is the"
            + " drafted one or more, the same share rounded down when HR lowered it, nothing when the line is off")
    void paidSettlementTakesTheEncashedDaysOffTheBalance() {
        UUID earned = UUID.randomUUID();
        UUID comp = UUID.randomUUID();
        FnfSettlementLine leave = new FnfSettlementLine(
                TENANT,
                SETTLEMENT,
                SettlementLineCode.LEAVE_ENCASHMENT,
                SettlementLineKind.EARNING,
                SettlementLineOrigin.SYSTEM,
                "tester");
        leave.setDraftedAmount(new BigDecimal("13000.00"));
        leave.setAmount(new BigDecimal("13000.00"));
        leave.setWorkings("{\"leaveTypes\":[{\"leaveTypeId\":\"" + earned + "\",\"days\":10.50},{\"leaveTypeId\":\""
                + comp + "\",\"days\":2.5},{\"leaveTypeCode\":\"OLD\",\"days\":4}]}");

        // The drafted amount: the drafted days; the type with no id is skipped.
        assertThat(SettlementServiceImpl.encashedDays(leave))
                .containsExactly(Map.entry(earned, new BigDecimal("10.50")), Map.entry(comp, new BigDecimal("2.50")));
        // Raised: still the drafted days.
        leave.setAmount(new BigDecimal("20000.00"));
        assertThat(SettlementServiceImpl.encashedDays(leave).get(earned)).isEqualByComparingTo("10.50");
        // Lowered to 10,000 of 13,000: 10.5 x 10/13 = 8.0769 -> 8.07; 2.5 x 10/13 = 1.9230 -> 1.92.
        leave.setAmount(new BigDecimal("10000.00"));
        assertThat(SettlementServiceImpl.encashedDays(leave))
                .containsExactly(Map.entry(earned, new BigDecimal("8.07")), Map.entry(comp, new BigDecimal("1.92")));

        UUID run = UUID.randomUUID();
        settlement.setStatus(SettlementStatus.APPROVED);
        settlement.setPayrunId(run);
        when(settlements.findFirstByTenantIdAndPayrunId(TENANT, run)).thenReturn(Optional.of(settlement));
        stored = new ArrayList<>(List.of(leave));
        LeaveConsumptionService leaveLedger = mock(LeaveConsumptionService.class);
        service.setLeaveConsumptionService(leaveLedger);

        service.payRunStatusChanged(new PayRunStatusChangedEvent(
                TENANT, run, PayRunType.FINAL_SETTLEMENT, PayRunStatus.APPROVED, PayRunStatus.PAID));

        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.PAID);
        String ref = "fnf:" + SETTLEMENT;
        assertThat(ref).hasSizeLessThanOrEqualTo(64);
        verify(leaveLedger).recordEncashment(TENANT, EMPLOYEE, earned, new BigDecimal("8.07"), LAST_DAY, ref);
        verify(leaveLedger).recordEncashment(TENANT, EMPLOYEE, comp, new BigDecimal("1.92"), LAST_DAY, ref);
        org.mockito.Mockito.verifyNoMoreInteractions(leaveLedger);

        // Switched off: nothing is taken.
        leave.setIncluded(false);
        assertThat(SettlementServiceImpl.encashedDays(leave)).isEmpty();
    }

    @Test
    @DisplayName("A cancelled pay run takes nothing off the leave balance")
    void cancelledRunLeavesTheBalanceAlone() {
        UUID run = UUID.randomUUID();
        settlement.setStatus(SettlementStatus.APPROVED);
        settlement.setPayrunId(run);
        when(settlements.findFirstByTenantIdAndPayrunId(TENANT, run)).thenReturn(Optional.of(settlement));
        LeaveConsumptionService leaveLedger = mock(LeaveConsumptionService.class);
        service.setLeaveConsumptionService(leaveLedger);

        service.payRunStatusChanged(new PayRunStatusChangedEvent(
                TENANT, run, PayRunType.FINAL_SETTLEMENT, PayRunStatus.COMPUTED, PayRunStatus.CANCELLED));

        assertThat(settlement.getStatus()).isEqualTo(SettlementStatus.DRAFT);
        org.mockito.Mockito.verifyNoInteractions(leaveLedger);
    }

    @Test
    @DisplayName("The reply names people beside the stored account ids and carries the company; the own statement of"
            + " the leaver carries the company and no names")
    void namesAndCompany() {
        taxIs("0.00");
        String officer = UUID.randomUUID().toString();
        String finance = UUID.randomUUID().toString();
        service.recalculate(SETTLEMENT);
        ReflectionTestUtils.setField(settlement, "createdBy", officer);
        settlement.setApprovedBy(finance);
        stored.get(0).setChangedBy(officer);
        ActorNameService actorNames = mock(ActorNameService.class);
        when(actorNames.displayNames(any())).thenReturn(Map.of(officer, "Meera Nair", finance, "Arun Shah"));
        SettlementCompanyReader company = mock(SettlementCompanyReader.class);
        when(company.company(TENANT)).thenReturn(new SettlementResponse.Company("Acme Pvt Ltd"));
        service.setActorNameService(actorNames);
        service.setCompanyReader(company);

        SettlementResponse response = service.get(SETTLEMENT);

        assertThat(response.createdBy()).isEqualTo(officer);
        assertThat(response.createdByName()).isEqualTo("Meera Nair");
        assertThat(response.approvedBy()).isEqualTo(finance);
        assertThat(response.approvedByName()).isEqualTo("Arun Shah");
        assertThat(response.cancelledByName()).isNull();
        assertThat(response.lines().get(0).changedByName()).isEqualTo("Meera Nair");
        assertThat(response.company()).isEqualTo(new SettlementResponse.Company("Acme Pvt Ltd"));
        // One read for everyone named, not one per person.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> asked = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(actorNames).displayNames(asked.capture());
        assertThat(asked.getValue()).containsExactlyInAnyOrder(officer, finance);

        // The leaver: the company heads the statement; nobody inside the company is named.
        EmployeeService own = (EmployeeService) ReflectionTestUtils.getField(service, "employeeService");
        EmployeeResponse leaver = own.get(EMPLOYEE);
        when(own.currentEmployee()).thenReturn(Optional.of(leaver));
        when(settlements.findFirstByTenantIdAndEmployeeIdAndStatusNot(TENANT, EMPLOYEE, SettlementStatus.CANCELLED))
                .thenReturn(Optional.of(settlement));
        settlement.setStatus(SettlementStatus.APPROVED);
        SettlementResponse mine = service.ownSettlement();
        assertThat(mine.company()).isEqualTo(new SettlementResponse.Company("Acme Pvt Ltd"));
        assertThat(mine.approvedBy()).isNull();
        assertThat(mine.approvedByName()).isNull();
        assertThat(mine.createdByName()).isNull();
        assertThat(mine.lines().get(0).changedByName()).isNull();
        verify(actorNames, org.mockito.Mockito.times(1)).displayNames(any());
    }

    @Test
    @DisplayName("W-103.4: preview fills the empty fields from the confirmed exit, a sent value wins, and the"
            + " statement says so; with no exit nothing is filled")
    void previewFillsFromTheExit() {
        taxIs("0.00");
        com.infinevo.core.exit.ExitFacts facts = mock(com.infinevo.core.exit.ExitFacts.class);
        service.setExitFacts(facts);
        com.infinevo.core.exit.ExitSummary exit = new com.infinevo.core.exit.ExitSummary(
                UUID.randomUUID(),
                com.infinevo.core.exit.ExitReason.TERMINATION,
                LocalDate.of(2025, 7, 22),
                LAST_DAY,
                45,
                2,
                LocalDate.of(2025, 7, 25));
        when(facts.confirmedExit(TENANT, EMPLOYEE)).thenReturn(Optional.of(exit));

        SettlementResponse filled = service.preview(new SettlementRequest(EMPLOYEE, null, null, null, null, false));
        assertThat(filled.lastWorkingDay()).isEqualTo(LAST_DAY);
        assertThat(filled.noticeGivenOn()).isEqualTo(LocalDate.of(2025, 7, 22));
        assertThat(filled.reason()).isEqualTo(SettlementReason.TERMINATION);
        assertThat(filled.requiredNoticeDays()).isEqualTo(45);
        assertThat(filled.notes()).first().isEqualTo("Filled from the exit confirmed on 25 July 2025.");

        // A value the request sends wins over the exit's.
        SettlementResponse mixed = service.preview(new SettlementRequest(
                EMPLOYEE, LocalDate.of(2025, 8, 10), null, SettlementReason.RESIGNATION, 30, false));
        assertThat(mixed.lastWorkingDay()).isEqualTo(LocalDate.of(2025, 8, 10));
        assertThat(mixed.reason()).isEqualTo(SettlementReason.RESIGNATION);
        assertThat(mixed.requiredNoticeDays()).isEqualTo(30);
        assertThat(mixed.noticeGivenOn()).isEqualTo(LocalDate.of(2025, 7, 22));

        // Nothing to fill: no note.
        SettlementResponse full = service.preview(new SettlementRequest(
                EMPLOYEE, LAST_DAY, LocalDate.of(2025, 7, 1), SettlementReason.RESIGNATION, 30, false));
        assertThat(full.notes()).noneMatch(n -> n.startsWith("Filled from the exit"));

        when(facts.confirmedExit(TENANT, EMPLOYEE)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.preview(new SettlementRequest(EMPLOYEE, null, null, null, null, false)))
                .isInstanceOf(SettlementValidationException.class);
        assertThat(service.exitOf(EMPLOYEE)).isEmpty();
    }

    @Test
    @DisplayName("W-103.4: with no exit port (HRMS absent) start and preview work as before and exitOf is empty")
    void noExitPort() {
        taxIs("0.00");
        assertThat(service.exitOf(EMPLOYEE)).isEmpty();
        assertThatThrownBy(() -> service.preview(new SettlementRequest(EMPLOYEE, null, null, null, null, false)))
                .isInstanceOf(SettlementValidationException.class);
    }

    private FnfSettlementLine storedTds() {
        return stored.stream()
                .filter(line -> line.getCode() == SettlementLineCode.FINAL_TDS)
                .findFirst()
                .orElseThrow();
    }

    private void taxIs(String amount) {
        when(taxCalculator.compute(any(), any(), any(), any()))
                .thenReturn(new SettlementTaxCalculator.Result(true, new BigDecimal(amount), null, Map.of()));
    }

    private static SettlementResponse.Line line(SettlementResponse response, SettlementLineCode code) {
        return response.lines().stream()
                .filter(line -> line.code() == code)
                .findFirst()
                .orElseThrow();
    }
}
