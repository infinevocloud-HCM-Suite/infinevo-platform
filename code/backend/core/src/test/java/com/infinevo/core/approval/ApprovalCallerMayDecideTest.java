package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

/**
 * W-103: {@link ApprovalService#callerMayDecide} and {@link ApprovalService#subjectsCallerMayDecide} answer with the
 * caller rule {@code decide} applies - the step's current assignee (an escalated approver or a delegate once the
 * engine wrote them on the step), or a manage holder for an unassigned step.
 */
class ApprovalCallerMayDecideTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID me = UUID.randomUUID();
    private final UUID defId = UUID.randomUUID();

    private ApprovalInstanceRepository instances;
    private ApprovalStepRepository steps;
    private ApprovalDefinitionRepository definitions;
    private PermissionService permissions;
    private ApprovalService service;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenantId);
        instances = mock(ApprovalInstanceRepository.class);
        steps = mock(ApprovalStepRepository.class);
        definitions = mock(ApprovalDefinitionRepository.class);
        permissions = mock(PermissionService.class);
        EmployeeService employees = mock(EmployeeService.class);
        EmployeeResponse caller = mock(EmployeeResponse.class);
        when(caller.id()).thenReturn(me);
        when(employees.currentEmployee()).thenReturn(Optional.of(caller));
        ApprovalDefinition def = mock(ApprovalDefinition.class);
        when(def.getStepOrdering()).thenReturn(StepOrdering.SEQUENTIAL);
        when(definitions.findById(defId)).thenReturn(Optional.of(def));
        service = new ApprovalService(
                definitions,
                instances,
                steps,
                mock(CoreApproverResolver.class),
                employees,
                mock(OutcomeDispatcher.class),
                null,
                permissions);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private ApprovalInstance instance(InstanceStatus status) {
        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.EXIT,
                defId,
                new SubjectRef("employee_exit", UUID.randomUUID()),
                UUID.randomUUID());
        instance.setId(UUID.randomUUID());
        instance.setStatus(status);
        when(instances.findByTenantIdAndId(tenantId, instance.getId())).thenReturn(Optional.of(instance));
        return instance;
    }

    private ApprovalStep step(ApprovalInstance instance, int index, UUID assignee) {
        ApprovalStep step =
                new ApprovalStep(tenantId, instance.getId(), index, null, ApproverKind.REPORTING_MANAGER, assignee);
        step.setId(UUID.randomUUID());
        return step;
    }

    @Test
    @DisplayName("the current assignee of the open step may decide; the person it was escalated from may not")
    void assigneeAfterEscalation() {
        ApprovalInstance mine = instance(InstanceStatus.PENDING);
        ApprovalStep escalatedToMe = step(mine, 0, me);
        escalatedToMe.setEscalatedFromEmployeeId(UUID.randomUUID());
        when(steps.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, mine.getId()))
                .thenReturn(List.of(escalatedToMe));
        assertThat(service.callerMayDecide(mine.getId())).isTrue();

        ApprovalInstance theirs = instance(InstanceStatus.PENDING);
        ApprovalStep escalatedAway = step(theirs, 0, UUID.randomUUID());
        escalatedAway.setEscalatedFromEmployeeId(me);
        when(steps.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, theirs.getId()))
                .thenReturn(List.of(escalatedAway));
        assertThat(service.callerMayDecide(theirs.getId())).isFalse();
    }

    @Test
    @DisplayName("a closed instance, a decided step, a later sequential step and an unknown id are all no")
    void notOpen() {
        ApprovalInstance closed = instance(InstanceStatus.APPROVED);
        assertThat(service.callerMayDecide(closed.getId())).isFalse();

        ApprovalInstance decided = instance(InstanceStatus.PENDING);
        ApprovalStep done = step(decided, 0, me);
        done.setDecision(ApprovalDecision.APPROVED);
        when(steps.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, decided.getId()))
                .thenReturn(List.of(done));
        assertThat(service.callerMayDecide(decided.getId())).isFalse();

        ApprovalInstance later = instance(InstanceStatus.PENDING);
        when(steps.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, later.getId()))
                .thenReturn(List.of(step(later, 0, UUID.randomUUID()), step(later, 1, me)));
        assertThat(service.callerMayDecide(later.getId())).isFalse();

        assertThat(service.callerMayDecide(UUID.randomUUID())).isFalse();
        assertThat(service.callerMayDecide(null)).isFalse();
    }

    @Test
    @DisplayName("an unassigned step is decided by a manage holder only")
    void unassigned() {
        ApprovalInstance orphan = instance(InstanceStatus.PENDING);
        when(steps.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, orphan.getId()))
                .thenReturn(List.of(step(orphan, 0, null)));
        assertThat(service.callerMayDecide(orphan.getId())).isFalse();
        when(permissions.holds("core.approval.manage")).thenReturn(true);
        assertThat(service.callerMayDecide(orphan.getId())).isTrue();
    }

    @Test
    @DisplayName("subjectsCallerMayDecide: the pending subjects of one flow and table from the caller's pending steps")
    void subjects() {
        ApprovalInstance exit = instance(InstanceStatus.PENDING);
        ApprovalInstance closed = instance(InstanceStatus.REJECTED);
        ApprovalInstance leave = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                defId,
                new SubjectRef("leave_request", UUID.randomUUID()),
                UUID.randomUUID());
        leave.setId(UUID.randomUUID());
        List<ApprovalStep> pending = List.of(step(exit, 0, me), step(closed, 0, me), step(leave, 0, me));
        when(steps.findByTenantIdAndAssigneeEmployeeIdAndDecisionIsNullOrderByCreatedAtAsc(eq(tenantId), eq(me), any()))
                .thenReturn(new PageImpl<>(pending));
        when(instances.findAllById(any())).thenReturn(List.of(exit, closed, leave));

        assertThat(service.subjectsCallerMayDecide(ApprovalFlowType.EXIT, "employee_exit"))
                .containsExactly(exit.getSubjectId());
    }
}
