package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.approval.ApprovalService;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.exit.ExitReason;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * W-103.1 and .3 with no database: every refused move of {@link ExitServiceImpl}, and the order of the leaving step
 * (the exit is flushed before the employee is terminated, so a second press fails on the version first).
 */
class ExitServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 11);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 12, 10);

    private EmployeeExitRepository exits;
    private ApprovalService approvals;
    private EmployeeService employees;
    private PermissionService permissions;
    private ExitPeople people;
    private ExitViews views;
    private FinalSettlementFacts settlements;
    private ExitServiceImpl service;
    private UUID employeeId;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        exits = mock(EmployeeExitRepository.class);
        approvals = mock(ApprovalService.class);
        employees = mock(EmployeeService.class);
        permissions = mock(PermissionService.class);
        people = mock(ExitPeople.class);
        views = mock(ExitViews.class);
        settlements = mock(FinalSettlementFacts.class);
        ObjectProvider<FinalSettlementFacts> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(settlements);
        service = new ExitServiceImpl(
                exits,
                mock(ExitClearanceService.class),
                approvals,
                employees,
                permissions,
                people,
                views,
                mock(ExitNotifier.class),
                provider);
        employeeId = UUID.randomUUID();
        when(people.today()).thenReturn(TODAY);
        when(exits.saveAndFlush(any(EmployeeExit.class))).thenAnswer(inv -> inv.getArgument(0));
        TenantContext.set(TENANT);
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    private EmployeeExit exit(ExitStatus status, ExitSource source, LocalDate lastDay) {
        EmployeeExit exit = new EmployeeExit(
                TENANT,
                employeeId,
                ExitReason.RESIGNATION,
                source,
                status,
                LAST_DAY.minusDays(30),
                lastDay,
                30,
                null,
                "t");
        ReflectionTestUtils.setField(exit, "id", UUID.randomUUID());
        when(exits.findByTenantIdAndId(TENANT, exit.getId())).thenReturn(Optional.of(exit));
        return exit;
    }

    private EmployeeResponse employee(EmploymentStatus status) {
        return new EmployeeResponse(
                employeeId,
                TENANT,
                "E-1",
                "Asha",
                null,
                "Rao",
                "FEMALE",
                LocalDate.of(2022, 4, 1),
                status == EmploymentStatus.TERMINATED ? LAST_DAY : null,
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

    @Test
    @DisplayName("Mark as left: flushes the exit LEFT, then terminates on the last day with the reason and remarks")
    void markLeftTerminatesAfterTheExitIsFlushed() {
        EmployeeExit exit = exit(ExitStatus.CONFIRMED, ExitSource.EMPLOYEE, LAST_DAY);
        when(people.employee(employeeId)).thenReturn(employee(EmploymentStatus.ACTIVE));

        service.markLeft(exit.getId());

        assertThat(exit.getStatus()).isEqualTo(ExitStatus.LEFT);
        InOrder order = inOrder(exits, employees);
        order.verify(exits).saveAndFlush(exit);
        order.verify(employees)
                .terminate(eq(employeeId), eq(LAST_DAY), eq("RESIGNATION"), eq("Exit process"), anyString());
    }

    @Test
    @DisplayName("Mark as left leaves an employee already TERMINATED untouched")
    void markLeftSkipsTerminated() {
        EmployeeExit exit = exit(ExitStatus.CONFIRMED, ExitSource.HR, LAST_DAY);
        when(people.employee(employeeId)).thenReturn(employee(EmploymentStatus.TERMINATED));

        service.markLeft(exit.getId());

        assertThat(exit.getStatus()).isEqualTo(ExitStatus.LEFT);
        verify(employees, never()).terminate(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Mark as left is refused twice, before confirmation, and on the last working day itself")
    void markLeftRefusals() {
        EmployeeExit left = exit(ExitStatus.LEFT, ExitSource.EMPLOYEE, LAST_DAY);
        assertThatThrownBy(() -> service.markLeft(left.getId()))
                .isInstanceOf(ExitConflictException.class)
                .hasMessage("Already marked as left");

        EmployeeExit waiting = exit(ExitStatus.WAITING_HR, ExitSource.EMPLOYEE, LAST_DAY);
        assertThatThrownBy(() -> service.markLeft(waiting.getId())).isInstanceOf(ExitConflictException.class);

        EmployeeExit today = exit(ExitStatus.CONFIRMED, ExitSource.EMPLOYEE, TODAY);
        assertThatThrownBy(() -> service.markLeft(today.getId()))
                .isInstanceOf(ExitConflictException.class)
                .hasMessageContaining("Mark as left from " + TODAY.plusDays(1));
        verify(employees, never()).terminate(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Confirm is refused once confirmed, left, withdrawn or cancelled")
    void confirmRefusals() {
        for (ExitStatus status :
                new ExitStatus[] {ExitStatus.CONFIRMED, ExitStatus.LEFT, ExitStatus.WITHDRAWN, ExitStatus.CANCELLED}) {
            EmployeeExit exit = exit(status, ExitSource.EMPLOYEE, LAST_DAY);
            assertThatThrownBy(() -> service.confirm(exit.getId(), null))
                    .as(status.name())
                    .isInstanceOf(ExitConflictException.class);
        }
    }

    @Test
    @DisplayName("Cancel needs a reason, is refused after leaving, and while a settlement is live")
    void cancelRefusals() {
        EmployeeExit confirmed = exit(ExitStatus.CONFIRMED, ExitSource.EMPLOYEE, LAST_DAY);
        assertThatThrownBy(() -> service.cancel(confirmed.getId(), new ExitCancelRequest(" ")))
                .isInstanceOf(ExitValidationException.class);

        when(settlements.settlementOf(TENANT, employeeId))
                .thenReturn(Optional.of(new FinalSettlementFacts.FinalSettlement(
                        FinalSettlementFacts.Status.APPROVED, LAST_DAY, null)));
        assertThatThrownBy(() -> service.cancel(confirmed.getId(), new ExitCancelRequest("Stays")))
                .isInstanceOf(ExitConflictException.class)
                .hasMessage("Cancel the final settlement first.");

        EmployeeExit left = exit(ExitStatus.LEFT, ExitSource.EMPLOYEE, LAST_DAY);
        assertThatThrownBy(() -> service.cancel(left.getId(), new ExitCancelRequest("Stays")))
                .isInstanceOf(ExitConflictException.class);
        assertThat(confirmed.getStatus()).isEqualTo(ExitStatus.CONFIRMED);
    }

    @Test
    @DisplayName("Withdraw is refused after HR confirms, and for an exit HR recorded (P1)")
    void withdrawRefusals() {
        when(people.me()).thenReturn(Optional.of(employee(EmploymentStatus.ACTIVE)));
        EmployeeExit confirmed = new EmployeeExit(
                TENANT,
                employeeId,
                ExitReason.RESIGNATION,
                ExitSource.EMPLOYEE,
                ExitStatus.CONFIRMED,
                TODAY,
                LAST_DAY,
                30,
                null,
                "t");
        when(exits.findFirstByTenantIdAndEmployeeIdAndStatusIn(eq(TENANT), eq(employeeId), any()))
                .thenReturn(Optional.of(confirmed));
        assertThatThrownBy(() -> service.withdraw()).isInstanceOf(ExitConflictException.class);

        EmployeeExit byHr = new EmployeeExit(
                TENANT,
                employeeId,
                ExitReason.RESIGNATION,
                ExitSource.AI,
                ExitStatus.WAITING_HR,
                TODAY,
                LAST_DAY,
                30,
                null,
                "t");
        when(exits.findFirstByTenantIdAndEmployeeIdAndStatusIn(eq(TENANT), eq(employeeId), any()))
                .thenReturn(Optional.of(byHr));
        assertThatThrownBy(() -> service.withdraw())
                .isInstanceOf(ExitConflictException.class)
                .hasMessageContaining("recorded by HR");
    }

    @Test
    @DisplayName("Agree: someone who is not the exit's approver gets 404; a confirmed exit is 409")
    void agreeRefusals() {
        EmployeeExit submitted = exit(ExitStatus.SUBMITTED, ExitSource.EMPLOYEE, LAST_DAY);
        when(people.myId()).thenReturn(Optional.of(UUID.randomUUID()));
        when(people.callerApproves(submitted)).thenReturn(false);
        assertThatThrownBy(() -> service.agree(submitted.getId(), null)).isInstanceOf(ExitNotFoundException.class);

        EmployeeExit confirmed = exit(ExitStatus.CONFIRMED, ExitSource.EMPLOYEE, LAST_DAY);
        when(people.callerApproves(confirmed)).thenReturn(true);
        assertThatThrownBy(() -> service.agree(confirmed.getId(), null)).isInstanceOf(ExitConflictException.class);
    }

    @Test
    @DisplayName("Confirm and a change of the last day repeat the record-time rule: an employee already TERMINATED"
            + " leaves on the termination date on record")
    void terminatedKeepsTheTerminationDate() {
        when(people.employee(employeeId)).thenReturn(employee(EmploymentStatus.TERMINATED));
        EmployeeExit waiting = exit(ExitStatus.WAITING_HR, ExitSource.EMPLOYEE, LAST_DAY.minusDays(3));

        assertThatThrownBy(() -> service.confirm(waiting.getId(), null))
                .isInstanceOf(ExitValidationException.class)
                .satisfies(e -> assertThat(((ExitValidationException) e).getFieldErrors())
                        .containsEntry(
                                "lastWorkingDay",
                                "lastWorkingDay must be the termination date on record, " + LAST_DAY));
        assertThat(waiting.getStatus()).isEqualTo(ExitStatus.WAITING_HR);

        service.confirm(waiting.getId(), new ExitConfirmRequest(LAST_DAY, null, null));
        assertThat(waiting.getStatus()).isEqualTo(ExitStatus.CONFIRMED);
        assertThat(waiting.getLastWorkingDay()).isEqualTo(LAST_DAY);

        assertThatThrownBy(() -> service.update(
                        waiting.getId(), new ExitUpdateRequest(null, null, LAST_DAY.plusDays(1), null, null)))
                .isInstanceOf(ExitValidationException.class);
        assertThat(waiting.getLastWorkingDay()).isEqualTo(LAST_DAY);
        // A change that leaves the day alone is not refused.
        service.update(waiting.getId(), new ExitUpdateRequest(null, null, null, null, "Note"));
    }

    @Test
    @DisplayName("The list for an approver only: the caller's scope is worked out once, never per row")
    void listReadsTheScopeOnce() {
        EmployeeExit mine = exit(ExitStatus.SUBMITTED, ExitSource.EMPLOYEE, LAST_DAY);
        EmployeeExit escalated = exit(ExitStatus.SUBMITTED, ExitSource.EMPLOYEE, LAST_DAY);
        ReflectionTestUtils.setField(escalated, "employeeId", UUID.randomUUID());
        EmployeeExit other = exit(ExitStatus.SUBMITTED, ExitSource.EMPLOYEE, LAST_DAY);
        ReflectionTestUtils.setField(other, "employeeId", UUID.randomUUID());
        when(exits.findByTenantIdOrderByCreatedAtDesc(TENANT)).thenReturn(java.util.List.of(mine, escalated, other));
        when(permissions.holds(ExitServiceImpl.READ)).thenReturn(false);
        when(permissions.holds(ExitServiceImpl.APPROVE)).thenReturn(true);
        when(people.approverScope())
                .thenReturn(new ExitPeople.ApproverScope(
                        java.util.Set.of(employeeId), java.util.Set.of(escalated.getId())));

        service.list(null, false, false);

        verify(people, org.mockito.Mockito.times(1)).approverScope();
        verify(people, never()).callerManages(any());
        verify(people, never()).callerApproves(any());
        org.mockito.ArgumentCaptor<java.util.List<EmployeeExit>> shown =
                org.mockito.ArgumentCaptor.forClass(java.util.List.class);
        verify(views).list(shown.capture());
        assertThat(shown.getValue()).containsExactly(mine, escalated);
    }

    @Test
    @DisplayName("Only an active or suspended employee can resign")
    void terminatedCannotResign() {
        when(people.me()).thenReturn(Optional.of(employee(EmploymentStatus.TERMINATED)));
        assertThatThrownBy(() -> service.resign(new ResignRequest(TODAY.plusDays(30), null)))
                .isInstanceOf(ExitConflictException.class);
    }

    @Test
    @DisplayName("Get: someone without read who is not the manager gets 404, never 403")
    void getIsNotFoundForOthers() {
        EmployeeExit exit = exit(ExitStatus.SUBMITTED, ExitSource.EMPLOYEE, LAST_DAY);
        when(permissions.holds(ExitServiceImpl.READ)).thenReturn(false);
        when(permissions.holds(ExitServiceImpl.APPROVE)).thenReturn(true);
        when(people.callerApproves(exit)).thenReturn(false);
        assertThatThrownBy(() -> service.get(exit.getId())).isInstanceOf(ExitNotFoundException.class);

        // The approver the engine names (an escalation or a delegate) reads it.
        when(people.callerApproves(exit)).thenReturn(true);
        service.get(exit.getId());
        verify(views).full(exit);
    }
}
