package com.infinevo.payroll.payrun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.employee.detail.EmployeeBankResponse;
import com.infinevo.core.employee.detail.EmployeeBankService;
import com.infinevo.core.org.EmploymentNature;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.SalaryNotFoundException;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-29.1 §7 — each row of the §3 inclusion table, with the salary and bank seams mocked. W-125.3 §7 — a
 * non-employee is skipped right after {@code isConsidered}, on one nature read for the run.
 */
class PayRunInclusionRulesTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final LocalDate START = LocalDate.of(2026, 4, 1);
    private static final LocalDate END = LocalDate.of(2026, 4, 30);

    private EmployeeSalaryService salaryService;
    private EmployeeBankService bankService;
    private PayRunInclusionServiceImpl inclusion;

    @BeforeEach
    void setUp() {
        salaryService = mock(EmployeeSalaryService.class);
        bankService = mock(EmployeeBankService.class);
        inclusion = new PayRunInclusionServiceImpl(salaryService, bankService);
    }

    @Test
    @DisplayName("Salary in force and a bank section: INCLUDED with the salary version recorded")
    void includedRecordsSalaryVersion() {
        EmployeeResponse employee = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        UUID versionId = givenSalary(employee.id());
        givenBank(employee.id());

        List<InclusionDecision> decisions = inclusion.decide(TENANT, List.of(employee), START, END);

        assertThat(decisions).containsExactly(InclusionDecision.included(employee.id(), versionId));
        verify(salaryService).versionInForce(TENANT, employee.id(), END);
    }

    @Test
    @DisplayName("No salary version in force at period_end: SKIPPED NO_SALARY, bank never asked")
    void noSalaryIsSkipped() {
        EmployeeResponse employee = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        when(salaryService.versionInForce(eq(TENANT), eq(employee.id()), eq(END)))
                .thenThrow(new SalaryNotFoundException("none"));

        List<InclusionDecision> decisions = inclusion.decide(TENANT, List.of(employee), START, END);

        assertThat(decisions).containsExactly(InclusionDecision.skipped(employee.id(), SkipReason.NO_SALARY));
        verify(bankService, never()).find(any());
    }

    @Test
    @DisplayName("Salary but no bank section: SKIPPED NO_BANK_DETAILS")
    void noBankIsSkipped() {
        EmployeeResponse employee = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        givenSalary(employee.id());
        when(bankService.find(employee.id())).thenReturn(Optional.empty());

        List<InclusionDecision> decisions = inclusion.decide(TENANT, List.of(employee), START, END);

        assertThat(decisions).containsExactly(InclusionDecision.skipped(employee.id(), SkipReason.NO_BANK_DETAILS));
    }

    @Test
    @DisplayName("W-90: settled with a last working day before the period: SKIPPED SETTLED, salary and bank never"
            + " asked; a last working day inside the period is decided as always")
    void settledLeaverIsSkipped() {
        EmployeeResponse gone = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse leaving = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        UUID versionId = givenSalary(leaving.id());
        givenBank(leaving.id());
        // The bean is asked once for the run, for last working days up to the day before the period.
        inclusion.setSettledExits(List.of((tenant, onOrBefore) -> {
            assertThat(tenant).isEqualTo(TENANT);
            assertThat(onOrBefore).isEqualTo(START.minusDays(1));
            return java.util.Map.of(gone.id(), LocalDate.of(2026, 3, 20));
        }));

        List<InclusionDecision> decisions = inclusion.decide(TENANT, List.of(gone, leaving), START, END);

        assertThat(decisions)
                .containsExactly(
                        InclusionDecision.skipped(gone.id(), SkipReason.SETTLED),
                        InclusionDecision.included(leaving.id(), versionId));
        verify(salaryService, never()).versionInForce(eq(TENANT), eq(gone.id()), any());
    }

    @Test
    @DisplayName("W-90: a released hold is decided by salary and bank alone, with no hold asked")
    void releasedHoldIsDecidedByTheNormalRule() {
        EmployeeResponse employee = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        UUID versionId = givenSalary(employee.id());

        assertThat(inclusion.decideReleased(TENANT, employee.id(), END))
                .isEqualTo(InclusionDecision.skipped(employee.id(), SkipReason.NO_BANK_DETAILS));
        givenBank(employee.id());
        assertThat(inclusion.decideReleased(TENANT, employee.id(), END))
                .isEqualTo(InclusionDecision.included(employee.id(), versionId));
    }

    @Test
    @DisplayName("A leaver on period_start is considered; one who left the day before is not a row at all")
    void leaverBoundary() {
        EmployeeResponse onStart = employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), START);
        EmployeeResponse dayBefore =
                employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), START.minusDays(1));
        givenSalary(onStart.id());
        givenBank(onStart.id());

        List<InclusionDecision> decisions = inclusion.decide(TENANT, List.of(onStart, dayBefore), START, END);

        assertThat(decisions).extracting(InclusionDecision::employeeId).containsExactly(onStart.id());
        assertThat(PayRunInclusionServiceImpl.isConsidered(onStart, START, END)).isTrue();
        assertThat(PayRunInclusionServiceImpl.isConsidered(dayBefore, START, END))
                .isFalse();
    }

    @Test
    @DisplayName("Joined on period_end is considered; joined the day after is not")
    void joinerBoundary() {
        assertThat(PayRunInclusionServiceImpl.isConsidered(employee(EmploymentStatus.ACTIVE, END, null), START, END))
                .isTrue();
        assertThat(PayRunInclusionServiceImpl.isConsidered(
                        employee(EmploymentStatus.ACTIVE, END.plusDays(1), null), START, END))
                .isFalse();
    }

    @Test
    @DisplayName("SUSPENDED, and TERMINATED without a date, are not rows at all")
    void suspendedAndUndatedLeaverAreOut() {
        assertThat(PayRunInclusionServiceImpl.isConsidered(
                        employee(EmploymentStatus.SUSPENDED, LocalDate.of(2025, 1, 1), null), START, END))
                .isFalse();
        assertThat(PayRunInclusionServiceImpl.isConsidered(
                        employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), null), START, END))
                .isFalse();
    }

    @Test
    @DisplayName("A decision cannot break the table's CHECK: skipped needs a reason, included a salary version")
    void decisionInvariant() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new InclusionDecision(id, InclusionStatus.SKIPPED, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InclusionDecision(id, InclusionStatus.INCLUDED, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InclusionDecision(id, InclusionStatus.INCLUDED, SkipReason.NO_SALARY, id))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("W-125.3: consultant and non-executive director SKIPPED NOT_AN_EMPLOYEE despite salary and bank;"
            + " apprentice and no type INCLUDED; one nature read for the considered employees only")
    void nonEmployeesAreSkipped() {
        EmployeeResponse consultant = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse director = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse apprentice = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse noType = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse gone = employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), START.minusDays(1));
        for (EmployeeResponse e : List.of(consultant, director)) {
            givenSalary(e.id());
            givenBank(e.id());
        }
        UUID apprenticeVersion = givenSalary(apprentice.id());
        givenBank(apprentice.id());
        UUID noTypeVersion = givenSalary(noType.id());
        givenBank(noType.id());
        RecordingNatureQuery natures = new RecordingNatureQuery()
                .with(consultant.id(), EmploymentNature.NON_EMPLOYEE)
                .with(director.id(), EmploymentNature.NON_EXEC_DIRECTOR)
                .with(apprentice.id(), EmploymentNature.APPRENTICE)
                .with(gone.id(), EmploymentNature.NON_EMPLOYEE);
        PayRunInclusionServiceImpl withNatures =
                new PayRunInclusionServiceImpl(salaryService, bankService, null, natures);

        List<InclusionDecision> decisions =
                withNatures.decide(TENANT, List.of(consultant, director, apprentice, noType, gone), START, END);

        assertThat(decisions)
                .containsExactly(
                        InclusionDecision.skipped(consultant.id(), SkipReason.NOT_AN_EMPLOYEE),
                        InclusionDecision.skipped(director.id(), SkipReason.NOT_AN_EMPLOYEE),
                        InclusionDecision.included(apprentice.id(), apprenticeVersion),
                        InclusionDecision.included(noType.id(), noTypeVersion));
        assertThat(natures.calls)
                .containsExactly(List.of(consultant.id(), director.id(), apprentice.id(), noType.id()));
        verify(salaryService, never()).versionInForce(any(), eq(consultant.id()), any());
        verify(bankService, never()).find(director.id());
    }

    @Test
    @DisplayName("W-125.3: NOT_AN_EMPLOYEE comes before SETTLED and HELD_FOR_SETTLEMENT")
    void notAnEmployeeComesBeforeSettledAndHeld() {
        EmployeeResponse settledConsultant = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse heldConsultant = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        RecordingNatureQuery natures = new RecordingNatureQuery()
                .with(settledConsultant.id(), EmploymentNature.NON_EMPLOYEE)
                .with(heldConsultant.id(), EmploymentNature.NON_EMPLOYEE);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<SalaryHold> holds =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        SalaryHold hold = (tenantId, employeeId, period) -> employeeId.equals(heldConsultant.id());
        when(holds.orderedStream()).thenAnswer(invocation -> java.util.stream.Stream.of(hold));
        PayRunInclusionServiceImpl withNatures =
                new PayRunInclusionServiceImpl(salaryService, bankService, holds, natures);
        withNatures.setSettledExits(
                List.of((tenant, onOrBefore) -> java.util.Map.of(settledConsultant.id(), LocalDate.of(2026, 3, 20))));

        List<InclusionDecision> decisions =
                withNatures.decide(TENANT, List.of(settledConsultant, heldConsultant), START, END);

        assertThat(decisions)
                .containsExactly(
                        InclusionDecision.skipped(settledConsultant.id(), SkipReason.NOT_AN_EMPLOYEE),
                        InclusionDecision.skipped(heldConsultant.id(), SkipReason.NOT_AN_EMPLOYEE));
        assertThat(natures.calls).hasSize(1);
    }

    @Test
    @DisplayName("W-125.3: nobody considered is no nature read at all")
    void noneConsideredIsNoRead() {
        RecordingNatureQuery natures = new RecordingNatureQuery();
        PayRunInclusionServiceImpl withNatures =
                new PayRunInclusionServiceImpl(salaryService, bankService, null, natures);

        assertThat(withNatures.decide(
                        TENANT,
                        List.of(employee(EmploymentStatus.SUSPENDED, LocalDate.of(2025, 1, 1), null)),
                        START,
                        END))
                .isEmpty();
        assertThat(natures.calls).isEmpty();
    }

    private UUID givenSalary(UUID employeeId) {
        UUID versionId = UUID.randomUUID();
        SalaryVersionResponse version = mock(SalaryVersionResponse.class);
        when(version.id()).thenReturn(versionId);
        when(salaryService.versionInForce(TENANT, employeeId, END)).thenReturn(version);
        return versionId;
    }

    private void givenBank(UUID employeeId) {
        when(bankService.find(employeeId)).thenReturn(Optional.of(mock(EmployeeBankResponse.class)));
    }

    private static EmployeeResponse employee(EmploymentStatus status, LocalDate joined, LocalDate terminated) {
        return new EmployeeResponse(
                UUID.randomUUID(),
                TENANT,
                "E-" + UUID.randomUUID(),
                "First",
                null,
                "Last",
                "MALE",
                joined,
                terminated,
                status,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now());
    }
}
