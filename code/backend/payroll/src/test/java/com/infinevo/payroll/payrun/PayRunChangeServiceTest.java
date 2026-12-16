package com.infinevo.payroll.payrun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputListResponse;
import com.infinevo.core.payinput.PayInputResponse;
import com.infinevo.core.payinput.PayInputService;
import com.infinevo.payroll.payrun.PayRunChangeService.ChangeKind;
import com.infinevo.payroll.payrun.PayRunChangeService.PayRunChangesResponse;
import com.infinevo.payroll.salary.CtcStructure;
import com.infinevo.payroll.salary.CtcStructureRepository;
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
import org.junit.jupiter.api.Test;

class PayRunChangeServiceTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID RUN_ID = UUID.randomUUID();
    private static final YearMonth PERIOD = YearMonth.of(2026, 11);
    private static final LocalDate PERIOD_START = LocalDate.of(2026, 11, 1);
    private static final LocalDate PERIOD_END = LocalDate.of(2026, 11, 30);

    private PayRunRepository payRuns;
    private EmployeePayRunRepository employeePayRuns;
    private EmployeeService employeeService;
    private PayRunInclusionService inclusionService;
    private CtcStructureRepository ctcStructures;
    private PayInputService payInputService;
    private PayRunChangeService service;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT_ID);
        payRuns = mock(PayRunRepository.class);
        employeePayRuns = mock(EmployeePayRunRepository.class);
        employeeService = mock(EmployeeService.class);
        inclusionService = mock(PayRunInclusionService.class);
        ctcStructures = mock(CtcStructureRepository.class);
        payInputService = mock(PayInputService.class);
        service = new PayRunChangeService(
                payRuns, employeePayRuns, employeeService, inclusionService, ctcStructures, payInputService);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void neverComputedRunReportsInclusionChangesOnly() {
        PayRun draft = mockRun(PayRunStatus.DRAFT, null);
        when(payRuns.findByIdAndTenantId(RUN_ID, TENANT_ID)).thenReturn(Optional.of(draft));

        UUID newEmpId = UUID.randomUUID();
        EmployeeResponse newEmp = employee(newEmpId, "E002", "Asha Rao");
        when(employeeService.listEmployedBetween(PERIOD_START, PERIOD_END)).thenReturn(List.of(newEmp));
        when(employeePayRuns.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of());
        when(inclusionService.decide(eq(TENANT_ID), eq(PERIOD), any(), eq(PERIOD_START), eq(PERIOD_END)))
                .thenReturn(List.of(InclusionDecision.included(newEmpId, UUID.randomUUID())));

        PayRunChangesResponse result = service.changes(RUN_ID);

        assertThat(result.totalCount()).isEqualTo(1);
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(ChangeKind.NOW_INCLUDED);
            assertThat(item.employeeNumber()).isEqualTo("E002");
            assertThat(item.employeeName()).isEqualTo("Asha Rao");
        });
        verifyNoInteractions(ctcStructures, payInputService);
    }

    @Test
    void computedRunDetectsSkipSalaryRevisionAndPayEntries() {
        Instant computedAt = Instant.parse("2026-11-28T10:00:00Z");
        PayRun computed = mockRun(PayRunStatus.COMPUTED, computedAt);
        when(payRuns.findByIdAndTenantId(RUN_ID, TENANT_ID)).thenReturn(Optional.of(computed));

        UUID emp1Id = UUID.randomUUID();
        UUID emp2Id = UUID.randomUUID();
        UUID oldSalaryId = UUID.randomUUID();
        UUID newSalaryId = UUID.randomUUID();

        EmployeePayRun row1 = mockRow(emp1Id, InclusionStatus.INCLUDED, null, oldSalaryId);
        EmployeePayRun row2 = mockRow(emp2Id, InclusionStatus.INCLUDED, null, oldSalaryId);
        EmployeeResponse e1 = employee(emp1Id, "E001", "Ravi");
        EmployeeResponse e2 = employee(emp2Id, "E002", "Meera");
        when(employeePayRuns.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of(row1, row2));
        when(employeeService.listEmployedBetween(PERIOD_START, PERIOD_END)).thenReturn(List.of(e1, e2));

        when(inclusionService.decide(eq(TENANT_ID), eq(PERIOD), any(), eq(PERIOD_START), eq(PERIOD_END)))
                .thenReturn(List.of(
                        InclusionDecision.skipped(emp1Id, SkipReason.HELD_FOR_SETTLEMENT),
                        InclusionDecision.included(emp2Id, newSalaryId)));

        CtcStructure revised = mock(CtcStructure.class);
        when(revised.getId()).thenReturn(newSalaryId);
        when(revised.getAnnualCtc()).thenReturn(new BigDecimal("1200000"));
        when(revised.getCreatedAt()).thenReturn(computedAt.plusSeconds(60));
        when(ctcStructures
                        .findFirstByTenantIdAndEmployeeIdAndCancelledFalseAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                                TENANT_ID, emp1Id, PERIOD_END))
                .thenReturn(Optional.empty());
        when(ctcStructures
                        .findFirstByTenantIdAndEmployeeIdAndCancelledFalseAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                                TENANT_ID, emp2Id, PERIOD_END))
                .thenReturn(Optional.of(revised));

        PayInputResponse added = new PayInputResponse(
                UUID.randomUUID(),
                emp2Id,
                PERIOD,
                PayInputKind.REIMBURSEMENT,
                BigDecimal.ONE,
                new BigDecimal("1000"),
                "PAYROLL",
                "CLM-1",
                null,
                null,
                computedAt.plusSeconds(120));
        PayInputResponse reversed = new PayInputResponse(
                UUID.randomUUID(),
                emp2Id,
                PERIOD,
                PayInputKind.AD_HOC_DEDUCTION,
                BigDecimal.ONE,
                new BigDecimal("500"),
                "PAYROLL",
                "DED-1",
                null,
                UUID.randomUUID(),
                computedAt.plusSeconds(180));
        when(payInputService.forPeriod(PERIOD))
                .thenReturn(new PayInputListResponse(List.of(added, reversed), Map.of(), Map.of()));

        PayRunChangesResponse result = service.changes(RUN_ID);

        assertThat(result.totalCount()).isEqualTo(4);
        assertThat(result.items())
                .extracting(PayRunChangeService.ChangeItem::kind)
                .containsExactly(
                        ChangeKind.NOW_SKIPPED,
                        ChangeKind.SALARY_REVISED,
                        ChangeKind.PAY_ENTRY_ADDED,
                        ChangeKind.PAY_ENTRY_REVERSED);
        assertThat(result.items().get(0).detail()).isEqualTo("Held for final settlement");
        assertThat(result.items().get(2).detail()).isEqualTo("Reimbursement 1,000");
    }

    @Test
    void capsItemsAt50WhileReturningFullTotalCount() {
        PayRun draft = mockRun(PayRunStatus.DRAFT, null);
        when(payRuns.findByIdAndTenantId(RUN_ID, TENANT_ID)).thenReturn(Optional.of(draft));
        when(employeePayRuns.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of());

        List<EmployeeResponse> employees = new ArrayList<>();
        List<InclusionDecision> decisions = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            UUID id = UUID.randomUUID();
            employees.add(employee(id, "E" + i, "Emp " + i));
            decisions.add(InclusionDecision.included(id, UUID.randomUUID()));
        }
        when(employeeService.listEmployedBetween(PERIOD_START, PERIOD_END)).thenReturn(employees);
        when(inclusionService.decide(eq(TENANT_ID), eq(PERIOD), any(), eq(PERIOD_START), eq(PERIOD_END)))
                .thenReturn(decisions);

        PayRunChangesResponse result = service.changes(RUN_ID);

        assertThat(result.totalCount()).isEqualTo(60);
        assertThat(result.items()).hasSize(50);
    }

    private static PayRun mockRun(PayRunStatus status, Instant computedAt) {
        PayRun run = mock(PayRun.class);
        when(run.getId()).thenReturn(RUN_ID);
        when(run.getStatus()).thenReturn(status);
        when(run.getRunType()).thenReturn(PayRunType.REGULAR);
        when(run.getPeriod()).thenReturn(PERIOD);
        when(run.getPeriodStart()).thenReturn(PERIOD_START);
        when(run.getPeriodEnd()).thenReturn(PERIOD_END);
        when(run.getComputedAt()).thenReturn(computedAt);
        return run;
    }

    private static EmployeePayRun mockRow(
            UUID employeeId, InclusionStatus status, SkipReason skipReason, UUID salaryVersionId) {
        EmployeePayRun row = mock(EmployeePayRun.class);
        when(row.getEmployeeId()).thenReturn(employeeId);
        when(row.getInclusionStatus()).thenReturn(status);
        when(row.getSkipReason()).thenReturn(skipReason);
        when(row.getSalaryVersionId()).thenReturn(salaryVersionId);
        return row;
    }

    private static EmployeeResponse employee(UUID id, String number, String name) {
        EmployeeResponse emp = mock(EmployeeResponse.class);
        when(emp.id()).thenReturn(id);
        when(emp.employeeNumber()).thenReturn(number);
        when(emp.firstName()).thenReturn(name);
        when(emp.lastName()).thenReturn("");
        return emp;
    }
}
