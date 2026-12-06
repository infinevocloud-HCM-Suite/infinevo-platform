package com.infinevo.payroll.payrun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * W-90.3 — the two inclusion rules the settlement adds: the regular run skips an employee whose
 * salary a {@link SalaryHold} holds, and a settlement run takes its leaver whatever the record says.
 * W-125.3 — a non-employee is skipped {@code NOT_AN_EMPLOYEE} on a settlement run too, and before the
 * hold on a regular run.
 */
class FinalSettlementInclusionRulesTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final YearMonth APRIL = YearMonth.of(2026, 4);
    private static final LocalDate START = LocalDate.of(2026, 4, 1);
    private static final LocalDate END = LocalDate.of(2026, 4, 30);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 4, 17);

    private EmployeeSalaryService salaryService;
    private EmployeeBankService bankService;
    private final Set<UUID> held = new HashSet<>();
    private PayRunInclusionServiceImpl inclusion;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        salaryService = mock(EmployeeSalaryService.class);
        bankService = mock(EmployeeBankService.class);
        SalaryHold hold = (tenantId, employeeId, period) ->
                tenantId.equals(TENANT) && period.equals(APRIL) && held.contains(employeeId);
        ObjectProvider<SalaryHold> holds = mock(ObjectProvider.class);
        when(holds.orderedStream()).thenAnswer(invocation -> Stream.of(hold));
        inclusion = new PayRunInclusionServiceImpl(salaryService, bankService, holds);
    }

    @Test
    @DisplayName(
            "Regular run: a held employee is SKIPPED HELD_FOR_SETTLEMENT before salary or bank is read; others are decided as ever")
    void heldEmployeeIsSkipped() {
        EmployeeResponse leaver = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse other = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        held.add(leaver.id());
        UUID version = givenSalary(other.id(), END);
        givenBank(other.id());

        List<InclusionDecision> decisions = inclusion.decide(TENANT, APRIL, List.of(leaver, other), START, END);

        assertThat(decisions)
                .containsExactly(
                        InclusionDecision.skipped(leaver.id(), SkipReason.HELD_FOR_SETTLEMENT),
                        InclusionDecision.included(other.id(), version));
        verify(salaryService, never()).versionInForce(any(), org.mockito.ArgumentMatchers.eq(leaver.id()), any());
        verify(bankService, never()).find(leaver.id());
        assertThat(inclusion.isHeld(TENANT, leaver.id(), APRIL)).isTrue();
        assertThat(inclusion.isHeld(TENANT, leaver.id(), APRIL.plusMonths(1))).isFalse();
        assertThat(inclusion.isHeld(TENANT, other.id(), APRIL)).isFalse();
    }

    @Test
    @DisplayName("Regular run: the hold is asked for the run's month, and only of employees the run considers")
    void holdIsAskedForThePeriod() {
        EmployeeResponse gone = employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), START.minusDays(1));
        held.add(gone.id());

        // The four-argument form, as before W-90.3, takes the month from the period's end.
        assertThat(inclusion.decide(TENANT, List.of(gone), START, END)).isEmpty();

        EmployeeResponse leaver = employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), LAST_DAY);
        held.add(leaver.id());
        assertThat(inclusion.decide(TENANT, List.of(leaver), START, END))
                .containsExactly(InclusionDecision.skipped(leaver.id(), SkipReason.HELD_FOR_SETTLEMENT));
    }

    @Test
    @DisplayName("No SalaryHold bean at all: nobody is held")
    void noHoldBeans() {
        PayRunInclusionServiceImpl plain = new PayRunInclusionServiceImpl(salaryService, bankService);
        EmployeeResponse employee = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        held.add(employee.id());
        UUID version = givenSalary(employee.id(), END);
        givenBank(employee.id());

        assertThat(plain.isHeld(TENANT, employee.id(), APRIL)).isFalse();
        assertThat(plain.decide(TENANT, APRIL, List.of(employee), START, END))
                .containsExactly(InclusionDecision.included(employee.id(), version));
    }

    @Test
    @DisplayName("Settlement run: ACTIVE, TERMINATED with any date and SUSPENDED are all taken")
    void settlementTakesAnyStatus() {
        for (EmployeeResponse leaver : List.of(
                employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null),
                employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), LAST_DAY),
                // Marked terminated months ago, and with no date at all: the regular rule drops both.
                employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)),
                employee(EmploymentStatus.TERMINATED, LocalDate.of(2025, 1, 1), null),
                employee(EmploymentStatus.SUSPENDED, LocalDate.of(2025, 1, 1), null))) {
            UUID version = givenSalary(leaver.id(), LAST_DAY);
            givenBank(leaver.id());

            assertThat(inclusion.forSettlement(TENANT, leaver, LAST_DAY, true))
                    .isEqualTo(OffCycleInclusion.included(leaver.id(), version));
            assertThat(inclusion.forSettlement(TENANT, leaver, LAST_DAY, false))
                    .isEqualTo(OffCycleInclusion.included(leaver.id(), version));
        }
    }

    @Test
    @DisplayName("Settlement run with salary: no version in force on the last working day is SKIPPED NO_SALARY")
    void settlementWithSalaryNeedsAVersion() {
        EmployeeResponse leaver = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        when(salaryService.versionInForce(TENANT, leaver.id(), LAST_DAY))
                .thenThrow(new SalaryNotFoundException("none"));
        givenBank(leaver.id());

        assertThat(inclusion.forSettlement(TENANT, leaver, LAST_DAY, true))
                .isEqualTo(OffCycleInclusion.skipped(leaver.id(), SkipReason.NO_SALARY));
        // Without the salary the lines alone are paid, as on an off-cycle run.
        assertThat(inclusion.forSettlement(TENANT, leaver, LAST_DAY, false))
                .isEqualTo(OffCycleInclusion.included(leaver.id(), null));
        // The version is the one in force on the last working day, not at the period's end.
        verify(salaryService, never()).versionInForce(TENANT, leaver.id(), END);
    }

    @Test
    @DisplayName("Settlement run: no bank section is SKIPPED NO_BANK_DETAILS, salary or not")
    void settlementNeedsBank() {
        EmployeeResponse leaver = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        givenSalary(leaver.id(), LAST_DAY);
        when(bankService.find(leaver.id())).thenReturn(Optional.empty());

        assertThat(inclusion.forSettlement(TENANT, leaver, LAST_DAY, true))
                .isEqualTo(OffCycleInclusion.skipped(leaver.id(), SkipReason.NO_BANK_DETAILS));
        assertThat(inclusion.forSettlement(TENANT, leaver, LAST_DAY, false))
                .isEqualTo(OffCycleInclusion.skipped(leaver.id(), SkipReason.NO_BANK_DETAILS));
    }

    @Test
    @DisplayName("Settlement run: a last working day before the joining date is refused, naming the employee")
    void settlementBeforeJoiningIsRefused() {
        EmployeeResponse joiner = employee(EmploymentStatus.ACTIVE, LAST_DAY.plusDays(1), null);

        assertThatThrownBy(() -> inclusion.forSettlement(TENANT, joiner, LAST_DAY, false))
                .isInstanceOf(EmployeeNotInRunException.class)
                .hasMessageContaining("last working day");
        // Joined on the last working day itself: a one-day employment is still settled.
        EmployeeResponse oneDay = employee(EmploymentStatus.ACTIVE, LAST_DAY, null);
        givenBank(oneDay.id());
        when(salaryService.versionInForce(TENANT, oneDay.id(), LAST_DAY))
                .thenThrow(new SalaryNotFoundException("none"));
        assertThat(inclusion.forSettlement(TENANT, oneDay, LAST_DAY, false).inclusionStatus())
                .isEqualTo(InclusionStatus.INCLUDED);
    }

    @Test
    @DisplayName("W-125.3: settlement run for a consultant or non-executive director is SKIPPED NOT_AN_EMPLOYEE,"
            + " salary and bank never read; an apprentice is settled")
    void settlementSkipsNonEmployees() {
        EmployeeResponse consultant = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse director = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        EmployeeResponse apprentice = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        UUID apprenticeVersion = givenSalary(apprentice.id(), LAST_DAY);
        givenBank(apprentice.id());
        RecordingNatureQuery natures = new RecordingNatureQuery()
                .with(consultant.id(), EmploymentNature.NON_EMPLOYEE)
                .with(director.id(), EmploymentNature.NON_EXEC_DIRECTOR)
                .with(apprentice.id(), EmploymentNature.APPRENTICE);
        PayRunInclusionServiceImpl withNatures =
                new PayRunInclusionServiceImpl(salaryService, bankService, null, natures);

        for (boolean includesSalary : List.of(true, false)) {
            assertThat(withNatures.forSettlement(TENANT, consultant, LAST_DAY, includesSalary))
                    .isEqualTo(OffCycleInclusion.skipped(consultant.id(), SkipReason.NOT_AN_EMPLOYEE));
            assertThat(withNatures.forSettlement(TENANT, director, LAST_DAY, includesSalary))
                    .isEqualTo(OffCycleInclusion.skipped(director.id(), SkipReason.NOT_AN_EMPLOYEE));
        }
        assertThat(withNatures.forSettlement(TENANT, apprentice, LAST_DAY, true))
                .isEqualTo(OffCycleInclusion.included(apprentice.id(), apprenticeVersion));
        // One read per settlement run, for its one employee.
        assertThat(natures.calls).hasSize(5).allSatisfy(call -> assertThat(call).hasSize(1));
        verify(salaryService, never()).versionInForce(any(), org.mockito.ArgumentMatchers.eq(consultant.id()), any());
        verify(bankService, never()).find(director.id());
    }

    @Test
    @DisplayName("W-125.3: regular run: a held consultant is SKIPPED NOT_AN_EMPLOYEE, not HELD_FOR_SETTLEMENT")
    void heldConsultantIsNotAnEmployee() {
        EmployeeResponse consultant = employee(EmploymentStatus.ACTIVE, LocalDate.of(2025, 1, 1), null);
        held.add(consultant.id());
        SalaryHold hold = (tenantId, employeeId, period) -> held.contains(employeeId);
        @SuppressWarnings("unchecked")
        ObjectProvider<SalaryHold> holds = mock(ObjectProvider.class);
        when(holds.orderedStream()).thenAnswer(invocation -> Stream.of(hold));
        PayRunInclusionServiceImpl withNatures = new PayRunInclusionServiceImpl(
                salaryService,
                bankService,
                holds,
                new RecordingNatureQuery().with(consultant.id(), EmploymentNature.NON_EMPLOYEE));

        assertThat(withNatures.decide(TENANT, APRIL, List.of(consultant), START, END))
                .containsExactly(InclusionDecision.skipped(consultant.id(), SkipReason.NOT_AN_EMPLOYEE));
    }

    private UUID givenSalary(UUID employeeId, LocalDate date) {
        UUID versionId = UUID.randomUUID();
        SalaryVersionResponse version = mock(SalaryVersionResponse.class);
        when(version.id()).thenReturn(versionId);
        when(salaryService.versionInForce(TENANT, employeeId, date)).thenReturn(version);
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
